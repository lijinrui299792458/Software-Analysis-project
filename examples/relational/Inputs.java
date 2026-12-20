package relational;

import static benchmark.internal.Benchmark.assume;

public class Inputs {
    static native int read();

    public static void Inputs() {
        int x = 0, y = 0;
        while (read() != 0) {
            int a = read(), b = read();
            assume(a >= 0 && a <= b && b <= 2 * a);
            x += a;
            y += a + b;
        }
        assert 2 * x <= y && y <= 3 * x;
    }
}
