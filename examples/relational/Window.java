package relational;

public class Window {
    static native boolean more();

    public static void Window() {
        int sent = 0, ack = 0;
        while (more()) {
            if (more()) {
                if (sent - ack < 3) sent++;
            } else if (ack < sent) {
                ack++;
            }
        }
        assert ack <= sent && sent <= ack + 3;
    }
}
