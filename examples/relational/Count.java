package relational;

public class Count {
    static native boolean coin();

    public static void Count() {
        int total = 0, success = 0, failed = 0;
        while (coin()) {
            total++;
            if (coin()) success++;
            else failed++;
        }
        assert total == success + failed;
    }
}
