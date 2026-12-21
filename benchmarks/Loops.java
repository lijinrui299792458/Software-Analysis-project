import static benchmark.internal.Benchmark.assume;

/**
 * One independent assertion per method. All loops can exit and every assertion
 * has a reachable site. Each call to more() or read() is an independent input.
 * Method prefixes give the workload family (bad = deliberately invalid).
 */
public class Loops {
    static native boolean more();
    static native int read();

    // Basic bounds: guards, saturation, reset, and two successive loops.
    static void boundsFill() {
        int used = 0;
        while (used < 64) used++;
        assert used == 64;
    }

    static void boundsDrain(int remaining) {
        assume(remaining >= 0);
        while (remaining > 0) remaining--;
        assert remaining == 0;
    }

    static void boundsRetry() {
        int retries = 0;
        while (more()) {
            if (more()) retries = 0;
            else if (retries < 3) retries++;
        }
        assert 0 <= retries && retries <= 3;
    }

    static void boundsPhases() {
        int level = 0;
        while (level < 12) level += 3;
        while (level > 0) level--;
        assert level == 0;
    }

    // Sum/difference templates, including two non-monotone updates.
    static void pairTransfer() {
        int free = 32, busy = 0;
        while (more()) {
            if (more() && free > 0) { free--; busy++; }
            else if (busy > 0) { busy--; free++; }
        }
        assert free + busy == 32;
    }

    static void pairOffset() {
        int head = 10, tail = 17;
        while (more()) {
            int jump = read();
            head += jump;
            tail += jump;
        }
        assert tail - head == 7;
    }

    static void pairFilter() {
        int scanned = 0, matched = 0;
        while (more()) {
            scanned++;
            if (more()) matched++;
        }
        assert matched <= scanned;
    }

    static void pairQueue() {
        int sent = 0, ack = 0;
        while (more()) {
            if (more()) sent++;
            else if (ack < sent) ack++;
        }
        assert ack <= sent;
    }

    static void pairReset() {
        int produced = 0, saved = 0;
        while (more()) {
            if (more()) { produced = 0; saved = 0; }
            else { produced++; saved++; }
        }
        assert saved == produced;
    }

    // Non-unit slopes, nonzero offsets, and constrained symbolic inputs.
    static void rateFrames() {
        int frames = 0, bytes = 8;
        while (more()) { frames++; bytes += 4; }
        assert bytes == 4 * frames + 8;
    }

    static void rateResample() {
        int input = 0, output = 0;
        while (more()) { input += 3; output += 2; }
        assert 3 * output == 2 * input;
    }

    static void ratePackets() {
        int packets = 0, bytes = 0;
        while (more()) {
            packets++;
            if (more()) bytes += 2;
            else bytes += 5;
        }
        assert 2 * packets <= bytes && bytes <= 5 * packets;
    }

    static void rateBatches() {
        int items = 0, cost = 0;
        while (more()) {
            int n = read(), price = read();
            assume(n > 0 && 3 * n <= price && price <= 4 * n);
            items += n;
            cost += price;
        }
        assert 3 * items <= cost && cost <= 4 * items;
    }

    static void rateTwoPass() {
        int items = 0, bytes = 4;
        while (items < 8) { items++; bytes += 3; }
        while (more()) { items += 2; bytes += 6; }
        assert bytes == 3 * items + 4;
    }

    // Relations that require three variables.
    static void ledgerPartition() {
        int seen = 0, kept = 0, lost = 0;
        while (more()) {
            seen++;
            if (more()) kept++;
            else lost++;
        }
        assert seen == kept + lost;
    }

    static void ledgerWeights() {
        int small = 0, large = 0, bytes = 7;
        while (more()) {
            if (more()) { small++; bytes += 2; }
            else { large++; bytes += 3; }
        }
        assert bytes == 7 + 2 * small + 3 * large;
    }

    static void ledgerInventory() {
        int stock = 10, received = 0, shipped = 0;
        while (more()) {
            int qty = read();
            assume(qty > 0);
            if (more()) { received += qty; stock += qty; }
            else if (qty <= stock) { shipped += qty; stock -= qty; }
        }
        assert stock == 10 + received - shipped;
    }

    static void ledgerOverhead() {
        int blocks = 0, payload = 0, wire = 0;
        while (more()) {
            int size = read();
            assume(size >= 0);
            blocks++;
            payload += size;
            wire += size + (more() ? 1 : 2);
        }
        assert payload + blocks <= wire && wire <= payload + 2 * blocks;
    }

    // A guard depends on another relation. Some need several rounds.
    static void refineAudit() {
        int count = 0, bytes = 0, ticks = 0;
        while (more()) {
            count++;
            if (more()) bytes += 2;
            else bytes += 3;
            if (bytes < count) ticks = 0;
            else ticks += 5;
        }
        assert ticks == 5 * count;
    }

    static void refineMirror() {
        int written = 0, replica = 0, flushed = 0;
        while (more()) {
            written++;
            replica++;
            if (replica != written) flushed = 0;
            else flushed++;
        }
        assert flushed == written;
    }

    static void refineBudget() {
        int jobs = 0, cost = 0, tokens = 0;
        while (more()) {
            jobs++;
            cost += more() ? 3 : 4;
            if (cost > 4 * jobs) tokens += 7;
            else tokens += 2;
        }
        assert tokens == 2 * jobs;
    }

    static void refineChain() {
        int n = 0, bytes = 0, ticks = 0, copies = 0;
        while (more()) {
            n++;
            if (more()) bytes += 2;
            else bytes += 3;
            if (bytes < n) ticks = 0;
            else ticks += 5;
            if (ticks < 5 * n) copies = 0;
            else copies += 3;
        }
        assert copies == 3 * n;
    }

    // True but outside the bounded grammar or requiring a disjunction.
    static void limitWide() {
        int words = 0, bits = 0;
        while (more()) { words++; bits += 8; }
        assert bits == 8 * words;
    }

    static void limitParity() {
        int value = 0;
        while (more()) value += 2;
        assert value != 3;
    }

    static void limitChoice(boolean fast) {
        int n = 0, cycles = 0;
        while (more()) {
            n++;
            if (fast) cycles += 2;
            else cycles += 3;
        }
        assert cycles == 2 * n || cycles == 3 * n;
    }

    // Each negative control includes a concrete failing execution.
    static void badZeroTrip() {
        int n = 0;
        while (more()) n++;
        assert n > 0; // Exit immediately.
    }

    static void badQueue() {
        int sent = 0, ack = 0;
        while (more()) {
            if (more()) sent++;
            else if (ack <= sent) ack++;
        }
        assert ack <= sent; // Acknowledge before sending.
    }

    static void badRate() {
        int n = 0, bytes = 0;
        while (more()) {
            n++;
            if (more()) bytes += 2;
            else bytes += 4;
        }
        assert bytes <= 3 * n; // One 4-byte packet.
    }

    static void badLedger() {
        int total = 0, ok = 0, failed = 0;
        while (more()) {
            total++;
            if (more()) ok++;
            else failed += 2;
        }
        assert total == ok + failed; // One failure.
    }

    static void badGuard() {
        int n = 0, bytes = 0, ticks = 0;
        while (more()) {
            n++;
            bytes += more() ? 2 : 3;
            if (bytes <= 2 * n) ticks = 0;
            else ticks += 5;
        }
        assert ticks == 5 * n; // The first packet has size 2.
    }
}
