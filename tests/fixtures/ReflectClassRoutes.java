import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** {@code Class} objects as reflection types in static initializers, casts, switches, checked lists and handles. */
public class ReflectClassRoutes {
    interface Child extends Type {}

    static class Other implements Type {
        @Override
        public String toString() {
            return "other";
        }
    }

    static final Object VALUE = String[].class;

    static {
        System.out.println(Type.class.isInstance(VALUE));
    }

    static <T> T cast(Class<T> type, Object value) {
        return type.cast(value);
    }

    static void check(Object value) {
        System.out.println((value instanceof Type) + " " + (value instanceof GenericDeclaration) + " "
                + (value instanceof AnnotatedElement) + " " + (value instanceof Child));
        System.out.println(cast(Type.class, value));
        System.out.println(switch (value) {
            case Type type -> type.getTypeName();
            default -> "no";
        });
        try {
            System.out.println(cast(Child.class, value));
        } catch (ClassCastException e) {
            System.out.println("no Child");
        }
    }

    public static void main(String[] args) throws Throwable {
        check(VALUE);
        check(int.class);
        for (Type type : new Type[] {String.class, new Other(), int[][].class}) {
            System.out.println(type.getTypeName());
        }
        List<Type> checked = Collections.checkedList(new ArrayList<>(), Type.class);
        checked.add(cast(Type.class, VALUE));
        System.out.println(checked.get(0));
        Object[] elements = new AnnotatedElement[1];
        elements[0] = VALUE;
        System.out.println(elements[0]);
        MethodHandle name = MethodHandles.lookup()
                .findVirtual(Type.class, "getTypeName", MethodType.methodType(String.class));
        System.out.println((String) name.invokeExact((Type) String.class));
    }
}
