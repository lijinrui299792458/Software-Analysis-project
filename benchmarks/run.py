#!/usr/bin/env python3
"""Run the loop suite on the built analyzer, or summarize a previous run."""
import argparse
import csv
import os
import re
import subprocess
import tempfile
from collections import defaultdict
from pathlib import Path
from statistics import median

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
BUILD = ROOT / "Tai-e/build"
CONFIGS = ["Interval", "Octagon", "Unit1", "Synth1", "Synth2", "Synth3", "Assert", "NoGuards", "Guided"]


def run(warmup, repeat):
    jars = list(BUILD.glob("tai-e-all-*.jar"))
    if len(jars) != 1:
        raise SystemExit("Run make build first")
    with tempfile.TemporaryDirectory(prefix="sa-bench-") as temp:
        def execute(*cmd):
            subprocess.run(cmd, cwd=temp, check=True)

        execute("javac", "--release", "17", "-g", "-proc:none", "-encoding", "UTF-8",
                "-d", "classes", "-sourcepath", ROOT / "support", HERE / "Loops.java")
        execute("javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                "-cp", jars[0], "-d", "runner", HERE / "Runner.java")
        execute("java", "-Xmx1g", f"-Djava.library.path={BUILD / 'smt-native'}",
                "-cp", os.pathsep.join(["runner", str(jars[0])]), "pku.relational.Runner",
                str(warmup), str(repeat))
        return (Path(temp) / "raw.csv").read_text()


def configurations(rows):
    # Existing reference CSVs predate assertion guidance.
    original = CONFIGS[:6]
    return original if {r["config"] for r in rows} == set(original) else CONFIGS


def summarize(raw, expected_trials=None):
    rows = list(csv.DictReader(raw.splitlines()))
    configs = configurations(rows) if expected_trials is None else CONFIGS
    trials = {int(r["trial"]) for r in rows}
    if not trials or trials != set(range(1, 1 + (expected_trials or len(trials)))):
        raise ValueError("Missing benchmark trials")
    methods = re.findall(r"static void (\w+)\(", (HERE / "Loops.java").read_text())
    valid = {m for m in methods if not m.startswith("bad")}
    negative = set(methods) - valid
    data = defaultdict(list)
    for r in rows:
        data[r["method"], r["config"]].append(r)
    if set(data) != {(m, c) for m in methods for c in configs}:
        raise ValueError("Results do not match the suite")
    proved = {c: set() for c in configs}
    ms = {}
    for (m, c), group in data.items():
        if len(group) != len(trials) or {int(r["trial"]) for r in group} != trials:
            raise ValueError(f"Duplicate or missing measurement for {m} / {c}")
        results = {r["result"] for r in group}
        if results == {"PROVED"}:
            if m in negative:
                raise ValueError(f"Invalid proof for {m} / {c}")
            proved[c].add(m)
        elif results != {"UNKNOWN"}:
            raise ValueError(f"Unstable or invalid result for {m} / {c}: {results}")
        ms[m, c] = median(int(r["elapsed_ns"]) for r in group) / 1e6

    lines = ["# 循环分析实测结果", "",
             f"{len(valid)} 条真断言，{len(negative)} 条假断言，每种配置各测 {len(trials)} 次。"
             "时间包含新建和关闭 Z3 上下文，排除编译、JVM 启动和 Tai-e IR 构建。"
             "每例先取耗时中位数，再对全部用例求和。SMT 查询数按每轮全套实验的总数取中位数。",
             "", "| 配置 | 真断言证明数 | 证明率 | 假断言误证 | 总耗时 ms | 相对区间 | SMT 查询数 |",
             "| --- | ---: | ---: | ---: | ---: | ---: | ---: |"]
    totals = {c: sum(ms[m, c] for m in methods) for c in configs}
    for c in configs:
        count = len(proved[c])
        queries = median(sum(int(r["queries"]) for r in rows if r["config"] == c
                             and int(r["trial"]) == t) for t in trials)
        lines.append(f"| {c} | {count}/{len(valid)} | {count/len(valid):.1%} | 0/{len(negative)} "
                     f"| {totals[c]:.1f} | {totals[c]/totals['Interval']:.2f}× | {queries:g} |")
    lines += ["", f"所有计时样本中，求解器返回 UNKNOWN 共 {sum(int(r['unknowns']) for r in rows)} 次。",
              "", "## 各次完整运行耗时", "",
              "每行直接累加同一轮的全部用例，单位为毫秒，包含该轮偶发的慢查询和 JVM 停顿。",
              "", "| 轮次 | " + " | ".join(configs) + " |", "| --- |" + " ---: |" * len(configs)]
    for trial in sorted(trials):
        sums = [sum(int(r["elapsed_ns"]) for r in rows
                    if int(r["trial"]) == trial and r["config"] == c) for c in configs]
        lines.append(f"| {trial} | " + " | ".join(f"{s/1e6:.1f}" for s in sums) + " |")
    lines += ["", "## 成对比较", "", "| 对照 → 实验 | 新增 / 丢失 | 证明率变化 | 耗时变化 |",
              "| --- | ---: | ---: | ---: |"]
    for a, b in [("Interval", "Octagon"), ("Interval", "Synth1"), ("Octagon", "Synth1"),
                 ("Unit1", "Synth1"), ("Synth1", "Synth2"), ("Synth2", "Synth3"),
                 ("Synth1", "Synth3"), ("Octagon", "Synth3"), ("Assert", "Guided"),
                 ("NoGuards", "Guided"), ("Synth3", "Guided")]:
        if a not in configs or b not in configs:
            continue
        gain, loss = proved[b] - proved[a], proved[a] - proved[b]
        delta = (len(gain) - len(loss)) / len(valid)
        lines.append(f"| {a} → {b} | {len(gain)} / {len(loss)} | {delta*100:+.1f} 个百分点 "
                     f"| {totals[b]-totals[a]:+.1f} ms ({totals[b]/totals[a]-1:+.1%}) |")
    lines += ["", "## 逐例结果", "", "✓ 表示 PROVED，? 表示 UNKNOWN。数字为毫秒。"
              "以 bad 开头的是负例，预期均为 UNKNOWN。", "",
              "| 方法 | " + " | ".join(configs) + " |", "| --- |" + " ---: |" * len(configs)]
    for m in methods:
        cells = [f"{'✓' if m in proved[c] else '?'} {ms[m, c]:.2f}" for c in configs]
        lines.append(f"| {m} | " + " | ".join(cells) + " |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--warmup", type=int, default=2)
    parser.add_argument("--repeat", type=int, default=7)
    parser.add_argument("--from-csv", type=Path, help="summarize existing measurements")
    parser.add_argument("--out", type=Path, default=ROOT / "output/benchmarks")
    args = parser.parse_args()
    if args.warmup < 0 or args.repeat < 1:
        parser.error("warmup must be non-negative and repeat must be positive")
    raw = args.from_csv.read_text() if args.from_csv else run(args.warmup, args.repeat)
    summary = summarize(raw, None if args.from_csv else args.repeat)
    args.out.mkdir(parents=True, exist_ok=True)
    if not args.from_csv:
        (args.out / "raw.csv").write_text(raw)
    (args.out / "results.md").write_text(summary, encoding="utf-8")
    print(summary)
