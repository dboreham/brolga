import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.invoke.WrongMethodTypeException;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.Supplier;

public class VarHandleExactFlow {
    static int value = 17;
    static VarHandle escaped;
    static final VarHandle CONSTANT;
    static {
        try {
            CONSTANT = MethodHandles.lookup().findStaticVarHandle(VarHandleExactFlow.class, "value", int.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
    static void access(VarHandle handle) {
        System.out.println(handle.hasInvokeExactBehavior());
        try { System.out.println((long) handle.get()); }
        catch (WrongMethodTypeException e) { System.out.println("wrong get"); }
        try { handle.set((short) 23); System.out.println("set"); }
        catch (WrongMethodTypeException e) { System.out.println("wrong set"); }
        System.out.println((int) handle.get());
    }
    public static void main(String[] args) throws Throwable {
        String[] fields = {"value"};
        VarHandle plain = MethodHandles.lookup().findStaticVarHandle(VarHandleExactFlow.class, fields[args.length], int.class);
        // No exact handle exists until all these accesses have run.
        access(plain);
        access(CONSTANT);
        escaped = plain.withInvokeExactBehavior();
        VarHandle[] array = {escaped};
        ArrayList<VarHandle> list = new ArrayList<>();
        list.add(array[0]);
        Supplier<VarHandle> callback = () -> list.get(0);
        access(callback.get());
        Function<VarHandle, VarHandle> exact = VarHandle::withInvokeExactBehavior;
        access(exact.apply(plain));
        MethodType type = MethodType.methodType(VarHandle.class);
        MethodHandle constant = MethodHandles.lookup().findVirtual(VarHandle.class, "withInvokeExactBehavior", type);
        access((VarHandle) constant.invokeExact(plain));
        String[] methods = {"withInvokeExactBehavior"};
        MethodHandle computed = MethodHandles.lookup().findVirtual(VarHandle.class, methods[args.length], type);
        access((VarHandle) computed.invokeExact(plain));
        access(escaped.withInvokeBehavior());
        access(plain);
    }
}
