import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.BiFunction;

/**
 * Views of a {@code byte[]} whose type and byte order are only known at run time, what a handle
 * answers about itself, what it refuses, and the conversions of a site's types.
 */
public class ByteViewHandles {
    private static final VarHandle H =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle EXACT = H.withInvokeExactBehavior();
    private static final VarHandle NATIVE =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.nativeOrder());
    private static final VarHandle EXACT_FROM_FACTORY = MethodHandles
            .byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN)
            .withInvokeExactBehavior();
    private static VarHandle mutable = H;

    private static final Class<?>[] CLASSES = {
        short[].class, char[].class, int[].class, long[].class, float[].class, double[].class,
        null, int.class, String.class, byte[].class, boolean[].class, String[].class, int[][].class
    };
    private static final ByteOrder[] ORDERS = {
        ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN, ByteOrder.nativeOrder(), null
    };

    interface Action {
        Object run() throws Throwable;
    }

    private static void report(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    /** For a {@code NullPointerException}, whose message is each implementation's own. */
    private static void thrown(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName());
        }
    }

    private static byte[] bytes() {
        byte[] bytes = new byte[12];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (0x71 + 17 * i);
        }
        return bytes;
    }

    private static void describe(VarHandle handle) {
        System.out.println(handle + " " + handle.varType() + " " + handle.coordinateTypes() + " "
                + handle.hasInvokeExactBehavior());
        for (VarHandle.AccessMode mode : VarHandle.AccessMode.values()) {
            System.out.println("  " + mode + " " + handle.isAccessModeSupported(mode) + " "
                    + handle.accessModeType(mode));
        }
    }

    /** Sites that reach the handle through its interface, whatever its view. */
    private static void use(VarHandle handle) {
        byte[] a = bytes();
        report("get as Object", () -> {
            Object value = handle.get(a, 1);
            return value.getClass().getSimpleName() + " " + (value instanceof Character c ? (int) c : value);
        });
        report("set short", () -> {
            handle.set(a, 2, (short) 0x0102);
            return Arrays.toString(a);
        });
        report("set byte", () -> {
            handle.set(a, 3, (byte) -2);
            return Arrays.toString(a);
        });
        report("set char", () -> {
            handle.set(a, 3, 'A');
            return Arrays.toString(a);
        });
        report("set int", () -> {
            handle.set(a, 0, 0x01020304);
            return Arrays.toString(a);
        });
        report("set long", () -> {
            handle.set(a, 4, 0x0102030405060708L);
            return Arrays.toString(a);
        });
        report("set float", () -> {
            handle.set(a, 0, 1.5f);
            return Arrays.toString(a);
        });
        report("set double", () -> {
            handle.set(a, 0, -2.5);
            return Arrays.toString(a);
        });
        report("set boxed", () -> {
            handle.set(a, 1, (Object) Short.valueOf((short) 9));
            return Arrays.toString(a);
        });
        report("get long", () -> (long) handle.get(a, 2));
        report("get double", () -> (double) handle.get(a, 2));
        report("get out", () -> (double) handle.get(a, 11));
        report("volatile", () -> (long) handle.getVolatile(a, 0));
    }

    private static void refusals(byte[] a, int i) {
        report("getVolatile", () -> (int) H.getVolatile(a, i));
        report("getAcquire", () -> (int) H.getAcquire(a, i));
        report("getOpaque", () -> (int) H.getOpaque(a, i));
        report("setVolatile", () -> {
            H.setVolatile(a, i, 1);
            return "stored";
        });
        report("setRelease", () -> {
            H.setRelease(a, i, 1);
            return "stored";
        });
        report("setOpaque", () -> {
            H.setOpaque(a, i, 1);
            return "stored";
        });
        report("compareAndSet", () -> (boolean) H.compareAndSet(a, i, 1, 2));
        report("weakCompareAndSetPlain", () -> (boolean) H.weakCompareAndSetPlain(a, i, 1, 2));
        report("weakCompareAndSet", () -> (boolean) H.weakCompareAndSet(a, i, 1, 2));
        report("weakCompareAndSetAcquire", () -> (boolean) H.weakCompareAndSetAcquire(a, i, 1, 2));
        report("weakCompareAndSetRelease", () -> (boolean) H.weakCompareAndSetRelease(a, i, 1, 2));
        report("compareAndExchange", () -> (int) H.compareAndExchange(a, i, 1, 2));
        report("compareAndExchangeAcquire", () -> (int) H.compareAndExchangeAcquire(a, i, 1, 2));
        report("compareAndExchangeRelease", () -> (int) H.compareAndExchangeRelease(a, i, 1, 2));
        report("getAndSet", () -> (int) H.getAndSet(a, i, 1));
        report("getAndSetAcquire", () -> (int) H.getAndSetAcquire(a, i, 1));
        report("getAndSetRelease", () -> (int) H.getAndSetRelease(a, i, 1));
        report("getAndAdd", () -> (int) H.getAndAdd(a, i, 1));
        report("getAndAddAcquire", () -> (int) H.getAndAddAcquire(a, i, 1));
        report("getAndAddRelease", () -> (int) H.getAndAddRelease(a, i, 1));
        report("getAndBitwiseOr", () -> (int) H.getAndBitwiseOr(a, i, 1));
        report("getAndBitwiseOrRelease", () -> (int) H.getAndBitwiseOrRelease(a, i, 1));
        report("getAndBitwiseOrAcquire", () -> (int) H.getAndBitwiseOrAcquire(a, i, 1));
        report("getAndBitwiseAnd", () -> (int) H.getAndBitwiseAnd(a, i, 1));
        report("getAndBitwiseAndRelease", () -> (int) H.getAndBitwiseAndRelease(a, i, 1));
        report("getAndBitwiseAndAcquire", () -> (int) H.getAndBitwiseAndAcquire(a, i, 1));
        report("getAndBitwiseXor", () -> (int) H.getAndBitwiseXor(a, i, 1));
        report("getAndBitwiseXorRelease", () -> (int) H.getAndBitwiseXorRelease(a, i, 1));
        report("getAndBitwiseXorAcquire", () -> (int) H.getAndBitwiseXorAcquire(a, i, 1));
    }

    /**
     * One bad argument at a time. With two, which of them a JVM reports depends on the calls it
     * has made before.
     */
    private static void conversions() {
        byte[] a = bytes();
        byte[] none = null;
        Object string = "x";
        Object index = 1;
        Object nothing = null;
        Object wrong = new int[4];
        report("object array", () -> (int) H.get((Object) a, 1));
        report("string array", () -> (int) H.get(string, 1));
        report("int[] array", () -> (int) H.get((int[]) wrong, 1));
        thrown("null object array", () -> (int) H.get(nothing, 1));
        report("string index, string value", () -> {
            H.set(a, string, string);
            return "stored";
        });
        report("string index", () -> (int) H.get(a, string));
        report("boxed index", () -> (int) H.get(a, index));
        report("Integer index", () -> (int) H.get(a, Integer.valueOf(2)));
        thrown("null Integer index", () -> (int) H.get(none, (Integer) null));
        report("char index", () -> (int) H.get(a, 'a'));
        report("short index", () -> (int) H.get(a, (short) 3));
        report("long index", () -> (int) H.get(a, 1L));
        report("int array coordinate", () -> (int) H.get(1, 1));
        report("string value", () -> {
            H.set(a, 1, string);
            return "stored";
        });
        report("string value, null array", () -> {
            H.set(none, 100, string);
            return "stored";
        });
        thrown("null value", () -> {
            H.set(a, 100, (Integer) null);
            return "stored";
        });
        report("long value", () -> {
            H.set(a, 1, 1L);
            return "stored";
        });
        report("widened get", () -> (long) H.get(a, 1));
        report("boxed get", () -> (Object) H.get(a, 1));
        report("boolean get", () -> (boolean) H.get(a, 1));
        report("short get", () -> (short) H.get(a, 1));
        report("one argument", () -> (int) H.get(a));
        report("no value", () -> {
            H.set(a, 1);
            return "stored";
        });
        report("one argument volatile", () -> (int) H.getVolatile(a));
        report("statement get", () -> {
            H.get(a, 100);
            return "read";
        });
        report("exact", () -> (int) EXACT.get(a, 1));
        report("exact widened", () -> (long) EXACT.get(a, 1));
        report("exact volatile", () -> (long) EXACT.getVolatile(a, 1));
        report("exact volatile, same type", () -> (int) EXACT.getVolatile(a, 1));
        report("exact set", () -> {
            EXACT.set(a, 1, (short) 1);
            return "stored";
        });
        report("back from exact", () -> (long) EXACT.withInvokeBehavior().get(a, 1));
    }

    public static void main(String[] args) throws Throwable {
        for (Class<?> type : CLASSES) {
            for (ByteOrder order : ORDERS) {
                report("view of " + type + " " + order, () -> {
                    VarHandle handle = MethodHandles.byteArrayViewVarHandle(type, order);
                    describe(handle);
                    use(handle);
                    use(handle.withInvokeExactBehavior());
                    return "made";
                });
            }
        }
        BiFunction<Class<?>, ByteOrder, VarHandle> reference = MethodHandles::byteArrayViewVarHandle;
        use(reference.apply(args.length == 0 ? long[].class : int[].class, ByteOrder.LITTLE_ENDIAN));
        MethodHandle found = MethodHandles.lookup().findStatic(MethodHandles.class,
                "byteArrayViewVarHandle",
                MethodType.methodType(VarHandle.class, Class.class, ByteOrder.class));
        use((VarHandle) found.invokeExact((Class<?>) char[].class, ByteOrder.BIG_ENDIAN));
        use(mutable);
        refusals(bytes(), 0);
        refusals(null, 100);
        conversions();
        stored();
    }

    /** Sites of handles that constants name in full. */
    private static void stored() {
        byte[] a = bytes();
        report("native order", () -> (int) NATIVE.get(a, 1));
        report("native order, volatile", () -> (int) NATIVE.getVolatile(a, 1));
        report("native order, handle", () -> NATIVE.toString());
        report("exact from the factory", () -> (short) EXACT_FROM_FACTORY.get(a, 1));
        report("exact from the factory, widened", () -> (int) EXACT_FROM_FACTORY.get(a, 1));
        report("exact from the factory, set", () -> {
            EXACT_FROM_FACTORY.set(a, 1, (short) 5);
            return Arrays.toString(a);
        });
        report("exact from the factory, set int", () -> {
            EXACT_FROM_FACTORY.set(a, 1, 5);
            return Arrays.toString(a);
        });
    }
}
