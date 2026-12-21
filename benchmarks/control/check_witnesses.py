"""Replay one concrete counterexample for each negative control with java -ea."""
import re
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

source = Path(__file__).with_name("Control.java").read_text()
cases = {
    "badSkip": ("badSkip()", "11100"),
    "badGate": ("badGate(1)", ""),
    "badEntry": ("badEntry(true, 4)", ""),
    "badBound": ("badBound()", "1" * 19 + "0"),
}
# One initial jump into the second update has the same effect as
# completing that update once before entering the normal loop.
before = "if (!direct) { rows = 0; bytes = 0; }"
offset = source.index(before, source.index("static void badEntry("))
source = source[:offset] + source[offset:].replace(before, before + " else { bytes += 3; }", 1)
source = source.replace("static native boolean more();", """
    static String trace;
    static boolean more() {
        if (trace.isEmpty()) throw new IllegalStateException("trace exhausted");
        boolean choice = trace.startsWith("1");
        trace = trace.substring(1);
        return choice;
    }
""")
if set(re.findall(r"static void (bad\w+)\(", source)) != set(cases):
    raise ValueError("Missing negative control")
main = ["public static void main(String[] args) {"]
for name, (call, choices) in cases.items():
    main.append(f"""
        trace = "{choices}";
        try {{
            {call};
            throw new IllegalStateException("{name} unexpectedly passed");
        }} catch (AssertionError expected) {{
            if (!trace.isEmpty()) throw new IllegalStateException("unused choices");
            System.out.println("{name} failed as expected");
        }}
    """)
source = source.rstrip()[:-1] + "\n".join(main) + "\n}}\n"
with TemporaryDirectory() as folder:
    path = Path(folder) / "Control.java"
    path.write_text(source)
    subprocess.run(["javac", "--release", "17", "-proc:none", str(path)], check=True)
    subprocess.run(["java", "-ea", "-cp", folder, "Control"], check=True, timeout=10)
