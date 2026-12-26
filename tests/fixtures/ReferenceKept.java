import java.lang.ref.Reference;
import java.lang.ref.WeakReference;

/** Referents something still reaches, each through one kind of path, across collections. */
public class ReferenceKept {
    static Object inStatic;

    static final class Holder {
        Object field;
    }

    /** A reference with a strong field of the same name as the one the collector skips. */
    static final class Own extends WeakReference<Object> {
        Object referent;

        Own(Object weakly, Object strongly) {
            super(weakly);
            referent = strongly;
        }
    }

    static volatile WeakReference<Object> fromThread;
    static volatile boolean done;
    static WeakReference<Object> thrown;

    static void collect() throws InterruptedException {
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(1);
        }
    }

    static boolean cleared(Reference<?> reference) throws InterruptedException {
        for (int i = 0; i < 100 && !reference.refersTo(null); i++) {
            System.gc();
            Thread.sleep(1);
        }
        return reference.refersTo(null);
    }

    static WeakReference<Object> toStatic() {
        inStatic = new int[] {1};
        return new WeakReference<>(inStatic);
    }

    static WeakReference<Object> toField(Holder holder) {
        holder.field = new int[] {2};
        return new WeakReference<>(holder.field);
    }

    static WeakReference<Object> toElement(Object[] array) {
        array[0] = new int[] {3};
        return new WeakReference<>(array[0]);
    }

    static void fail() throws Exception {
        Exception e = new Exception("in flight");
        thrown = new WeakReference<>(e);
        throw e;
    }

    static void failAcrossCollections() throws Exception {
        try {
            fail();
        } finally {
            collect();
            System.out.println("in flight " + !thrown.refersTo(null));
        }
    }

    static void fenced() throws InterruptedException {
        Object only = new int[] {4};
        WeakReference<Object> reference = new WeakReference<>(only);
        collect();
        System.out.println("fenced " + !reference.refersTo(null));
        Reference.reachabilityFence(only);
    }

    static void locked() throws InterruptedException {
        Object lock = new Object();
        WeakReference<Object> reference = new WeakReference<>(lock);
        synchronized (lock) {
            collect();
            System.out.println("locked " + !reference.refersTo(null));
        }
    }

    public static void main(String[] args) throws Exception {
        WeakReference<Object> first = toStatic();
        Holder holder = new Holder();
        WeakReference<Object> second = toField(holder);
        Object[] array = new Object[1];
        WeakReference<Object> third = toElement(array);
        collect();
        System.out.println("static " + (first.get() == inStatic));
        System.out.println("field " + (second.get() == holder.field));
        System.out.println("element " + (third.get() == array[0]));
        inStatic = null;
        holder.field = null;
        array[0] = null;
        System.out.println("dropped " + cleared(first) + " " + cleared(second) + " " + cleared(third));

        fenced();
        locked();

        try {
            failAcrossCollections();
        } catch (Exception e) {
            System.out.println("caught " + (thrown.get() == e));
        }

        WeakReference<Object> literal = new WeakReference<>("a literal");
        collect();
        System.out.println("literal " + literal.get());

        Own own = new Own(new int[] {5}, new int[] {6});
        WeakReference<Object> strongly = new WeakReference<>(own.referent);
        System.out.println("own " + cleared(own) + " " + (strongly.get() == own.referent));

        Thread thread = new Thread(() -> {
            Object mine = new int[] {7};
            fromThread = new WeakReference<>(mine);
            while (!done) {
                Thread.yield();
            }
            Reference.reachabilityFence(mine);
        });
        thread.start();
        while (fromThread == null) {
            Thread.yield();
        }
        collect();
        System.out.println("another thread " + !fromThread.refersTo(null));
        done = true;
        thread.join();
        System.out.println("thread ended " + cleared(fromThread));
    }
}
