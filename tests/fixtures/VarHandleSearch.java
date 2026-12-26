import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Lookups whose class, name or type is only known at run time, and what a handle says of itself.
public class VarHandleSearch {
    int alpha = 1;
    int beta = 2;
    long gamma = 3;
    String delta = "four";
    static int epsilon = 5;
    final int zeta = 6;
    static final String ETA = "seven";
    int __jrtUser = 17;
    static long user$$field = 23;

    static class Types {
        boolean z;
        byte b;
        short s;
        char c;
        int i;
        long j;
        float f;
        double d;
        String text;
        final double constant = Math.random();
    }

    static class Other {
        int alpha = 10;
        Object[] array = new Object[0];
    }

    interface Constants {
        int LIMIT = 9;
    }

    static class Implementor implements Constants {
    }

    static class Lazy {
        static int value;

        static {
            System.out.println("initialized");
        }
    }

    private interface Lookup {
        VarHandle run() throws Exception;
    }

    private static void show(String label, Lookup lookup) {
        try {
            VarHandle handle = lookup.run();
            System.out.println(label + " " + handle + " " + handle.varType().getSimpleName() + " "
                    + handle.coordinateTypes().size());
        } catch (ReflectiveOperationException e) {
            System.out.println(label + " " + e.getClass().getSimpleName() + ": "
                    + e.getMessage().replaceAll(" \\(unnamed module.*", ""));
        } catch (Exception e) {
            System.out.println(label + " " + e.getClass().getSimpleName());
        }
    }

    private static VarHandle helper(Class<?> owner, String name) throws Exception {
        return MethodHandles.lookup().findVarHandle(owner, name, int.class);
    }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup l = MethodHandles.lookup();
        String[] names = {"alpha", "beta", "gamma", "delta", "epsilon", "zeta", "ETA", "theta", "__jrtUser", "user$$field"};
        Class<?>[] types = {int.class, long.class, String.class};
        for (String name : names) {
            for (Class<?> type : types) {
                String label = name + " " + type.getSimpleName();
                show(label, () -> l.findVarHandle(VarHandleSearch.class, name, type));
                show(label + " static", () -> l.findStaticVarHandle(VarHandleSearch.class, name, type));
            }
        }
        Class<?>[] owners = {VarHandleSearch.class, Other.class, Implementor.class};
        for (Class<?> owner : owners) {
            show("class at run time " + owner.getSimpleName(), () -> l.findVarHandle(owner, "alpha", int.class));
            show("all at run time " + owner.getSimpleName(),
                    () -> l.findVarHandle(owner, names[args.length], types[args.length]));
            show("helper " + owner.getSimpleName(), () -> helper(owner, "alpha"));
        }
        show("array field", () -> l.findVarHandle(Other.class, "array", Object[].class));
        show("interface constant", () -> l.findStaticVarHandle(Implementor.class, "LIMIT", int.class));

        VarHandle beta = l.findVarHandle(VarHandleSearch.class, names[1 + args.length], int.class);
        VarHandleSearch o = new VarHandleSearch();
        System.out.println((int) beta.getAndAdd(o, 40) + " " + o.beta);
        System.out.println(beta.compareAndSet(o, 42, 43) + " " + o.beta);

        for (VarHandle handle : new VarHandle[] {beta,
                l.findVarHandle(VarHandleSearch.class, "zeta", int.class),
                l.findStaticVarHandle(VarHandleSearch.class, "epsilon", int.class)}) {
            for (VarHandle.AccessMode mode : VarHandle.AccessMode.values()) {
                System.out.println(mode + " " + mode.methodName() + " " + handle.accessModeType(mode) + " "
                        + handle.isAccessModeSupported(mode));
            }
        }
        Class<?>[] fieldTypes = {boolean.class, byte.class, short.class, char.class, int.class, long.class,
                float.class, double.class, String.class, double.class};
        String[] fieldNames = {"z", "b", "s", "c", "i", "j", "f", "d", "text", "constant"};
        for (int i = 0; i < fieldNames.length; i++) {
            VarHandle handle = l.findVarHandle(Types.class, fieldNames[i], fieldTypes[i]);
            StringBuilder modes = new StringBuilder(fieldNames[i]);
            for (VarHandle.AccessMode mode : VarHandle.AccessMode.values()) {
                modes.append(handle.isAccessModeSupported(mode) ? " 1" : " 0");
            }
            System.out.println(modes);
        }
        try {
            System.out.println(beta.isAccessModeSupported(null));
        } catch (NullPointerException e) {
            System.out.println("null mode asked for");
        }
        try {
            beta.coordinateTypes().set(0, String.class);
            System.out.println("changed");
        } catch (UnsupportedOperationException e) {
            System.out.println("coordinates stay");
        }
        System.out.println((int) l.findVarHandle(VarHandleSearch.class, "__jrtUser", int.class).get(o) + " "
                + (long) l.findStaticVarHandle(VarHandleSearch.class, "user$$field", long.class).get());

        System.out.println(VarHandle.AccessMode.valueFromMethodName("getAndAdd"));
        try {
            VarHandle.AccessMode.valueFromMethodName("x");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
        try {
            beta.accessModeType(null);
        } catch (NullPointerException e) {
            System.out.println("null mode");
        }

        VarHandle exact = beta.withInvokeExactBehavior();
        System.out.println(exact.hasInvokeExactBehavior() + " " + beta.hasInvokeExactBehavior() + " "
                + (exact == beta) + " " + (beta.withInvokeBehavior() == beta) + " "
                + (exact.withInvokeExactBehavior() == exact) + " " + (exact.withInvokeBehavior() == beta)
                + " " + beta.equals(l.findVarHandle(VarHandleSearch.class, "beta", int.class)));

        // The lookup leaves the class alone; the first access initializes it.
        VarHandle lazy = l.findStaticVarHandle(Lazy.class, "value", int.class);
        System.out.println("looked up " + lazy.accessModeType(VarHandle.AccessMode.GET));
        lazy.set(11);
        System.out.println((int) lazy.get());

        VarHandle none = args.length == 0 ? null : beta;
        try {
            none.set(o, 1);
        } catch (NullPointerException e) {
            System.out.println("null handle");
        }
    }
}
