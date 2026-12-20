public class SsaDemo {

    static class Node {
        int v;
        Node next;
    }

    // 局部变量在分支汇合处需要 phi；循环回边也需要 phi
    static int pick(int x, boolean c) {
        int y;
        if (c) {
            y = x + 1;
        } else {
            y = x - 1;
        }
        int i = 0;
        int s = 0;
        while (i < y) {
            s = s + i;
            i = i + 1;
        }
        return s + y;
    }

    public static void main(String[] args) {
        Node a = new Node();
        Node b = new Node();

        // 同一个堆位置 a.v 被写入两次
        a.v = 1;
        a.next = b;
        b.next = a;

        Node p = a;
        Node q = b;
        q.v = 2;        // 通过别名 q 写 b.v
        p.v = 3;        // 再次写 a.v，字段没有被重命名为 a.v#1/a.v#2
        p.next.v = 4;   // 通过 p.next 间接写 b.v

        // p 在汇合点需要 phi：可能指向 a 或 b
        if (args.length > 0) {
            p = b;
        } else {
            p = a;
        }
        p.v = 5;        // 堆上目标取决于 phi，SSA 局部变量无法决定

        int r = pick(args.length, args.length > 2);
    }
}
