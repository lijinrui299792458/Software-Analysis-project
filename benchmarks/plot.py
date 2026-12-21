"""Optional figure for an existing run. Requires matplotlib."""
import csv
from pathlib import Path
from statistics import median
import sys

import matplotlib.pyplot as plt
from matplotlib.ticker import PercentFormatter

from run import configurations, summarize


def plot(directory):
    raw = (directory / "raw.csv").read_text()
    summarize(raw)  # Reject incomplete or inconsistent data before plotting.
    rows = list(csv.DictReader(raw.splitlines()))
    configs = configurations(rows)
    cases = {r["method"] for r in rows}
    positives = [m for m in cases if not m.startswith("bad")]
    trials = sorted({int(r["trial"]) for r in rows})
    times = {(r["config"], r["method"], int(r["trial"])): int(r["elapsed_ns"]) / 1e6 for r in rows}
    fig, ax = plt.subplots(figsize=(10, 5.4), layout="constrained")
    for name in configs:
        color = "#116b60" if name.startswith("Synth") else "#455584"
        x = sum(median(times[name, m, i] for i in trials) for m in cases)
        y = len({r["method"] for r in rows if r["config"] == name and r["result"] == "PROVED"}) / len(positives)
        totals = [sum(times[name, m, i] for m in cases) for i in trials]
        ax.scatter(totals, [y] * len(trials), color=color, alpha=.38, s=35, linewidth=0)
        ax.scatter(x, y, color=color, s=94, edgecolor="white", zorder=3)
        # These configurations often prove exactly the same number of cases.
        below = name in {"Synth3", "Octagon"}
        ax.annotate(f"{name}   {y:.0%}", (x, y), xytext=(0, -10 if below else 10),
                    textcoords="offset points", ha="center", va="top" if below else "bottom",
                    color=color, weight="bold", fontsize=11)
    ax.set(xlim=(0, max(sum(times[c, m, i] for m in cases) for c in configs for i in trials) * 1.08),
           ylim=(0, 1), xlabel="Analysis time for the full suite (ms)", ylabel="Valid assertions proved")
    ax.yaxis.set_major_formatter(PercentFormatter(1))
    ax.set_axisbelow(True)
    ax.grid(color="#e3e7ed")
    ax.spines[:].set_visible(False)
    ax.tick_params(length=0, pad=6)
    runs = "run" if len(trials) == 1 else "runs"
    ax.set_title(f"{len(cases)} programs  /  {len(positives)} valid assertions  /  {len(trials)} timed {runs}",
                 loc="left", weight="bold", pad=12, fontsize=14)
    fig.savefig(directory / "comparison.png", dpi=150)
    plt.close(fig)


if __name__ == "__main__":
    plot(Path(sys.argv[1]))
