import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Methods of a program whose names look like ones the library keeps for itself. */
public class LookupOfInternalLookingNames {
    static int __jrtUser(int x) {
        return x + 1;
    }

    static int user$$method(int x) {
        return x + 2;
    }

    int __jrtBound(int x) {
        return x + 3;
    }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        MethodType type = MethodType.methodType(int.class, int.class);
        for (String name : new String[] {"__jrtUser", "user$$method", "__jrtBound"}) {
            try {
                MethodHandle found = lookup.findStatic(LookupOfInternalLookingNames.class, name, type);
                System.out.println(name + " " + (int) found.invokeExact(10));
            } catch (ReflectiveOperationException e) {
                System.out.println(name + " " + e.getClass().getSimpleName());
            }
        }
        MethodHandle constant = lookup.findStatic(LookupOfInternalLookingNames.class, "__jrtUser", type);
        System.out.println((int) constant.invokeExact(20));
        MethodHandle bound = lookup.findVirtual(LookupOfInternalLookingNames.class, "__jrtBound", type);
        System.out.println((int) bound.bindTo(new LookupOfInternalLookingNames()).invokeExact(30));
    }
}
