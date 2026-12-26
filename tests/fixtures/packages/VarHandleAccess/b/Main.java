package b;

import a.Base;
import a.Door;
import a.Sibling;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Which fields a lookup may have, by the class that looks and the package it is in, and what
// each refusal says. The hash of the unnamed module that a JVM adds is cut off.
public class Main extends Base {
    static class Sub extends Main {
        static void look() {
            lookAt("Sub", MethodHandles.lookup());
        }
    }

    static class Unrelated {
        static void look() {
            lookAt("Unrelated", MethodHandles.lookup());
        }
    }

    static class Secret {
        private int hidden = 7;
        private static long hiddenStatic = 8;
    }

    static class Derived extends Secret {
    }

    private interface Lookup {
        VarHandle run() throws Exception;
    }

    static void show(String label, Lookup lookup) {
        try {
            VarHandle handle = lookup.run();
            System.out.println(label + " " + handle);
        } catch (Exception e) {
            System.out.println(label + " " + e.getClass().getSimpleName() + ": "
                    + e.getMessage().replaceAll(" \\(unnamed module.*", ""));
        }
    }

    static void lookAt(String who, MethodHandles.Lookup l) {
        Class<?>[] classes = {Base.class, Sibling.class, Main.class, Sub.class};
        String[] names = {"open", "kept", "keptStatic", "packaged", "own", "FIXED", "missing"};
        for (Class<?> c : classes) {
            for (String name : names) {
                String label = who + " " + c.getSimpleName() + "." + name;
                show(label, () -> l.findVarHandle(c, name, int.class));
                show(label + " static", () -> l.findStaticVarHandle(c, name, int.class));
            }
        }
    }

    public static void main(String[] args) throws Exception {
        lookAt("Main", MethodHandles.lookup());
        Sub.look();
        Unrelated.look();
        MethodHandles.Lookup l = MethodHandles.lookup();
        // Constant arguments, which have their own search.
        show("constant open", () -> l.findVarHandle(Base.class, "open", int.class));
        show("constant kept", () -> l.findVarHandle(Base.class, "kept", int.class));
        show("constant own", () -> l.findVarHandle(Base.class, "own", int.class));
        show("constant missing", () -> l.findVarHandle(Base.class, "missing", int.class));
        show("constant wrong type", () -> l.findVarHandle(Base.class, "open", long.class));
        show("nest mate", () -> l.findVarHandle(Secret.class, "hidden", int.class));
        show("inherited nest mate", () -> l.findVarHandle(Derived.class, "hidden", int.class));
        show("static nest mate", () -> l.findStaticVarHandle(Secret.class, "hiddenStatic", long.class));
        show("unseen class", () -> l.findVarHandle(Door.unseen(), "number", int.class));
        show("array", () -> l.findVarHandle(int[].class, "length", int.class));
        show("primitive", () -> l.findVarHandle(int.class, "length", int.class));
        show("no type", () -> l.findVarHandle(Base.class, "open", void.class));
        show("array type", () -> l.findVarHandle(Base.class, "open", String[][].class));
        show("empty name", () -> l.findVarHandle(Base.class, "", int.class));
        for (int missing = 0; missing < 3; missing++) {
            int which = missing;
            try {
                l.findVarHandle(which == 0 ? null : Base.class, which == 1 ? null : "open",
                        which == 2 ? null : int.class);
            } catch (NullPointerException e) {
                System.out.println("null argument " + which);
            }
        }
        MethodHandles.Lookup none = args.length == 0 ? null : l;
        try {
            none.findVarHandle(Base.class, "open", int.class);
        } catch (NullPointerException e) {
            System.out.println("null lookup");
        }
        // The object of a protected field is narrowed to the class that looked.
        VarHandle kept = l.findVarHandle(Base.class, "kept", int.class);
        System.out.println(kept.coordinateTypes());
        System.out.println((int) kept.get(new Main()) + " " + (int) kept.get(new Sub()));
        try {
            int never = (int) kept.get((Base) new Sibling());
        } catch (ClassCastException e) {
            System.out.println(e.getMessage());
        }
    }
}
