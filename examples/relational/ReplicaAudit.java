package relational;

public class ReplicaAudit {
    static native boolean more();

    public static void ReplicaAudit() {
        int batches = 0, indexBytes = 0;
        int primary = 0, replica = 0;
        int savedPrimary = 0, savedReplica = 0;
        int records = 0, payload = 0, headers = 0, wire = 0;
        while (more()) {
            // Compare the previous snapshots before publishing new ones.
            batches++;
            if (savedPrimary != savedReplica) indexBytes = 0;
            else indexBytes += 8;
            savedPrimary = primary;
            savedReplica = replica;
            int count = more() ? 2 : 3;
            primary += count;
            replica += count;
            records += count;
            payload += 4 * count;
            headers += 2;
            wire += 4 * count + 2;
        }
        assert indexBytes == 8 * batches;
        assert wire == payload + headers && payload == 4 * records;
    }
}
