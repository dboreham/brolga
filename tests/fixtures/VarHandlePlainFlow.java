import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.function.Supplier;

public class VarHandlePlainFlow {
    static int value = 17;
    static VarHandle escaped;
    static final VarHandle CONSTANT;
    static {
        try {
            CONSTANT = MethodHandles.lookup().findStaticVarHandle(VarHandlePlainFlow.class, "value", int.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
    static void access(VarHandle handle) {
        System.out.println((long) handle.get());
        handle.set((short) 23);
        System.out.println(handle.compareAndSet(23, 29));
        System.out.println((long) handle.get());
    }
    static VarHandle unusedExact(VarHandle h) { return h.withInvokeExactBehavior(); }
    public static void main(String[] args) throws Throwable {
        String[] names = {"value"};
        escaped = MethodHandles.lookup().findStaticVarHandle(VarHandlePlainFlow.class, names[args.length], int.class);
        VarHandle[] array = {escaped, CONSTANT};
        ArrayList<VarHandle> list = new ArrayList<>();
        for (VarHandle handle : array) list.add(handle);
        Supplier<VarHandle> callback = () -> list.get(0);
        access(callback.get());
        access(list.get(1));
    }
}
