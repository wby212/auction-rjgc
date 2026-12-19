"""
NFR-05 落槌时延实测：到达截止时间后多久完成落槌判定（目标 < 1 s）。

做法：以默认配置（定时任务每 1 s 扫描一次）启动后端；建 N 场拍卖，截止时间依次错开 0.37 s，
使截止时刻均匀落在扫描周期的不同相位；一半有出价（应 SOLD），一半无人出价（应 UNSOLD）。
每 10 ms 用数据库时间轮询一次，记录每场"首次观察到已落槌"的时刻，时延 = 该时刻 − end_at。

示例：
  python perf/measure_closing.py --jar target/auction-rjgc-0.0.1-SNAPSHOT.jar \
      --java "C:/Program Files/Java/jdk-21.0.11/bin/java.exe" --out ../perf-tuning/closing.json
"""
import argparse
import json
import pathlib
import statistics
import subprocess
import time
import urllib.error
import urllib.request

import pymysql


def connect(args):
    return pymysql.connect(host=args.db_host, port=args.db_port, user=args.db_user, password=args.db_password,
                           database="property_auction", autocommit=True, charset="utf8mb4")


def wait_http(url, timeout=90):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            urllib.request.urlopen(url, timeout=2)
            return
        except urllib.error.HTTPError:
            return
        except Exception:
            time.sleep(0.5)
    raise RuntimeError("backend did not start")


def warm_pool(port, timeout=240):
    """先登录一次，确保 Hikari 连接池已初始化，避免把冷启动时间算进落槌时延。"""
    body = json.dumps({"username": "buyer_a", "password": "demo-password"}).encode()
    deadline = time.time() + timeout
    while time.time() < deadline:
        req = urllib.request.Request(f"http://127.0.0.1:{port}/api/login", data=body, method="POST",
                                     headers={"content-type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                if r.status == 200:
                    time.sleep(3)
                    return
        except Exception:
            time.sleep(1)
    raise RuntimeError("connection pool did not warm up")


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--jar", required=True)
    p.add_argument("--java", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--port", type=int, default=8062)
    p.add_argument("--count", type=int, default=30)
    p.add_argument("--db-host", default="127.0.0.1")
    p.add_argument("--db-port", type=int, default=3307)
    p.add_argument("--db-user", default="root")
    p.add_argument("--db-password", default="")
    # 如 --backend-arg=--auction.closing.interval-ms=500
    p.add_argument("--backend-arg", action="append", default=[])
    args = p.parse_args()

    log = open(pathlib.Path(args.out).with_suffix(".log"), "w", encoding="utf-8")
    backend = subprocess.Popen([args.java, "-jar", args.jar, f"--server.port={args.port}",
                                f"--spring.datasource.url=jdbc:mysql://{args.db_host}:{args.db_port}/property_auction",
                                f"--spring.datasource.username={args.db_user}",
                                f"--spring.datasource.password={args.db_password}",
                                "--auction.anti-sniping.enabled=false", "--logging.level.root=WARN"]
                               + list(args.backend_arg),
                               stdout=log, stderr=subprocess.STDOUT)
    try:
        wait_http(f"http://127.0.0.1:{args.port}/api/auctions")
        warm_pool(args.port)
        conn = connect(args)
        cur = conn.cursor()
        cur.execute("SELECT id FROM app_user WHERE username = 'seller_demo'")
        seller = cur.fetchone()[0]
        cur.execute("SELECT id FROM app_user WHERE username = 'buyer_a'")
        buyer = cur.fetchone()[0]

        auctions = {}
        for i in range(args.count):
            cur.execute("INSERT INTO property (seller_id, title, address, community, area, layout) "
                        "VALUES (%s, %s, '落槌时延路 1 号', '测试小区', 90, '三室两厅')", (seller, f"落槌时延-{i}"))
            pid = cur.lastrowid
            offset_us = int((3 + i * 0.37) * 1_000_000)
            cur.execute("INSERT INTO auction (property_id, start_price, step, start_at, end_at, status) VALUES "
                        "(%s, 1000000, 10000, NOW(6) - INTERVAL 1 MINUTE, NOW(6) + INTERVAL %s MICROSECOND, 'APPROVED')",
                        (pid, offset_us))
            aid = cur.lastrowid
            if i % 2 == 0:  # 一半场次有出价
                cur.execute("INSERT INTO bid (auction_id, bidder_id, amount, accepted_at) VALUES (%s, %s, 1000000, NOW(6))",
                            (aid, buyer))
                cur.execute("UPDATE auction SET current_price = 1000000, leader_id = %s WHERE id = %s", (buyer, aid))
            auctions[aid] = None

        ids = ",".join(str(a) for a in auctions)
        deadline = time.time() + 3 + args.count * 0.37 + 10
        results = {}
        while len(results) < len(auctions) and time.time() < deadline:
            cur.execute(f"SELECT id, status, end_at, NOW(6) FROM auction WHERE id IN ({ids})")
            for aid, status, end_at, now in cur.fetchall():
                if aid not in results and status != "APPROVED":
                    results[aid] = {"status": status, "latency_ms": round((now - end_at).total_seconds() * 1000, 1)}
            time.sleep(0.01)

        latencies = [r["latency_ms"] for r in results.values()]
        wrong = sum(1 for aid, r in results.items()
                    if r["status"] != ("SOLD" if (list(auctions).index(aid) % 2 == 0) else "UNSOLD"))
        summary = {
            "count": len(auctions), "closed": len(results), "wrong_outcome": wrong,
            "min_ms": min(latencies), "avg_ms": round(statistics.mean(latencies), 1),
            "p95_ms": sorted(latencies)[int(len(latencies) * 0.95) - 1], "max_ms": max(latencies),
            "within_1s": sum(1 for x in latencies if x < 1000),
        }
        pathlib.Path(args.out).write_text(json.dumps({"summary": summary, "rows": results}, ensure_ascii=False, indent=2),
                                          encoding="utf-8")
        print(json.dumps(summary, ensure_ascii=False))
        # 清理
        cur.execute(f"DELETE FROM bid WHERE auction_id IN ({ids})")
        cur.execute(f"SELECT property_id FROM auction WHERE id IN ({ids})")
        pids = ",".join(str(r[0]) for r in cur.fetchall())
        cur.execute(f"DELETE FROM auction WHERE id IN ({ids})")
        cur.execute(f"DELETE FROM property WHERE id IN ({pids})")
    finally:
        backend.terminate()
        try:
            backend.wait(20)
        except subprocess.TimeoutExpired:
            backend.kill()
        log.close()


if __name__ == "__main__":
    main()
