package demo;

public class Branches {
    static class Box {
        int value;
    }

    public static void main(String[] args) {
        Box box = new Box();
        box.value = -1;
        Box alias = box;
        int value = alias.value;
        if (args.length > 0) {
            value = 3;
        }
        System.out.println("value=" + value);
    }

    public static int choose(int x) {
        if (x == 42) {
            return 1;
        }
        return -1;
    }
}
