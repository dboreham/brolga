import java.lang.invoke.*;
import java.util.function.Function;

public class VarHandleExactComputed {
    static int value = 31;
    static VarHandle convert(VarHandle h, int index) throws Throwable {
        String[] names = {"withInvokeExactBehavior"};
        MethodHandle convert = MethodHandles.lookup().findVirtual(VarHandle.class, names[index], MethodType.methodType(VarHandle.class));
        return (VarHandle) convert.invokeExact(h);
    }
    static void access(VarHandle h) {
        try { System.out.println((long) h.get()); }
        catch (WrongMethodTypeException e) { System.out.println("wrong get"); }
        System.out.println((int) h.get());
    }
    public static void main(String[] args) throws Throwable {
        VarHandle h = MethodHandles.lookup().findStaticVarHandle(VarHandleExactComputed.class, "value", int.class);
        access(h);
        access(convert(h, args.length));
    }
}
