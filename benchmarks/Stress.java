/**
 * Extra inputs for the local-search comparison. Keep counters as separate
 * scalars so the analyzer can see each one. Suffixes count loop variables.
 */
public class Stress {
    static native boolean more();

    static void batch8() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0;
        int bytes = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++;
            n++;
            bytes += more() ? 2 : 3;
            if (n >= 4 && bytes < n + 4) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void ledger8() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0;
        int a = 0, b = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++;
            n++;
            if (more()) a++;
            else b++;
            if (a + b != n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void linked8() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++;
            n++;
            if (d0 + d1 + d2 + d3 + d4 + d5 != 6 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void batch12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0;
        int bytes = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++;
            n++;
            bytes += more() ? 2 : 3;
            if (n >= 4 && bytes < n + 4) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void ledger12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int a = 0, b = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            n++;
            if (more()) a++;
            else b++;
            if (a + b != n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void chain12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int bytes = 0, ticks = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            n++;
            bytes += more() ? 2 : 3;
            if (bytes < n) ticks = 0;
            else ticks += 5;
            if (ticks < 5 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void linked12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0, d9 = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++; d9++;
            n++;
            if (d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7 + d8 + d9 != 10 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void dense12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0, d9 = 0;
        int n = 0, index = 0;
        while (more()) {
            d0 += 2; d1 += 2; d2 += 2; d3 += 2; d4 += 2; d5 += 2; d6 += 2; d7 += 2;
            d8 += 2; d9 += 2;
            n++;
            if (d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7 + d8 + d9 != 20 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void hidden12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0;
        int a = 0, b = 0, c = 0, d = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++;
            n++;
            if (a != b) index = 0;
            else index += 8;
            a = c; b = d; c++; d++;
        }
        assert index == 8 * n;
    }

    static void denseLedger12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int a = 0, b = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            n++;
            if (more()) a++;
            else b++;
            if (a + b + d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7 != 9 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void batch32() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0, d9 = 0, d10 = 0, d11 = 0, d12 = 0, d13 = 0, d14 = 0, d15 = 0;
        int d16 = 0, d17 = 0, d18 = 0, d19 = 0, d20 = 0, d21 = 0, d22 = 0, d23 = 0;
        int d24 = 0, d25 = 0, d26 = 0, d27 = 0, d28 = 0;
        int bytes = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++; d9++; d10++; d11++; d12++; d13++; d14++; d15++;
            d16++; d17++; d18++; d19++; d20++; d21++; d22++; d23++;
            d24++; d25++; d26++; d27++; d28++;
            n++;
            bytes += more() ? 2 : 3;
            if (n >= 4 && bytes < n + 4) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void linked32() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0, d9 = 0, d10 = 0, d11 = 0, d12 = 0, d13 = 0, d14 = 0, d15 = 0;
        int d16 = 0, d17 = 0, d18 = 0, d19 = 0, d20 = 0, d21 = 0, d22 = 0, d23 = 0;
        int d24 = 0, d25 = 0, d26 = 0, d27 = 0, d28 = 0, d29 = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++; d9++; d10++; d11++; d12++; d13++; d14++; d15++;
            d16++; d17++; d18++; d19++; d20++; d21++; d22++; d23++;
            d24++; d25++; d26++; d27++; d28++; d29++;
            n++;
            if (d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7 + d8 + d9
                    + d10 + d11 + d12 + d13 + d14 + d15 + d16 + d17 + d18 + d19
                    + d20 + d21 + d22 + d23 + d24 + d25 + d26 + d27
                    + d28 + d29 != 30 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void denseLedger32() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0, d9 = 0, d10 = 0, d11 = 0, d12 = 0, d13 = 0, d14 = 0, d15 = 0;
        int d16 = 0, d17 = 0, d18 = 0, d19 = 0, d20 = 0, d21 = 0, d22 = 0, d23 = 0;
        int d24 = 0, d25 = 0, d26 = 0, d27 = 0;
        int a = 0, b = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++; d9++; d10++; d11++; d12++; d13++; d14++; d15++;
            d16++; d17++; d18++; d19++; d20++; d21++; d22++; d23++;
            d24++; d25++; d26++; d27++;
            n++;
            if (more()) a++;
            else b++;
            if (a + b + d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7 + d8 + d9
                    + d10 + d11 + d12 + d13 + d14 + d15 + d16 + d17 + d18 + d19
                    + d20 + d21 + d22 + d23 + d24 + d25 + d26 + d27 != 29 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }

    static void badFirst12() {
        int d0 = 0, d1 = 0, d2 = 0, d3 = 0, d4 = 0, d5 = 0, d6 = 0, d7 = 0;
        int d8 = 0;
        int bytes = 0;
        int n = 0, index = 0;
        while (more()) {
            d0++; d1++; d2++; d3++; d4++; d5++; d6++; d7++;
            d8++;
            n++;
            bytes += more() ? 2 : 3;
            if (bytes <= 2 * n) index = 0;
            else index += 8;
        }
        assert index == 8 * n;
    }
}
