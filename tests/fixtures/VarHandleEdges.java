import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.WrongMethodTypeException;

/** Sums that wrap around in narrow fields, comparisons by bits, and a handle read by its own class's initializer. */
public class VarHandleEdges {
    byte b = Byte.MAX_VALUE;
    short s = Short.MAX_VALUE;
    char c = Character.MAX_VALUE;
    float f = Float.intBitsToFloat(0x7fc01234);
    double d = -0.0;
    int x = 1;

    static final VarHandle X;

    static {
        try {
            X = MethodHandles.lookup().findVarHandle(VarHandleEdges.class, "x", int.class);
            System.out.println((int) X.get(new VarHandleEdges()));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static VarHandle find(String name, Class<?> type) throws ReflectiveOperationException {
        return MethodHandles.lookup().findVarHandle(VarHandleEdges.class, name, type);
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        VarHandleEdges o = new VarHandleEdges();

        VarHandle b = find("b", byte.class);
        System.out.println((byte) b.getAndAdd(o, (byte) 1) + " " + (byte) b.get(o));
        System.out.println(b.compareAndSet(o, (byte) -128, (byte) 3) + " " + o.b);
        VarHandle s = find("s", short.class);
        System.out.println((short) s.getAndAdd(o, (short) 1) + " " + (short) s.get(o));
        VarHandle c = find("c", char.class);
        System.out.println((int) (char) c.getAndAdd(o, (char) 1) + " " + (int) (char) c.get(o));

        VarHandle f = find("f", float.class);
        System.out.println(f.compareAndSet(o, Float.intBitsToFloat(0x7fc01235), 2f));
        System.out.println(f.compareAndSet(o, Float.intBitsToFloat(0x7fc01234), 3f));
        VarHandle d = find("d", double.class);
        System.out.println(d.compareAndSet(o, 0.0, 1.0));
        System.out.println(d.compareAndSet(o, -0.0, 2.0));

        System.out.println((int) X.get(o));
        final VarHandle exact = X.withInvokeExactBehavior();
        try {
            Object result = exact.get(o);
            System.out.println(result);
        } catch (WrongMethodTypeException e) {
            System.out.println("exact refuses another type");
        }
    }
}
