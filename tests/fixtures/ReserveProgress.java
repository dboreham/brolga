public class ReserveProgress {
    static class Node { Node next; long a, b, c, d; }
    static Node head;
    static long serial;
    static int caught;

    // Unwind every filler local before collecting and formatting the result.
    static boolean run() {
        while (caught < 64) {
            try {
                while (true) {
                    Node node = new Node();
                    node.next = head;
                    node.a = ++serial;
                    node.b = serial * 3;
                    node.c = serial ^ 0x5a5a;
                    node.d = serial >>> 7;
                    head = node;
                }
            } catch (OutOfMemoryError error) {
                caught++;
            }
        }
        long sum = 0;
        for (Node node = head; node != null; node = node.next) {
            sum += node.a + node.b + node.c + node.d;
        }
        head = null;
        return sum != 0;
    }

    public static void main(String[] args) {
        boolean nonzero = run();
        System.gc();
        System.out.println(caught + " " + nonzero);
    }
}
