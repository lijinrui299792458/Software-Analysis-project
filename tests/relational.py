"""End-to-end checks of the relational mode, including negative controls."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
EXAMPLES = ROOT / "examples/relational"


def analyze(name, *options, success=True):
    source = EXAMPLES / (name + ".java") if isinstance(name, str) else name
    run = subprocess.run([ROOT / "analyze", "relational", source, *options],
                         cwd=work, text=True, capture_output=True)
    assert (run.returncode == 0) == success, (run.stdout, run.stderr)
    print(source.stem, *options, "ok", flush=True)
    return run.stdout if success else run.stderr


def results(report):
    return [line.split()[-1] for line in report.splitlines() if line.startswith("Assert ")]


with tempfile.TemporaryDirectory(prefix="relational test ") as work:
    baseline = analyze("Growth", "--rounds", "0")
    assert "round 1" not in baseline and results(baseline) == ["UNKNOWN"], baseline
    for example in ("Growth", "Inputs"):
        report = analyze(example)
        assert "2*x <= y" in report and "3*x >= y" in report, report
        assert results(report) == ["PROVED"], report

    report = analyze("Count")
    assert "total == success + failed" in report and results(report) == ["PROVED"], report
    once = analyze("Refine", "--rounds", "1")
    assert "paths=4/4" in once and results(once) == ["UNKNOWN"], once
    report = analyze("Refine", "--rounds", "2")
    assert "round 2: paths=2/4" in report and "5*x == z" in report, report
    assert results(report) == ["PROVED"], report
    report = analyze("Negative")
    assert results(report) == ["PROVED", "UNKNOWN"], report

    report = analyze("Retries", "--rounds", "1")
    assert "retries <= 3" in report and results(report) == ["PROVED"], report
    report = analyze("Window")
    assert "sent >= ack" in report and "sent <= ack + 3" in report, report
    assert results(report) == ["PROVED"], report

    source = Path(work) / "Cases.java"
    source.write_text("""
class Cases {
    static native int read();
    static void sequential(int n) {
        int x = 0, y = 1;
        while (x < 10) { x++; y += 2; }
        assert x == 10;
        while (x < n) { x++; y += 2; }
        assert y == 2*x + 1;
    }
    static void branches(int n, boolean flag) {
        int x = 0, y = flag ? 0 : 1;
        while (x < n) {
            assert 2*x <= y && y <= 2*x + 1;
            x++;
            y += 2;
        }
        if (n <= 0) assert y == 0;
        else assert read() == read();
    }
    static void reset() {
        int x = 0, y = 0;
        while (read() != 0) {
            if (read() > 0) { x++; y++; }
            else { x = 0; y = 0; }
        }
        assert x == y;
    }
    static void badQueue() {
        int sent = 0, ack = 0;
        while (read() != 0) {
            if (read() > 0) sent++;
            else if (ack <= sent) ack++;
        }
        assert ack <= sent;
    }
    static void offsets() {
        int x = 0, y = 101;
        while (read() != 0) { x++; y += 2; }
        assert y == 2*x + 101;
    }
    static void endpoints(boolean flag) {
        int x = flag ? 0 : -5;
        while (read() != 0) {
            if (x > -32) x--;
        }
        assert x >= -32;
        assert x >= -31;
    }
    static void outside() {
        int x = 0;
        while (read() != 0) {
            if (x < 33) x++;
        }
        assert x <= 33;
    }
    static void nested(int n) {
        int x = 0, y = 0;
        while (x < n) { x++; while (y < x) y++; }
        assert x == y;
    }
}
""", encoding="utf-8")
    report = analyze(source, "--method", "sequential")
    assert report.count("Loop L") == 2 and results(report) == ["PROVED", "PROVED"], report
    report = analyze(source, "--method", "branches")
    assert results(report) == ["PROVED", "UNKNOWN", "UNKNOWN"], report
    assert "Nested loop" in analyze(source, "--method", "nested", success=False)
    fixed = analyze("Window", "--domain", "octagon")
    assert "sent >= ack" in fixed and "round 1" not in fixed, fixed
    assert results(fixed) == ["UNKNOWN"], fixed
    assert results(analyze("Window", "--domain", "interval")) == ["UNKNOWN"]
    assert results(analyze("Window", "--domain", "unit")) == ["PROVED"]
    for method in ("reset", "offsets"):
        report = analyze(source, "--method", method)
        assert results(report) == ["PROVED"], report
    report = analyze(source, "--method", "endpoints")
    assert "x >= -32" in report and results(report) == ["PROVED", "UNKNOWN"], report
    for method in ("badQueue", "outside"):
        report = analyze(source, "--method", method)
        assert results(report) == ["UNKNOWN"], report
    assert "fixed domains" in analyze("Count", "--domain", "interval", "--rounds", "2", success=False)
    print("Relational tests passed")
