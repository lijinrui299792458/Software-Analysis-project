package relational;

public class NestedSync {
    public static void NestedSync(int n) {
        int x = 0, y = 0;
        while (x < n) {
            x++;
            while (y < x) y++;
        }
        assert x == y;
    }
}
