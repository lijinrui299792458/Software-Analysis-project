package relational;

public class Negative {
    static native boolean coin();

    public static void Negative(int n) {
        int x = 0, y = 0;
        while (x < n) {
            x++;
            if (coin()) y += 2;
            else y += 4;
        }
        // The second assertion fails for n = 1 if the increment is 4.
        assert 2 * x <= y && y <= 4 * x;
        assert y <= 3 * x;
    }
}
