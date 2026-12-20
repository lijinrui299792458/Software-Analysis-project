public class test {
    static class Linked{
        Integer v;
        Linked next;
    }
    public static void main(String[] args) {
        Linked head = new Linked();
        head.v = 0;
        Linked p1 = new Linked();
        head.next = p1;
        p1.v = 1;
        p1.next = head;
        head.v = head.v + 1;
        p1.v = p1.next.v;
        Linked p2 = new Linked();
        p2.v = 0;
        p2.next = head;
        p1.next = p2;
    }
}
