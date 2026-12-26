import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** Weak references to one object, and to what only it reaches, are cleared together. */
public class ReferenceAtomicity {
    static final class Node {
        final Node next;

        Node(Node next) {
            this.next = next;
        }
    }

    static List<WeakReference<Node>> chain(int length) {
        List<WeakReference<Node>> references = new ArrayList<>();
        Node head = null;
        for (int i = 0; i < length; i++) {
            head = new Node(head);
            references.add(new WeakReference<>(head));
            references.add(new WeakReference<>(head));
        }
        return references;
    }

    static int cleared(List<WeakReference<Node>> references) {
        int cleared = 0;
        for (WeakReference<Node> reference : references) {
            if (reference.refersTo(null)) {
                cleared++;
            }
        }
        return cleared;
    }

    public static void main(String[] args) throws InterruptedException {
        List<WeakReference<Node>> references = chain(50);
        Reference<Node> head = references.getLast();
        for (int i = 0; i < 100 && !head.refersTo(null); i++) {
            System.gc();
            Thread.sleep(1);
        }
        System.out.println("cleared " + cleared(references) + " of " + references.size());
    }
}
