// Ends with an uncaught exception. A static list remains reachable during reporting;
// a local list dies when allocation unwinds. Arguments 0 and 1 select these cases.
public class FullTrace {
    static final class Node { Node next; long value; }
    static Node kept;

    static void fill(boolean isStatic) {
        Node head = null;
        while (true) {
            Node n = new Node();
            n.next = head;
            head = n;
            if (isStatic) {
                kept = n;
            }
        }
    }

    static void deep(int depth, boolean isStatic) {
        if (depth == 0) {
            fill(isStatic);
        }
        deep(depth - 1, isStatic);
    }

    public static void main(String[] args) {
        deep(20, args[0].equals("0"));
    }
}
