import java.lang.foreign.*;
import static java.lang.foreign.ValueLayout.*;

// Which thread may use a confined arena, in a program that starts none: "main" and one shutdown
// hook. The programs that start threads are in ForeignAccess and ForeignLifetime.
public class ForeignHooks {
    static Arena confined;
    static Arena shared;
    static MemorySegment own;
    static MemorySegment open;

    interface Action {
        Object run();
    }

    static void report(String name, Action action) {
        try {
            System.out.println(name + " = " + action.run());
        } catch (RuntimeException e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        confined = Arena.ofConfined();
        shared = Arena.ofShared();
        // Nothing can close this arena once main has ended, so it owns no memory.
        own = Arena.global().allocate(JAVA_INT, 4).reinterpret(confined, null);
        open = shared.allocate(JAVA_INT, 4);
        Runtime.getRuntime().addShutdownHook(new Thread(ForeignHooks::hook));
        report("main reads its own", () -> read(own));
        report("main reads the shared", () -> read(open));
    }

    static int read(MemorySegment segment) {
        int sum = 0;
        for (int i = 0; i < 4; i++) {
            segment.setAtIndex(JAVA_INT, i, i + 1);
            sum += segment.getAtIndex(JAVA_INT, i);
        }
        return sum;
    }

    static void hook() {
        report("hook reads main's", () -> read(own));
        report("hook reads main's by offset", () -> own.get(JAVA_INT, 0));
        report("hook writes main's", () -> {
            own.set(JAVA_INT, 0, 9);
            return "written";
        });
        report("hook allocates from main's", () -> confined.allocate(4));
        report("hook fills main's", () -> own.fill((byte) 1));
        report("hook copies out of main's", () -> open.copyFrom(own));
        report("hook copies main's to an array", () -> own.toArray(JAVA_INT).length);
        report("hook copies no bytes of main's", () -> open.copyFrom(own.asSlice(0, 0)).byteSize());
        report("hook closes main's", () -> {
            confined.close();
            return "closed";
        });
        report("main's admits the hook", () -> own.isAccessibleBy(Thread.currentThread()));
        report("main's is alive", () -> own.scope().isAlive());
        report("hook reads the shared", () -> read(open));
        report("hook closes the shared", () -> {
            shared.close();
            return "closed";
        });
        report("hook reads the closed", () -> read(open));
        report("hook fills the closed", () -> open.fill((byte) 1));
        report("hook compares the closed", () -> open.mismatch(Arena.global().allocate(4)));
        try (Arena mine = Arena.ofConfined()) {
            MemorySegment segment = mine.allocate(JAVA_INT, 4);
            report("hook reads its own", () -> read(segment));
            report("its own admits the hook", () -> segment.isAccessibleBy(Thread.currentThread()));
        }
        report("global in the hook", () -> read(Arena.global().allocate(JAVA_INT, 4)));
    }
}
