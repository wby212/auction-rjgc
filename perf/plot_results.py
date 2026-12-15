"""把 run_benchmark.py 生成的 summary.json 汇总为对比表（Markdown/CSV）和图表（PNG）。

用法：python perf/plot_results.py ../perf-results
"""
import json
import pathlib
import statistics
import sys

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt

plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei", "DejaVu Sans"]
plt.rcParams["axes.unicode_minus"] = False

ORDER = ["none", "pessimistic", "optimistic"]
NAMES = {"none": "方案0 无锁", "pessimistic": "方案A 悲观行锁", "optimistic": "方案B 乐观CAS"}
COLORS = {"none": "#C0504D", "pessimistic": "#4F81BD", "optimistic": "#9BBB59"}
METRICS = ["bid_rps", "accepted_per_s", "bid_avg_ms", "bid_p50_ms", "bid_p95_ms", "bid_p99_ms", "conflict_rate",
           "error_rate", "bids", "non_increasing_bids", "duplicate_amounts", "price_mismatch", "leader_mismatch",
           "winners_at_max_price"]


def aggregate(rows):
    groups = {}
    for r in rows:
        groups.setdefault((r["scheme"], r["threads"]), []).append(r)
    agg = {}
    for key, rs in groups.items():
        a = {"n": len(rs)}
        for m in METRICS:
            vals = [r[m] for r in rs]
            a[m] = statistics.mean(vals)
            a[m + "_sd"] = statistics.stdev(vals) if len(vals) > 1 else 0
            a[m + "_max"] = max(vals)
        a["multi_winner_runs"] = sum(1 for r in rs if r["winners_at_max_price"] > 1)
        agg[key] = a
    return agg


def bar(ax, agg, threads, metric, title, ylabel):
    width = 0.26
    for i, s in enumerate(ORDER):
        xs = [j + (i - 1) * width for j in range(len(threads))]
        ys = [agg[(s, t)][metric] for t in threads]
        es = [agg[(s, t)][metric + "_sd"] for t in threads]
        ax.bar(xs, ys, width, yerr=es, capsize=3, label=NAMES[s], color=COLORS[s])
        for x, y in zip(xs, ys):
            ax.text(x, y, f"{y:.0f}" if y >= 10 else f"{y:.1f}", ha="center", va="bottom", fontsize=8)
    ax.set_xticks(range(len(threads)), [f"{t} 并发" for t in threads])
    ax.set_title(title)
    ax.set_ylabel(ylabel)
    ax.grid(axis="y", alpha=0.3)


def main():
    out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "../perf-results")
    rows = json.loads((out / "summary.json").read_text(encoding="utf-8"))
    agg = aggregate(rows)
    threads = sorted({r["threads"] for r in rows})

    fig, axes = plt.subplots(1, 2, figsize=(12, 4.2))
    bar(axes[0], agg, threads, "bid_rps", "出价接口吞吐量（请求/秒，越高越好）", "请求/秒")
    bar(axes[1], agg, threads, "accepted_per_s", "有效出价受理速率（笔/秒）", "笔/秒")
    axes[0].legend()
    fig.tight_layout()
    fig.savefig(out / "fig1-throughput.png", dpi=160)

    fig, ax = plt.subplots(figsize=(8, 4.5))
    for s in ORDER:
        for metric, style in (("bid_p50_ms", ":"), ("bid_p95_ms", "-"), ("bid_p99_ms", "--")):
            ax.plot(threads, [agg[(s, t)][metric] for t in threads], style, marker="o", color=COLORS[s],
                    label=f"{NAMES[s]} {metric.split('_')[1].upper()}")
    ax.axhline(300, color="gray", lw=1)
    ax.text(threads[0], 305, "NFR-02：P99 < 300 ms", color="gray", fontsize=8)
    ax.set_xticks(threads)
    ax.set_xlabel("并发竞买人数")
    ax.set_ylabel("出价响应时间（ms）")
    ax.set_title("出价响应时间分位数随并发数的变化")
    ax.grid(alpha=0.3)
    ax.legend(fontsize=7, ncol=3)
    fig.tight_layout()
    fig.savefig(out / "fig2-latency.png", dpi=160)

    fig, axes = plt.subplots(1, 2, figsize=(12, 4.2))
    bar(axes[0], agg, threads, "duplicate_amounts", "被重复受理的出价笔数（正确应为 0）", "笔")
    bar(axes[1], agg, threads, "error_rate", "出价错误率（HTTP 5xx，%）", "%")
    axes[0].legend()
    fig.tight_layout()
    fig.savefig(out / "fig3-correctness.png", dpi=160)

    lines = ["| 方案 | 并发 | 出价吞吐(请求/秒) | 有效出价(笔/秒) | 平均(ms) | P50 | P95 | P99 | 409 比例 | 5xx 错误率 | 重复受理笔数 | 最高价多人中标轮次 |",
             "|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for s in ORDER:
        for t in threads:
            a = agg[(s, t)]
            lines.append(
                f"| {NAMES[s]} | {t} | {a['bid_rps']:.0f} ± {a['bid_rps_sd']:.0f} | {a['accepted_per_s']:.1f} | "
                f"{a['bid_avg_ms']:.1f} | {a['bid_p50_ms']:.0f} | {a['bid_p95_ms']:.0f} | {a['bid_p99_ms']:.0f} | "
                f"{a['conflict_rate']:.1f}% | {a['error_rate']:.2f}% | {a['duplicate_amounts']:.0f} | "
                f"{a['multi_winner_runs']}/{a['n']} |")
    (out / "table.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
