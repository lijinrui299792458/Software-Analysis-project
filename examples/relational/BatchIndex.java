package relational;

public class BatchIndex {
    static native boolean more();

    public static void BatchIndex() {
        int records = 0, bytes = 0, indexBytes = 0;
        while (more()) {
            records++;
            bytes += more() ? 2 : 3;
            // Reset the index on a short batch. Each index entry costs 8 bytes.
            if (records >= 4 && bytes < records + 4) indexBytes = 0;
            else indexBytes += 8;
        }
        assert indexBytes == 8 * records;
    }
}
