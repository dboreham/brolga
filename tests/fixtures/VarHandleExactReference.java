import java.lang.invoke.*;
import java.util.function.Function;

public class VarHandleExactReference {
    static int value = 31;
    static VarHandle convert(VarHandle h, int index) throws Throwable {
        Function<VarHandle, VarHandle> convert = VarHandle::withInvokeExactBehavior;
        return convert.apply(h);
    }
    static void access(VarHandle h) {
        try { System.out.println((long) h.get()); }
        catch (WrongMethodTypeException e) { System.out.println("wrong get"); }
        System.out.println((int) h.get());
    }
    public static void main(String[] args) throws Throwable {
        VarHandle h = MethodHandles.lookup().findStaticVarHandle(VarHandleExactReference.class, "value", int.class);
        access(h);
        access(convert(h, args.length));
    }
}
