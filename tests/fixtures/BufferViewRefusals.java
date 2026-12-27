import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BiFunction;

/**
 * What {@code MethodHandles.byteBufferViewVarHandle} and its handles answer about themselves,
 * refuse and convert, with the type and the byte order also computed.
 */
public class BufferViewRefusals {
    private static final VarHandle H =
            MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle EXACT = H.withInvokeExactBehavior();
    private static final VarHandle NATIVE =
            MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.nativeOrder());
    private static VarHandle mutable = H;

    private static final Class<?>[] CLASSES = {
        short[].class, char[].class, int[].class, long[].class, float[].class, double[].class,
        null, int.class, String.class, byte[].class, boolean[].class, String[].class, int[][].class
    };
    private static final ByteOrder[] ORDERS = {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN, null};

    interface Action {
        Object run() throws Throwable;
    }

    private static void report(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (NullPointerException e) {
            System.out.println(what + " ! " + e.getClass().getName());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    private static void describe(VarHandle handle) {
        System.out.println(handle + " " + handle.varType() + " " + handle.coordinateTypes() + " "
                + handle.hasInvokeExactBehavior() + " " + handle.withInvokeExactBehavior().hasInvokeExactBehavior()
                + " " + (handle.withInvokeBehavior() == handle));
        for (var mode : AccessMode.values()) {
            System.out.println(mode + " " + handle.isAccessModeSupported(mode) + " " + handle.accessModeType(mode));
        }
    }

    private static void uses(String what, VarHandle h) {
        var b = ByteBuffer.allocate(16);
        report(what + " null", () -> (int) h.get((ByteBuffer) null, 0));
        report(what + " null negative", () -> (int) h.get((ByteBuffer) null, -1));
        report(what + " null set", () -> {
            h.set((ByteBuffer) null, 0, 1);
            return "set";
        });
        report(what + " null cas", () -> h.compareAndSet((ByteBuffer) null, 0, 1, 2));
        report(what + " null volatile", () -> (int) h.getVolatile((ByteBuffer) null, 0));
        report(what + " box value", () -> {
            h.set(b, 0, Integer.valueOf(7));
            return (Object) h.get(b, 0);
        });
        report(what + " short value", () -> {
            h.set(b, 4, (short) -3);
            return (long) h.get(b, 4);
        });
        report(what + " object index", () -> (int) h.get(b, (Object) 4));
        report(what + " object buffer", () -> (int) h.get((Object) b, 0));
        report(what + " null value", () -> {
            h.set(b, 0, (Object) null);
            return "set";
        });
        report(what + " no result", () -> {
            h.get(b, 99);
            return "read";
        });
    }

    /** A call that is wrong in two ways, whose wording a JVM varies. */
    private static void thrown(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        for (var type : CLASSES) {
            for (var order : ORDERS) {
                report("make " + type + " " + order, () -> MethodHandles.byteBufferViewVarHandle(type, order));
            }
        }
        BiFunction<Class<?>, ByteOrder, VarHandle> reference = MethodHandles::byteBufferViewVarHandle;
        describe(H);
        describe(NATIVE);
        for (int i = 0; i < 6; i++) {
            describe(reference.apply(CLASSES[i], ByteOrder.BIG_ENDIAN));
        }
        uses("constant", H);
        uses("mutable", mutable);
        uses("computed", reference.apply(CLASSES[2], ByteOrder.BIG_ENDIAN));

        var b = ByteBuffer.allocate(16);
        report("exact", () -> {
            EXACT.set(b, 0, 5);
            return (int) EXACT.get(b, 0);
        });
        report("exact long", () -> (long) EXACT.get(b, 0));
        report("exact volatile", () -> (int) EXACT.getVolatile(b, 0));
        thrown("exact short", () -> {
            EXACT.set(b, 0, (short) 1);
            return "set";
        });
        report("long result", () -> (long) H.get(b, 0));
        report("boolean result", () -> (boolean) H.get(b, 0));
        report("long value", () -> {
            H.set(b, 0, 1L);
            return "set";
        });
        report("long index", () -> (int) H.get(b, 0L));
        report("too few", () -> (int) H.get(b));
        report("native", () -> {
            NATIVE.set(b, 0, 0x0102030405060708L);
            return b.get(0) + " " + b.get(7);
        });
        // The order of the handle is what counts, and not the buffer's.
        report("order", () -> {
            var little = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            H.set(little, 0, 0x01020304);
            return little.get(0) + " " + little.getInt(0);
        });
    }
}
