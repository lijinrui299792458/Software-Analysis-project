package relational;

public class Retries {
    static native boolean more();

    public static void Retries() {
        int retries = 0;
        while (more()) {
            if (more()) retries = 0;
            else if (retries < 3) retries++;
        }
        assert 0 <= retries && retries <= 3;
    }
}
