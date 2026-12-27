import java.lang.invoke.*;
import java.util.function.Function;

public class VarHandleExactMethodHandle {
    static int value = 31;
    static VarHandle convert(VarHandle h, int index) throws Throwable {
        MethodHandle convert = MethodHandles.lookup().findVirtual(VarHandle.class, "withInvokeExactBehavior", MethodType.methodType(VarHandle.class));
        return (VarHandle) convert.invokeExact(h);
    }
    static void access(VarHandle h) {
        try { System.out.println((long) h.get()); }
        catch (WrongMethodTypeException e) { System.out.println("wrong get"); }
        System.out.println((int) h.get());
    }
    public static void main(String[] args) throws Throwable {
        VarHandle h = MethodHandles.lookup().findStaticVarHandle(VarHandleExactMethodHandle.class, "value", int.class);
        access(h);
        access(convert(h, args.length));
    }
}
