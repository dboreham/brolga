import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Fields that only a handle writes after they are initialized. A pass that proves something from
// the writes of a field has to see these writes.
public class VarHandleFacts {
    abstract static class Shape {
        abstract int sides();
    }

    static final class Triangle extends Shape {
        int sides() {
            return 3;
        }
    }

    static final class Square extends Shape {
        int sides() {
            return 4;
        }
    }

    static final class Box {
        String h_name = "name";
        Shape h_shape = new Triangle();
        int h_count = 1;
    }

    static final class Global {
        static String h_title = "title";
        static Shape h_outline = new Triangle();
        static int h_total = 1;
    }

    // The shape of a field that holds one object of a known class: an empty constructor, stored
    // first by the class's own initializer.
    static class Single {
        static Single h_instance = new Single();

        int id() {
            return 1;
        }
    }

    static final class Other extends Single {
        @Override
        int id() {
            return 2;
        }
    }

    static final VarHandle NAME;
    static final VarHandle SHAPE;
    static final VarHandle COUNT;
    static final VarHandle TITLE;
    static final VarHandle OUTLINE;
    static final VarHandle TOTAL;
    static final VarHandle INSTANCE;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            NAME = l.findVarHandle(Box.class, "h_name", String.class);
            SHAPE = l.findVarHandle(Box.class, "h_shape", Shape.class);
            COUNT = l.findVarHandle(Box.class, "h_count", int.class);
            TITLE = l.findStaticVarHandle(Global.class, "h_title", String.class);
            OUTLINE = l.findStaticVarHandle(Global.class, "h_outline", Shape.class);
            TOTAL = l.findStaticVarHandle(Global.class, "h_total", int.class);
            INSTANCE = l.findStaticVarHandle(Single.class, "h_instance", Single.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    // Recursion keeps the write in another function than the reads around it.
    private static void bump(Box box, int depth) {
        if (depth > 0) {
            bump(box, depth - 1);
            return;
        }
        COUNT.set(box, 7);
    }

    private static void bumpTotal(int depth) {
        if (depth > 0) {
            bumpTotal(depth - 1);
            return;
        }
        TOTAL.set(7);
    }

    private static String length(String text) {
        try {
            return "length " + text.length();
        } catch (NullPointerException e) {
            return "null";
        }
    }

    private static void never(Box box) {
        System.out.println(length(box.h_name));
        NAME.set(box, (String) null);
        System.out.println(box.h_name == null);
        System.out.println(length(box.h_name));
    }

    private static void neverStatic() {
        System.out.println(length(Global.h_title));
        TITLE.set((String) null);
        System.out.println(Global.h_title == null);
        System.out.println(length(Global.h_title));
    }

    private static void exact(Box box) {
        System.out.println(box.h_shape.sides());
        SHAPE.set(box, (Shape) new Square());
        System.out.println(box.h_shape.sides());
        System.out.println(Global.h_outline.sides());
        OUTLINE.set((Shape) new Square());
        System.out.println(Global.h_outline.sides());
    }

    private static void stable(Box box, int depth) {
        int before = box.h_count;
        bump(box, depth);
        System.out.println(before + " then " + box.h_count);
        int total = Global.h_total;
        bumpTotal(depth);
        System.out.println(total + " then " + Global.h_total);
    }

    private static void singleton() {
        System.out.println(Single.h_instance.id());
        INSTANCE.set((Single) new Other());
        System.out.println(Single.h_instance.id());
        INSTANCE.set((Single) null);
        System.out.println(Single.h_instance == null);
    }

    // Two loads with nothing but the write between them.
    private static void between(Box box) {
        String name = box.h_name;
        NAME.set(box, "other");
        String written = box.h_name;
        int total = Global.h_total;
        TOTAL.set(9);
        int stored = Global.h_total;
        System.out.println(name + " then " + written + ", " + total + " then " + stored);
    }

    public static void main(String[] args) {
        never(new Box());
        neverStatic();
        exact(new Box());
        stable(new Box(), args.length + 3);
        singleton();
        between(new Box());
    }
}
