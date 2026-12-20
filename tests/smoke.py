"""Exercise the public CLI from outside the project, without a grading harness."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
DEMO = ROOT / "examples/demo/Branches.java"


def analyze(*args):
    return subprocess.run([ROOT / "analyze", *args], cwd=work, check=True,
                          stdout=subprocess.PIPE, text=True).stdout


with tempfile.TemporaryDirectory(prefix="analysis test ") as work:
    sources = Path(work) / "demo project"
    sources.mkdir()
    (sources / DEMO.name).write_text(DEMO.read_text().replace("box.value = -1;", "box.value = Helper.value();"))
    (sources / "Helper.java").write_text("package demo; class Helper { static int value() { return -1; } }")
    report = analyze("static", sources, "--entry", "demo.Branches")
    assert "alloc #1" in report and "points-to [1]" in report, report
    assert "value  sign -" in report, report

    result = Path(work) / "out" / "witness.txt"
    assert not analyze("symbolic", DEMO, "--method", "choose", "--line", "21", "-o", result)
    assert "L21: (42)" in result.read_text(), result.read_text()

    report = analyze("static", ROOT / "examples/a5/BranchPointer.java")
    assert "5: 1 2 3\n6: -0" in report, report

    report = analyze("symbolic", ROOT / "examples/b2/ArrayIndex.java")
    assert "reach #1: ([-3, 1, 2, 2] 3)" in report, report
    assert "reach #2: no witness within bounds" in report, report
    failure = subprocess.run([ROOT / "analyze", "static", sources / DEMO.name, "-o", sources / DEMO.name],
                             cwd=work, capture_output=True, text=True)
    assert failure.returncode != 0 and "overwrite" in failure.stderr, failure
    print("CLI smoke tests passed")
