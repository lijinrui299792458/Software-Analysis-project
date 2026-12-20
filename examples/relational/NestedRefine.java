package relational;

public class NestedRefine {
    public static void NestedRefine(int n) {
        int x = 0, y = 0, z = 0;
        while (x < n) {
            x++;
            while (y < x) y++;
            if (y > x) z = 0;
            else z += 7;
        }
        assert z == 7 * x;
    }
}
