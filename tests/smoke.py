"""Check the relational CLI, Java compilation and Z3 from outside the project."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def analyze(*args, success=True):
    run = subprocess.run([ROOT / "analyze", "relational", *args], cwd=work,
                         capture_output=True, text=True)
    assert (run.returncode == 0) == success, (run.stdout, run.stderr)
    return run.stdout if success else run.stderr


with tempfile.TemporaryDirectory(prefix="analysis test ") as work:
    sources = Path(work) / "demo project"
    sources.mkdir()
    entry = sources / "Counter.java"
    entry.write_text("""
package demo;
import static benchmark.internal.Benchmark.assume;

class Counter {
    static void count() {
        int n = Input.read();
        assume(n >= 0);
        int x = 0;
        while (x < n) x++;
        assert x == n;
        assert x > 0;
    }
}
""", encoding="utf-8")
    (sources / "Input.java").write_text("package demo; class Input { static native int read(); }")
    result = Path(work) / "out" / "report.txt"
    assert not analyze(sources, "--entry", "demo.Counter", "--method", "count", "-o", result)
    report = result.read_text(encoding="utf-8")
    assert "demo.Counter" in report, report
    assert [line.split()[-1] for line in report.splitlines()
            if line.startswith("Assert ")] == ["PROVED", "UNKNOWN"], report
    assert "overwrite" in analyze(entry, "-o", entry, success=False)
    assert "--entry" in analyze(sources, success=False)
    print("Relational CLI and Z3 smoke tests passed")
