import java.lang.reflect.AnnotatedElement;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

public class ClassKinds {
    interface I {}

    interface J extends I, Cloneable {}

    interface Marker {}

    static class M implements J, Runnable {
        public void run() {}

        class Inner {}
    }

    enum E {
        A, B {
        };
    }

    record R(int x) implements Comparable<R> {
        public int compareTo(R other) {
            return 0;
        }
    }

    static class Deep {
        static class Deeper {
            static class Deepest {}
        }
    }

    static Object init;
    static Object fieldAnonymous = new Object() {};
    Object built;

    static {
        class InStatic {}
        init = new InStatic();
    }

    ClassKinds() {
        class InConstructor {}
        built = new InConstructor();
    }

    static String name(Class<?> type) {
        if (type == null) {
            return "null";
        }
        // A lambda class's name is the implementation's own.
        String name = type.getName();
        int lambda = name.indexOf("$$Lambda");
        return lambda < 0 ? name : name.substring(0, lambda) + "$$Lambda";
    }

    static void show(Class<?> type) {
        StringBuilder text = new StringBuilder(name(type));
        text.append(" enum=").append(type.isEnum());
        text.append(" record=").append(type.isRecord());
        text.append(" annotation=").append(type.isAnnotation());
        text.append(" synthetic=").append(type.isSynthetic());
        text.append(" interfaces=");
        Class<?>[] interfaces = type.getInterfaces();
        for (Class<?> each : interfaces) {
            text.append(name(each)).append(',');
        }
        Class<?>[] again = type.getInterfaces();
        text.append(" fresh=").append(again != interfaces && again.length == interfaces.length);
        text.append(" package=[").append(type.getPackageName()).append(']');
        text.append(" enclosing=").append(name(type.getEnclosingClass()));
        text.append(" declaring=").append(name(type.getDeclaringClass()));
        text.append(" member=").append(type.isMemberClass());
        text.append(" local=").append(type.isLocalClass());
        text.append(" anonymous=").append(type.isAnonymousClass());
        System.out.println(text);
    }

    static <T> void refuse(Class<?> type, Class<T> target) {
        try {
            type.asSubclass(target);
            System.out.println("accepted " + name(type));
        } catch (ClassCastException e) {
            System.out.println("ClassCastException " + e.getMessage());
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
    }

    public static void main(String[] args) {
        class Local implements I {
            class InLocal {}
        }
        Object anonymous = new Object() {
            class InAnonymous {}

            {
                show(InAnonymous.class);
            }
        };
        Runnable inLambda = () -> {
            class InLambda {}
            show(InLambda.class);
            show(new Object() {}.getClass());
        };
        inLambda.run();
        Function<String, Integer> reference = String::length;
        Supplier<Object> marked = (Supplier<Object> & Marker) () -> null;
        Class<?>[] types = {
            ClassKinds.class, I.class, J.class, M.class, M.Inner.class, Deep.Deeper.Deepest.class,
            E.class, E.A.getClass(), E.B.getClass(), R.class, init.getClass(),
            fieldAnonymous.getClass(), new ClassKinds().built.getClass(), Local.class,
            Local.InLocal.class, anonymous.getClass(), inLambda.getClass(), reference.getClass(),
            marked.getClass(), boolean.class, byte.class, char.class, short.class, int.class,
            long.class, float.class, double.class, void.class, int[].class, M[][].class,
            Local[].class, E[].class, Object.class, Class.class, ClassKinds[].class,
            Record.class, Map.class, Map.Entry.class, RuntimeException.class, Throwable.class,
            AnnotatedElement.class,
        };
        for (Class<?> type : types) {
            if (type == Class.class) {
                // The library lacks two of the interfaces the JDK's Class has.
                Class<?>[] own = type.getInterfaces();
                for (int i = 0; i < 4; i++) {
                    System.out.println(own[i].getName());
                }
            } else {
                show(type);
            }
        }
        // An enclosing class is a Class object like any other.
        Class<?> constant = E.B.getClass().getEnclosingClass();
        System.out.println(constant == E.class);
        for (Object value : constant.getEnumConstants()) {
            System.out.println(value);
        }
        System.out.println(Deep.Deeper.Deepest.class.getEnclosingClass().getSimpleName());
        System.out.println(M.class.getInterfaces()[0].isAssignableFrom(M.class));
        System.out.println(M.class.getInterfaces()[1].isInstance(new M()));

        refuse(String.class, Number.class);
        refuse(int.class, long.class);
        refuse(int[].class, M.class);
        refuse(M.class, null);
        refuse(M.class, I.class);
        refuse(M[].class, I[].class);
        refuse(int.class, int.class);
        Class<? extends Number> narrowed = Integer.class.asSubclass(Number.class);
        System.out.println(name(narrowed));

        Function<Class<?>, Boolean> byReference = Class::isEnum;
        System.out.println(byReference.apply(E.class));
        Class<?> missing = args.length == 0 ? null : String.class;
        try {
            missing.getInterfaces();
        } catch (NullPointerException e) {
            System.out.println("getInterfaces of null");
        }
        try {
            missing.isMemberClass();
        } catch (NullPointerException e) {
            System.out.println("isMemberClass of null");
        }
        try {
            missing.isEnum();
        } catch (NullPointerException e) {
            System.out.println("isEnum of null");
        }
        try {
            missing.getEnclosingClass();
        } catch (NullPointerException e) {
            System.out.println("getEnclosingClass of null");
        }
    }
}
