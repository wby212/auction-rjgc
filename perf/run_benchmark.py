"""
落槌 Gavel 并发方案对比压测调度脚本。

对每种并发方案（none=方案0 / pessimistic=方案A / optimistic=方案B）：
  1. 以该方案启动后端 jar（独立端口，关闭延时竞价与定时落槌，避免干扰）；
  2. 预热一次；
  3. 依次以 50 / 100 / 200 个竞买人对一场新建的拍卖运行 JMeter（perf/bid-contention.jmx）；
  4. 每轮结束后用 SQL 校验数据一致性，并汇总吞吐量、延迟分位数、错误率。
结果写入 --out 目录：每轮的 .jtl 原始数据、summary.csv、summary.json。

示例：
  python perf/run_benchmark.py --jmeter ../apache-jmeter-5.6.3/bin/jmeter.bat --jar target/auction-rjgc-0.0.1-SNAPSHOT.jar \
      --java "C:/Program Files/Java/jdk-21.0.11/bin/java.exe" --out ../perf-results
"""
import argparse
import csv
import json
import os
import pathlib
import statistics
import subprocess
import time
import urllib.request

import pymysql

SCHEMES = ["none", "pessimistic", "optimistic"]
SCHEME_NAMES = {"none": "方案0 无锁", "pessimistic": "方案A 悲观行锁", "optimistic": "方案B 乐观CAS"}


def db(args, database="property_auction"):
    return pymysql.connect(host=args.db_host, port=args.db_port, user=args.db_user, password=args.db_password,
                           database=database, autocommit=True, charset="utf8mb4")


def ensure_bidders(args, count):
    with db(args) as conn, conn.cursor() as cur:
        cur.execute("SELECT password_hash FROM app_user WHERE username = 'buyer_a'")
        password_hash = cur.fetchone()[0]
        for i in range(1, count + 1):
            cur.execute("INSERT IGNORE INTO app_user (username, password_hash, role) VALUES (%s, %s, 'BIDDER')",
                        (f"perf_bidder_{i}", password_hash))


def create_auction(args, title):
    with db(args) as conn, conn.cursor() as cur:
        cur.execute("SELECT id FROM app_user WHERE username = 'seller_demo'")
        seller = cur.fetchone()[0]
        cur.execute("INSERT INTO property (seller_id, title, address, community, area, layout) "
                    "VALUES (%s, %s, '压测路 1 号', '压测小区', 90, '三室两厅')", (seller, title))
        property_id = cur.lastrowid
        cur.execute("INSERT INTO auction (property_id, start_price, step, start_at, end_at, status) "
                    "VALUES (%s, 1000000, 10000, NOW(6) - INTERVAL 1 MINUTE, NOW(6) + INTERVAL 2 HOUR, 'APPROVED')",
                    (property_id,))
        return cur.lastrowid


def consistency(args, auction_id):
    """对一场拍卖做一致性审计。正确的实现中所有"违规"计数都应为 0。"""
    with db(args) as conn, conn.cursor() as cur:
        cur.execute("SELECT current_price, leader_id FROM auction WHERE id = %s", (auction_id,))
        current_price, leader_id = cur.fetchone()
        cur.execute("SELECT id, bidder_id, amount FROM bid WHERE auction_id = %s ORDER BY id", (auction_id,))
        bids = cur.fetchall()
    amounts = [b[2] for b in bids]
    max_amount = max(amounts) if amounts else None
    # 非递增出价：按受理顺序，某笔有效出价没有高于此前所有有效出价（正确实现中不可能发生）
    non_increasing, running = 0, None
    for _, _, amount in bids:
        if running is not None and amount <= running:
            non_increasing += 1
        running = amount if running is None else max(running, amount)
    duplicate_amounts = len(amounts) - len(set(amounts))
    winners_at_max = len({b[1] for b in bids if b[2] == max_amount}) if bids else 0
    last_bidder = bids[-1][1] if bids else None
    return {
        "bids": len(bids),
        "current_price": current_price,
        "max_bid": max_amount,
        "price_mismatch": int(current_price != max_amount),          # 详情价 ≠ 最高有效出价（丢失更新）
        "leader_mismatch": int(bids != [] and leader_id != last_bidder),  # 领先者 ≠ 最后一笔有效出价人
        "non_increasing_bids": non_increasing,
        "duplicate_amounts": duplicate_amounts,                     # 同一价格被受理多次（"一价多卖"）
        "winners_at_max_price": winners_at_max,                     # 最高价上的不同出价人数，正确应为 1
    }


