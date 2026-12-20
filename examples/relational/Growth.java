package relational;

public class Growth {
    static native boolean coin();

    public static void Growth(int n) {
        int x = 0, y = 0;
        while (x < n) {
            x++;
            if (coin()) y += 2;
            else y += 3;
        }
        assert 2 * x <= y && y <= 3 * x;
    }
}
