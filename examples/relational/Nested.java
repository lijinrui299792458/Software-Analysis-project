package relational;

public class Nested {
    static native boolean coin();

    public static void Nested() {
        int i = 0;
        while (i < 4) {
            int j = 0;
            while (j < 3) j++;
            assert j == 3;
            i++;
        }
        assert i == 4;

        int x = 0, y = 0;
        while (coin()) {
            x++;
            y += 2;
        }
        assert y == 2 * x;
        assert x > 0;
    }
}
