"""End-to-end checks of the relational mode, including negative controls."""
import os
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
        report = analyze(example, "--domain", "synth")
        assert "2*x <= y" in report and "3*x >= y" in report, report
        assert results(report) == ["PROVED"], report

    report = analyze("Count", "--domain", "synth")
    assert "total == success + failed" in report and results(report) == ["PROVED"], report
    once = analyze("Refine", "--domain", "synth", "--rounds", "1")
    assert "paths=4/4" in once and results(once) == ["UNKNOWN"], once
    report = analyze("Refine", "--domain", "synth", "--rounds", "2")
    assert "round 2: paths=2/4" in report and "5*x == z" in report, report
    assert results(report) == ["PROVED"], report
    report = analyze("Negative")
    assert results(report) == ["PROVED", "UNKNOWN"], report

    report = analyze("Retries", "--domain", "synth", "--rounds", "1")
    assert "retries <= 3" in report and results(report) == ["PROVED"], report
    report = analyze("Window", "--domain", "synth")
    assert "sent >= ack" in report and "sent <= ack + 3" in report, report
    assert results(report) == ["PROVED"], report

    direct = analyze("Growth", "--domain", "assert")
    assert "(2 * x) <= y" in direct and "y <= (3 * x)" in direct, direct
    assert results(direct) == ["PROVED"] and "round 1" not in direct, direct
    fast = analyze("Growth")
    assert "exits=covered" in fast and "round 1" not in fast and results(fast) == ["PROVED"], fast
    assert results(analyze("Refine", "--domain", "assert")) == ["UNKNOWN"]
    guided = analyze("Refine")
    assert "exits=unresolved" in guided and "guard: inductive=" in guided, guided
    assert "round 1" not in guided and results(guided) == ["PROVED"], guided
    assert results(analyze("Refine", "--forget-guards")) == ["UNKNOWN"]
    for domain in ("assert", "synth", "guided"):
        report = analyze("BatchIndex", "--domain", domain)
        assert results(report) == (["PROVED"] if domain == "guided" else ["UNKNOWN"]), report
    # Speculative guard candidates must not replace the original witness.
    assert "retaining original goal" in report and report.count("helper:") >= 2, report
    assert "round 1" not in report, report
    assert results(analyze("BatchIndex", "--forget-guards")) == ["UNKNOWN"]

    report = analyze("ReplicaAudit")
    assert "primary == replica" in report and "savedPrimary == savedReplica" in report, report
    assert "dependencies: new=" in report and results(report) == ["PROVED", "PROVED"], report
    for domain in ("synth", "unit"):
        report = analyze("ReplicaAudit", "--domain", domain)
        assert "global enumeration skipped: 10" in report and results(report) == ["UNKNOWN", "UNKNOWN"], report
    assert results(analyze("ReplicaAudit", "--rounds", "0")) == ["UNKNOWN", "UNKNOWN"]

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
    static void exitOnly(int n) {
        if (n < 0) return;
        int x = 0;
        while (x < n) x++;
        assert x == n;
    }
    static void suffix() {
        int x = 0, y = 0;
        while (read() != 0) { x++; y += 8; }
        y += 7;
        assert y == 8*x + 7;
        assert read() == x;
    }
    static void zeroTrip() {
        int x = 0;
        while (read() != 0) x++;
        assert x > 0;
    }
    static void mutual() {
        int x = 0, y = 0;
        while (read() != 0) { int t = x; x = y; y = t - 1; }
        assert x >= 0 && y >= 0;
    }
    static void wideGuard() {
        int n=0, x=0, a=0, b=0, c=0, d=0, e=0, f=0, g=0;
        while (read() != 0) {
            n++; a++; b++; c++; d++; e++; f++; g++;
            if (a+b+c+d+e+f+g != 7*n) x=0;
            else x+=8;
        }
        assert x == 8*n;
    }
    static void wideRatio() {
        int n=0, bytes=0, x=0, a=0, b=0, c=0, d=0, e=0, f=0;
        while (read() != 0) {
            n++; bytes+=2; a++; b++; c++; d++; e++; f++;
            if (n>=4 && bytes<n+4 && a+b+c+d+e+f>=0) x=0;
            else x+=8;
        }
        assert x == 8*n;
    }
    static void badWide() {
        int n=0, x=0, a=0, b=0, c=0, d=0, e=0, f=0, g=0;
        while (read() != 0) {
            n++; a++; b++; c++; d++; e++; f++; g++;
            if (a+b+c+d+e+f+g <= 7*n) x=0;
            else x+=8;
        }
        assert x == 8*n;
    }
    static void bypass(boolean skip, int n) {
        int x = 7, i = 0;
        if (!skip) {
            while (i < 4) {
                int j = 3;
                while (j > 0) {
                    j--;
                    x = n % 10;
                }
                i++;
            }
        }
        assert skip || i == 4;
        assert i == 4;
        assert x == 7;
    }
    static void breaks(int n) {
        int i = 0;
        outer: while (i < n) {
            i++;
            int j = 0;
            while (j < 4) {
                j++;
                if (read() == 0) continue;
                if (read() == 1) break outer;
                assert j <= 4;
                assert j < 4;
            }
        }
        assert i >= 0;
        assert i > 0;
    }
    static void maxSwitch(int x) {
        switch (x) {
            case 2147483645:
            case 2147483646:
            case 2147483647:
                assert false;
                break;
            default:
                assert x != Integer.MAX_VALUE;
        }
    }
    static void switches(int n) {
        int x = 0;
        while (read() != 0) {
            switch (n) {
                case 1: x = 1; break;
                case 2: x = 2; break;
                case 3: x = 3; break;
                default: x = 4;
            }
        }
        assert x <= 4;
        assert x < 4;
    }
    static void caught(int n) {
        int x = 0;
        try {
            switch (n) {
                case -100: x = 1; break;
                case 200: x = 2; break;
                default: x = 3;
            }
            read();
        } catch (RuntimeException e) {
            x = 4;
        }
        assert x >= 1 && x <= 4;
        assert x != 4;
        assert x != 3;
    }
    static void dynamic(int n) {
        String label = "n=" + n;
        int x = 0;
        while (x < 5) x++;
        assert x == 5;
        assert label.length() > 0;
    }
    static void forget(int n) {
        int x = 0;
        while (read() != 0) x = n % 10;
        assert x == 0;
    }
    static void explosion() {
        int x = 0;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        if (read() != 0) x++;
        assert x >= 0 && x <= 11;
        assert x < 11;
    }
    static void irreducible(boolean direct) {
        int x = 6, y = 5;
        if (!direct) { x = 0; y = 0; }
        while (x < 4) { x++; y++; }
        assert y == x;
        assert x >= 4;
        if (direct) assert x == 4;
        else assert x == 6;
    }
    static void triple(int n) {
        int x = 0, y = 0, z = 0;
        while (x < n) {
            x++;
            while (y < x) {
                y++;
                while (z < y) z++;
            }
        }
        assert x == z;
    }
    static void offsetNested(int n) {
        int x = 0, y = 73;
        while (x < n) {
            x++;
            while (y < x + 73) y++;
        }
        assert x + 73 == y;
    }
    static void cappedNested(int n) {
        int x = 0, y = 0;
        while (x < n) {
            x++;
            y++;
            while (read() != 0) {
                if (y - x < 5) y++;
            }
        }
        assert y - x <= 5;
        assert y - x < 5;
    }
    static void overshoot(int n) {
        int x = 0, y = 0;
        while (x < n) { x++; while (y < x) y += 2; }
        assert x == y;
    }
}
""", encoding="utf-8")
    report = analyze(source, "--method", "sequential")
    assert report.count("Loop L") == 2 and results(report) == ["PROVED", "PROVED"], report
    report = analyze(source, "--method", "branches")
    assert results(report) == ["PROVED", "UNKNOWN", "UNKNOWN"], report
    report = analyze("Nested")
    assert "cutpoint bounds" in report and "assert: inductive=" in report, report
    assert results(report) == ["PROVED", "PROVED", "PROVED", "UNKNOWN"], report
    for domain in ("guided", "assert", "synth", "unit", "octagon", "interval"):
        report = analyze("NestedSync", "--domain", domain)
        assert "interval fallback" not in report and "cutpoint bounds" in report, report
        if domain == "interval":
            assert results(report) == ["UNKNOWN"] and "template round" not in report, report
        else:
            assert results(report) == ["PROVED"], report
            assert "in [0, 0]" in report and "in [0, 1]" in report, report
    assert results(analyze("NestedSync", "--rounds", "0")) == ["UNKNOWN"]
    report = analyze(source, "--method", "offsetNested", "--domain", "unit")
    assert "in [-73, -73]" in report and "in [-73, -72]" in report, report
    assert results(report) == ["PROVED"], report
    report = analyze(source, "--method", "cappedNested", "--domain", "unit")
    assert results(report) == ["PROVED", "UNKNOWN"], report
    assert results(analyze("NestedRefine", "--rounds", "1")) == ["UNKNOWN"]
    report = analyze("NestedRefine", "--rounds", "2")
    assert "template round 2" in report and results(report) == ["PROVED"], report
    report = analyze(source, "--method", "triple")
    assert report.count("template intervals:") >= 3 and results(report) == ["PROVED"], report
    for method, reason, expected in (
        ("overshoot", "template round", ["UNKNOWN"]),
        ("bypass", "interval fallback: Unsupported IR", ["PROVED", "UNKNOWN", "UNKNOWN"]),
        ("breaks", "template round", ["PROVED", "UNKNOWN", "PROVED", "UNKNOWN"]),
        ("maxSwitch", "Entry:", ["UNKNOWN", "PROVED"]),
        ("switches", "Loop L", ["PROVED", "UNKNOWN"]),
        ("caught", "exception handlers", ["PROVED", "UNKNOWN", "UNKNOWN"]),
        ("dynamic", "whole method", ["PROVED", "UNKNOWN"]),
        ("forget", "interval fallback: Unsupported IR", ["UNKNOWN"]),
        ("explosion", "path limit", ["PROVED", "UNKNOWN"]),
    ):
        report = analyze(source, "--method", method)
        assert reason in report and results(report) == expected, report
    # Create a genuine two-entry SCC by changing one branch in Tai-e IR.
    build = ROOT / "Tai-e/build"
    jar, = build.glob("tai-e-all-*.jar")
    classes = Path(work) / "classes"
    subprocess.run(["javac", "-g", "-d", classes, source], cwd=work, check=True)
    subprocess.run(["javac", "-proc:none", "-cp", jar, "-d", work, ROOT / "tests/Irreducible.java"],
                   cwd=work, check=True)
    run = subprocess.run(["java", f"-Djava.library.path={build / 'smt-native'}",
                          "-cp", os.pathsep.join([str(jar), work]), "pku.relational.Irreducible", classes],
                         cwd=work, text=True, capture_output=True)
    assert run.returncode == 0, (run.stdout, run.stderr)
    assert "entries=2" in run.stdout and "in [-1, -1]" in run.stdout, run.stdout
    assert results(run.stdout) == ["PROVED", "PROVED", "UNKNOWN", "UNKNOWN"], run.stdout

    fixed = analyze("Window", "--domain", "octagon")
    assert "sent >= ack" in fixed and "round 1" not in fixed, fixed
    assert results(fixed) == ["UNKNOWN"], fixed
    assert results(analyze("Window", "--domain", "interval")) == ["UNKNOWN"]
    assert results(analyze("Window", "--domain", "unit")) == ["PROVED"]
    for method in ("reset", "offsets"):
        report = analyze(source, "--method", method)
        assert results(report) == ["PROVED"], report
    report = analyze(source, "--method", "endpoints", "--domain", "synth")
    assert "x >= -32" in report and results(report) == ["PROVED", "UNKNOWN"], report
    assert results(analyze(source, "--method", "outside", "--domain", "synth")) == ["UNKNOWN"]
    assert results(analyze(source, "--method", "outside", "--domain", "assert")) == ["PROVED"]
    report = analyze(source, "--method", "exitOnly", "--domain", "assert")
    assert "inductive=[x <= n]" in report and results(report) == ["PROVED"], report
    report = analyze(source, "--method", "suffix", "--domain", "assert")
    assert results(report) == ["PROVED", "UNKNOWN"], report
    for method in ("badQueue", "zeroTrip", "mutual"):
        report = analyze(source, "--method", method)
        assert results(report) == ["UNKNOWN"], report
    report = analyze(source, "--method", "wideGuard")
    assert "guard: inductive=" in report and results(report) == ["PROVED"], report
    report = analyze(source, "--method", "wideRatio")
    assert "local: visits=" in report and results(report) == ["PROVED"], report
    report = analyze(source, "--method", "badWide")
    assert "global enumeration skipped: 9" in report and results(report) == ["UNKNOWN"], report
    assert "fixed domains" in analyze("Count", "--domain", "interval", "--rounds", "2", success=False)
    print("Relational tests passed")
