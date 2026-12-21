// Mathematical integers. Each method has exactly one reachable assertion.
// Each invocation of more() or read() makes a fresh independent choice.
public class Control {
    static native boolean more();
    static native int read();

    // Hold both the payload and the postcondition fixed, vary the nesting.
    static void depth1() {
        int items = 0, bytes = 0;
        while (more()) {
            items++;
            bytes += 3;
        }
        assert bytes == 3 * items;
    }

    static void depth2() {
        int items = 0, bytes = 0;
        while (more()) {
            while (more()) {
                items++;
                bytes += 3;
            }
        }
        assert bytes == 3 * items;
    }

    static void depth3() {
        int items = 0, bytes = 0;
        while (more()) {
            while (more()) {
                while (more()) {
                    items++;
                    bytes += 3;
                }
            }
        }
        assert bytes == 3 * items;
    }

    static void depth4() {
        int items = 0, bytes = 0;
        while (more()) {
            while (more()) {
                while (more()) {
                    while (more()) {
                        items++;
                        bytes += 3;
                    }
                }
            }
        }
        assert bytes == 3 * items;
    }

    // Nested loops with exits, skipped work, and non-monotone state.
    static void boundedQueue() {
        int used = 0;
        while (more()) {
            while (used < 16 && more()) used++;
            if (more()) continue;
            while (used > 0 && more()) used--;
        }
        assert 0 <= used && used <= 16;
    }

    static void routePackets() {
        int sent = 0, local = 0, remote = 0;
        batches: while (more()) {
            while (more()) {
                switch (read()) {
                    case 0: continue;
                    case 1: break batches;
                    case 2: local++; break;
                    default: remote++;
                }
                sent++;
            }
        }
        assert sent == local + remote;
    }

    static void window() {
        int sent = 0, ack = 0;
        while (more()) {
            while (sent - ack < 5 && more()) sent++;
            while (ack < sent) {
                if (more()) break;
                ack++;
            }
        }
        assert ack <= sent && sent <= ack + 5;
    }

    static void stride(boolean wide) {
        int rows = 0, bytes = 0;
        while (more()) {
            while (more()) {
                rows++;
                if (wide) bytes += 3;
                else bytes += 2;
            }
        }
        assert bytes == 2 * rows || bytes == 3 * rows;
    }

    // Dependencies across loop heads and sequential regions.
    static void flushAudit(int n) {
        int batches = 0, flushed = 0, audit = 0;
        while (batches < n) {
            batches++;
            while (flushed < batches) flushed++;
            if (flushed > batches) audit = 0;
            else audit += 7;
        }
        assert audit == 7 * batches;
    }

    static void twoGates(int n) {
        int batches = 0, flushed = 0, bytes = 0, audit = 0;
        while (batches < n) {
            batches++;
            while (flushed < batches) flushed++;
            if (flushed > batches) bytes = 0;
            else bytes += 2;
            if (bytes < 2 * batches) audit = 0;
            else audit += 7;
        }
        assert audit == 7 * batches;
    }

    static void pipeline(int n) {
        int submitted = 0, encoded = 0, copied = 0;
        while (submitted < n) {
            submitted++;
            while (encoded < submitted) {
                encoded++;
                while (copied < encoded) copied++;
            }
        }
        assert submitted == copied;
    }

    static void twoPhases() {
        int jobs = 0, bytes = 0;
        while (more()) {
            while (more()) {
                jobs++;
                bytes += 2;
            }
        }
        while (jobs > 0) {
            jobs--;
            bytes -= 2;
        }
        assert bytes == 0;
    }

    // ControlRunner rewires the direct branch to the second update of
    // the loop. The direct path starts after the first update, before
    // the second. The normal path still starts at the loop test.
    static void entryPair(boolean direct) {
        int x = 6, y = 5;
        if (!direct) { x = 0; y = 0; }
        while (x < 4) { x++; y++; }
        assert x == y;
    }

    static void entryScale(boolean direct, int n) {
        int rows = 4, bytes = 9;
        if (!direct) { rows = 0; bytes = 0; }
        while (rows < n) { rows++; bytes += 3; }
        assert bytes == 3 * rows;
    }

    static void entryAudit(boolean direct, int n) {
        int x = 4, y = 3, audit = 21;
        if (!direct) { x = 0; y = 0; audit = 0; }
        while (x < n) {
            x++;
            y++;
            if (y != x) audit = 0;
            else audit += 7;
        }
        assert audit == 7 * x;
    }

    static void evenPackets() {
        int bytes = 0;
        while (more()) {
            while (more()) bytes += 2;
            if (more()) bytes = 0;
        }
        assert bytes != 3;
    }

    // Fallback pair: same exception edges, different observations.
    static void catchBound() {
        int started = 0, done = 0;
        try {
            while (more()) {
                while (more()) {
                    started++;
                    done++;
                }
            }
        } catch (RuntimeException e) {
            started = done = 0;
        }
        assert done >= 0;
    }

    static void catchPair() {
        int started = 0, done = 0;
        try {
            while (more()) {
                while (more()) {
                    started++;
                    done++;
                }
            }
        } catch (RuntimeException e) {
            started = done = 0;
        }
        assert started == done;
    }

    // Negative controls, each with a concrete failing execution.
    static void badSkip() {
        int sent = 0, logged = 0;
        while (more()) {
            while (more()) {
                sent++;
                if (more()) continue; // Skip logging once, then exit both loops.
                logged++;
            }
        }
        assert sent == logged;
    }

    static void badGate(int n) {
        int batches = 0, flushed = 0, audit = 0;
        while (batches < n) {
            batches++;
            while (flushed < batches) flushed++;
            if (flushed >= batches) audit = 0; // n=1 clears the audit.
            else audit += 7;
        }
        assert audit == 7 * batches;
    }

    static void badEntry(boolean direct, int n) {
        int rows = 4, bytes = 8; // Direct, n=4: 8+3 != 12.
        if (!direct) { rows = 0; bytes = 0; }
        while (rows < n) { rows++; bytes += 3; }
        assert bytes == 3 * rows;
    }

    static void badBound() {
        int used = 0;
        while (more()) {
            while (used <= 16 && more()) used++; // Fill 17 times and exit.
            if (more()) continue;
            while (used > 0 && more()) used--;
        }
        assert 0 <= used && used <= 16;
    }
}