def wait_http(url, timeout=90):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            urllib.request.urlopen(url, timeout=2)
            return
        except urllib.error.HTTPError:
            return  # 401 等也说明服务已就绪
        except Exception:
            time.sleep(0.5)
    raise RuntimeError("backend did not start: " + url)


def start_backend(args, scheme, log_path):
    cmd = [args.java, "-Xms512m", "-Xmx1g", "-jar", args.jar,
           f"--server.port={args.port}",
           f"--spring.datasource.url=jdbc:mysql://{args.db_host}:{args.db_port}/property_auction",
           f"--spring.datasource.username={args.db_user}", f"--spring.datasource.password={args.db_password}",
           f"--auction.bidding.concurrency={scheme}", "--auction.anti-sniping.enabled=false",
           "--auction.closing.enabled=false", "--logging.level.root=WARN"] + list(args.backend_arg)
    log = open(log_path, "w", encoding="utf-8")
    proc = subprocess.Popen(cmd, stdout=log, stderr=subprocess.STDOUT)
    wait_http(f"http://127.0.0.1:{args.port}/api/auctions")
    warm_pool(args)
    return proc, log


def warm_pool(args, timeout=240):
    """/api/auctions 未登录时直接返回 401，不碰数据库；Hikari 连接池要到第一次取连接时才初始化。
    机器繁忙时初始化可能耗时数十秒，期间所有请求都卡在 HikariDataSource 的锁上。
    因此先用一次真实登录把连接池热起来，再开始压测。"""
    body = json.dumps({"username": "buyer_a", "password": "demo-password"}).encode()
    deadline = time.time() + timeout
    while time.time() < deadline:
        req = urllib.request.Request(f"http://127.0.0.1:{args.port}/api/login", data=body, method="POST",
                                     headers={"content-type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                if r.status == 200:
                    time.sleep(3)  # 留时间让连接池补齐 minimum-idle
                    return
        except Exception:
            time.sleep(1)
    raise RuntimeError("connection pool did not warm up")


def run_jmeter(args, auction_id, threads, duration, jtl):
    if jtl.exists():
        jtl.unlink()
    cmd = [args.jmeter, "-n", "-t", str(args.plan), "-l", str(jtl),
           f"-Jport={args.port}", f"-JauctionId={auction_id}", f"-Jthreads={threads}",
           f"-Jramp={args.ramp}", f"-Jduration={duration}",
           f"-JthinkMin={args.think_min}", f"-JthinkRange={args.think_range}",
           "-Jjmeter.save.saveservice.output_format=csv", "-Jsample_variables=bizCode",
           "-Jjmeter.save.saveservice.timestamp_format=ms"]
    env = dict(os.environ, JAVA_HOME=str(pathlib.Path(args.java).parents[1]),
               HEAP="-Xms1g -Xmx2g")
    subprocess.run(cmd, check=True, env=env, stdout=subprocess.DEVNULL)


def percentile(values, p):
    if not values:
        return None
    values = sorted(values)
    k = (len(values) - 1) * p / 100
    f, c = int(k), min(int(k) + 1, len(values) - 1)
    return values[f] + (values[c] - values[f]) * (k - f)


def analyse(jtl, ramp):
    rows = list(csv.DictReader(open(jtl, encoding="utf-8")))
    start = min(int(r["timeStamp"]) for r in rows)
    # 去掉加压阶段，只统计稳态窗口
    steady = [r for r in rows if int(r["timeStamp"]) >= start + ramp * 1000]
    end = max(int(r["timeStamp"]) + int(r["elapsed"]) for r in steady)
    window = (end - (start + ramp * 1000)) / 1000
    bids = [r for r in steady if r["label"] == "出价"]
    reads = [r for r in steady if r["label"] == "查询行情"]
    codes = {}
    for r in bids:
        key = r["responseCode"] if r["responseCode"] in ("201", "409") else "error"
        codes[key] = codes.get(key, 0) + 1
    biz = {}
    for r in bids:
        if r["responseCode"] == "409":
            biz[r.get("bizCode", "")] = biz.get(r.get("bizCode", ""), 0) + 1
    lat = [int(r["elapsed"]) for r in bids]
    rlat = [int(r["elapsed"]) for r in reads]
    all_accepted = sum(1 for r in rows if r["label"] == "出价" and r["responseCode"] == "201")
    return {
        "window_s": round(window, 2),
        "bid_requests": len(bids),
        "bid_rps": round(len(bids) / window, 1),
        "accepted": codes.get("201", 0),
        "accepted_per_s": round(codes.get("201", 0) / window, 1),
        "conflict_409": codes.get("409", 0),
        "conflict_rate": round(codes.get("409", 0) / len(bids) * 100, 2) if bids else 0,
        "errors": codes.get("error", 0),
        "error_rate": round(codes.get("error", 0) / len(bids) * 100, 3) if bids else 0,
        "biz_codes": biz,
        "bid_avg_ms": round(statistics.mean(lat), 1),
        "bid_p50_ms": percentile(lat, 50),
        "bid_p95_ms": percentile(lat, 95),
        "bid_p99_ms": percentile(lat, 99),
        "read_p95_ms": percentile(rlat, 95),
        "total_rps": round((len(bids) + len(reads)) / window, 1),
        "accepted_total_incl_ramp": all_accepted,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jmeter", required=True)
    parser.add_argument("--jar", required=True)
    parser.add_argument("--java", required=True)
    parser.add_argument("--plan", default=str(pathlib.Path(__file__).with_name("bid-contention.jmx")))
    parser.add_argument("--out", required=True)
    parser.add_argument("--port", type=int, default=8061)
    parser.add_argument("--db-host", default="127.0.0.1")
    parser.add_argument("--db-port", type=int, default=3307)
    parser.add_argument("--db-user", default="root")
    parser.add_argument("--db-password", default="")
    parser.add_argument("--threads", default="50,100,200")
    parser.add_argument("--schemes", default=",".join(SCHEMES))
    parser.add_argument("--duration", type=int, default=30)
    parser.add_argument("--ramp", type=int, default=2)
    parser.add_argument("--repeats", type=int, default=1)
    # 调优实验：透传给后端的启动参数（可重复），如 --backend-arg=--spring.datasource.hikari.maximum-pool-size=20
    parser.add_argument("--backend-arg", action="append", default=[])
    # 思考时间：每轮"查询行情"前等待 thinkMin + [0, thinkRange) 毫秒；默认 0 即极限压力（闭环、无停顿）
    parser.add_argument("--think-min", type=int, default=0)
    parser.add_argument("--think-range", type=int, default=0)
    parser.add_argument("--label", default="")
    args = parser.parse_args()

    out = pathlib.Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    threads_list = [int(t) for t in args.threads.split(",")]
    ensure_bidders(args, max(threads_list))
    results = []
    for scheme in args.schemes.split(","):
        proc, log = start_backend(args, scheme, out / f"backend-{scheme}.log")
        try:
            warm = create_auction(args, f"预热-{scheme}")
            run_jmeter(args, warm, 50, 10, out / f"warmup-{scheme}.jtl")
            for threads in threads_list:
                for rep in range(1, args.repeats + 1):
                    auction_id = create_auction(args, f"压测-{scheme}-{threads}-{rep}")
                    jtl = out / f"{scheme}-{threads}-r{rep}.jtl"
                    print(f"[{scheme}] threads={threads} rep={rep} auction={auction_id}", flush=True)
                    run_jmeter(args, auction_id, threads, args.duration, jtl)
                    row = {"label": args.label, "scheme": scheme, "scheme_name": SCHEME_NAMES[scheme],
                           "threads": threads, "repeat": rep, "auction_id": auction_id}
                    row.update(analyse(jtl, args.ramp))
                    row.update(consistency(args, auction_id))
                    print(json.dumps(row, ensure_ascii=False), flush=True)
                    results.append(row)
        finally:
            proc.terminate()
            try:
                proc.wait(20)
            except subprocess.TimeoutExpired:
                proc.kill()
            log.close()
    (out / "summary.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    keys = [k for k in results[0] if k != "biz_codes"] + ["biz_codes"]
    with open(out / "summary.csv", "w", newline="", encoding="utf-8-sig") as f:
        writer = csv.DictWriter(f, fieldnames=keys)
        writer.writeheader()
        for r in results:
            writer.writerow({**r, "biz_codes": json.dumps(r["biz_codes"], ensure_ascii=False)})
    print("done ->", out)


if __name__ == "__main__":
    main()
