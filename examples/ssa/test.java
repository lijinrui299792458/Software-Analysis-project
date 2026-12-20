public class test {
    static class Box {
        int f;
    }

    public static void main(String[] args) {
        Box b = new Box();
        int x;
        if (args.length > 0) {
            b.f = 1;
            x = 1;
        } else {
            b.f = 2;
            x = 2;
        }
        int y = x + b.f;
    }
}
