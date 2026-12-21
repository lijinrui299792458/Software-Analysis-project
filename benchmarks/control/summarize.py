"""Validate control-flow experiment logs and report per-method medians."""
import argparse
import csv
import re
from collections import defaultdict
from pathlib import Path
from statistics import median

HERE = Path(__file__).resolve().parent
CONFIGS = "Interval Octagon Assert Synth1 Guided1 Guided2 Guided3".split()
METHODS = re.findall(r"static void (\w+)\(", (HERE / "Control.java").read_text())
TRUE = [m for m in METHODS if not m.startswith("bad")]
FALSE = [m for m in METHODS if m.startswith("bad")]


def summary(path, repeat):
    samples = defaultdict(dict)
    geometry = defaultdict(set)
    with path.open() as raw:
        for row in csv.DictReader(raw):
            method, config, trial = row["method"], row["config"], int(row["trial"])
            key = (method, config)
            if trial in samples[key] or method not in METHODS or config not in CONFIGS:
                raise ValueError(f"Unexpected measurement {key}, trial {trial}")
            if row["result"] not in ("PROVED", "UNKNOWN"):
                raise ValueError(row)
            if row["result"] == "PROVED" and method in FALSE:
                raise ValueError(f"False positive: {key}")
            if int(row['fallback']) != int(method.startswith('catch')):
                raise ValueError(f"Unexpected fallback: {key}")
            if (int(row['max_entries']) == 2) != (method.startswith("entry") or method == "badEntry"):
                raise ValueError(f"Unexpected second entry: {key}")
            geometry[method].add(tuple(int(row[k]) for k in ("regions","cuts","max_entries")))
            samples[key][trial] = row
    trials = set(range(1, repeat + 1))
    passed = defaultdict(set)
    times = {}
    queries = {}
    for method in METHODS:
        if len(geometry[method]) != 1:
            raise ValueError(f"Missing or inconsistent loop geometry: {method}")
        for config in CONFIGS:
            key = method, config
            if set(samples[key]) != trials:
                raise ValueError(f"Missing trials: {key}")
            rows = samples[key].values()
            verdicts = {r['result'] for r in rows}
            if len(verdicts) > 1:
                raise ValueError(f"Unstable result: {key}")
            if verdicts == {"PROVED"}:
                passed[config].add(method)
            times[key] = median(int(r["elapsed_ns"]) for r in rows) / 1e6
            queries[key] = median(int(r["queries"]) for r in rows)

    def table(headers, rows):
        return ["| " + " | ".join(headers) + " |", "| --- |" + " ---: |" * (len(headers)-1)] + [
            "| " + " | ".join(map(str, r)) + " |" for r in rows] + [""]

    status = "所有逐例结论稳定，没有误证。" if repeat > 1 else "本轮没有误证。"
    lines = ["# 复杂控制流基准", "",
             f"{len(TRUE)} 条真断言，{len(FALSE)} 条假断言，{repeat} 次测量。{status}"
             "逐例耗时和查询数取中位数，总计为逐例中位数之和。预算和求解器未知计数覆盖所有正式测量。", ""]
    stats = []
    for c in CONFIGS:
        ms = [times[m,c] for m in METHODS]
        rows = [r for m in METHODS for r in samples[m,c].values()]
        budget = sum(int(r["budgets"]) > 0 for r in rows)
        unknown = sum(int(r["unknowns"]) for r in rows)
        stats.append([c, f"{len(passed[c])}/{len(TRUE)}", f"{len(passed[c])/len(TRUE):.1%}",
                      f"{sum(ms):.1f}", f"{median(ms):.1f}", f"{max(ms):.1f}",
                      sum(queries[m,c] for m in METHODS), budget, unknown])
    lines += table(["模式", "证明数", "证明率", "总 ms", "中位 ms", "最大 ms", "查询数", "触及预算的运行", "Z3 未知"], stats)
    core = [m for m in TRUE if not m.startswith(("depth","catch"))]
    lines += ["## 分组与开销", "", "多切分点子集排除四个深度对照与两个异常回退正例。负例耗时计入总耗时。", ""]
    lines += table(["配置","多切分点子集","负例总 ms","最慢三例的占比","低于 100 ms 的方法数"], [
        [c, f"{len(passed[c].intersection(core))}/{len(core)}",
         f"{sum(times[m,c] for m in FALSE):.1f}",
         f"{sum(sorted(times[m,c] for m in METHODS)[-3:])/sum(times[m,c] for m in METHODS):.1%}",
         sum(times[m,c]<100 for m in METHODS)] for c in CONFIGS])
    lines += ["## 搜索预算与求解器未知记录", "", "按正式测量次数统计。各例触及预算的运行次数与求解器返回未知的查询总数分开计算。", ""]
    diagnostics = []
    for m in METHODS:
        for c in CONFIGS:
            rows = samples[m,c].values()
            hits = sum(int(r['budgets'])>0 for r in rows)
            unknowns = sum(int(r['unknowns']) for r in rows)
            if hits or unknowns:
                diagnostics.append([m,c,hits,unknowns])
    lines += table(["方法","配置","触及预算的运行","Z3 未知"], diagnostics)
    lines += ["## 逐例结果", "", "✓ 为 PROVED，? 为 UNKNOWN，时间单位为毫秒。结构列为有环分量数、切分点总数和单分量最多入口数。异常回退未提取切分点。", ""]
    lines += table(["方法", "结构", *CONFIGS], [
        [m, "/".join(map(str, next(iter(geometry[m]))))] +
        [("✓" if m in passed[c] else "?") + f" {times[m,c]:.2f}" for c in CONFIGS] for m in METHODS])
    lines += ["## 各轮总耗时（ms）",""]
    lines += table(["轮次", *CONFIGS], [[t]+[round(sum(int(samples[m,c][t]["elapsed_ns"]) for m in METHODS)/1e6,2) for c in CONFIGS] for t in sorted(trials)])
    def names(methods):
        return "、".join(f"`{m}`" for m in sorted(methods)) or "无"

    lines += ["## 证明变化", ""]
    for a, b in [("Interval","Octagon"),("Octagon","Guided3"),("Assert","Guided1"),("Guided1","Guided2"),("Guided2","Guided3")]:
        lost = passed[a] - passed[b]
        change = f"失去 {names(lost)}" if lost else "保留原有证明"
        lines.append(f"- {a} → {b} 新增 {names(passed[b] - passed[a])}，{change}。")
    lines += ["","## 逐例查询数",""]
    lines += table(["方法", *CONFIGS], [[m]+[queries[m,c] for c in CONFIGS] for m in METHODS])
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path, nargs="?", default=HERE.parents[1]/"output/control")
    parser.add_argument("--repeat", type=int, default=3)
    args = parser.parse_args()
    if args.repeat < 1:
        parser.error("repeat must be positive")
    result = summary(args.folder / "raw.csv", args.repeat)
    (args.folder / "results.md").write_text(result, encoding="utf-8")
    print(result)
