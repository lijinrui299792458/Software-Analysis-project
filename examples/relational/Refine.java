package relational;

public class Refine {
    static native boolean coin();

    public static void Refine(int n) {
        int x = 0, y = 0, z = 0;
        while (x < n) {
            x++;
            if (coin()) y += 2;
            else y += 3;

            if (y < x) z = 0;
            else z += 5;
        }
        assert z == 5 * x;
    }
}
