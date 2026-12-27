import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.AbstractList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class GenericTypes<C> {
    static class Order {}
    static abstract class Token<T> {}
    static class Outer<O> {
        class Inner<I> {}
        class Plain {}
        static class Nested<N> {}
        class Deeper {
            Object token = new Token<Map<O, Deeper>>() {};
        }
        <O> Object shadow() {
            return new Token<O>() {};
        }
        <U extends O> Object bounded() {
            class Local<W extends U> extends Token<W> {}
            return new Local<>();
        }
    }
    static class Raw extends ArrayList {}
    interface Marked {}
    interface Keyed<K> {}
    static abstract class Many<T> implements Comparable<T>, Marked, Keyed<List<T[]>> {}
    interface Wide<A> extends Keyed<A>, Marked {}
    static class Plain implements Marked, Runnable {
        public void run() {}
    }
    static class Bounds<A, B extends Number & Comparable<B>, C extends List<? super A>,
            D extends C, E extends Runnable, F extends List<A[]>, G extends Outer<A>.Inner<G>> {}
    enum Color { RED, GREEN }
    enum Shape { ROUND { } }
    record Point(int x) {}
    static class OnlyInSignature {}
    static class OnlyInBound {}
    static class Holder<T extends OnlyInBound> {}
    enum OnlyNamed { A, B }

    Object field = new Token<C>() {};

    static <T> Object method() {
        return new Token<T>() {};
    }
    static <T> Object method(int unused) {
        return new Token<T>() {};
    }
    static <T> Object lambda() {
        Supplier<Object> supplier = () -> new Token<List<T>>() {};
        return supplier.get();
    }
    static <T> Object local() {
        class Box<R> {}
        return new Token<Box<T>>() {};
    }
    <T extends Number> GenericTypes(T value) {
        constructed = new Token<T>() {};
    }
    GenericTypes() {}
    static Object constructed;

    /** A type reference, as injection and JSON libraries declare one. */
    static abstract class TypeRef<T> {
        final Type type;

        TypeRef() {
            Class<?> own = getClass();
            while (own.getSuperclass() != TypeRef.class) {
                own = own.getSuperclass();
            }
            type = ((ParameterizedType) own.getGenericSuperclass()).getActualTypeArguments()[0];
        }
    }
    static class Strings extends TypeRef<List<String>> {}
    static class Deeper extends Strings {}

    // A program's own implementations, as a JSON library writes them.
    record Parameterized(Type owner, Type raw, Type[] arguments) implements ParameterizedType {
        public Type[] getActualTypeArguments() {
            return arguments.clone();
        }
        public Type getRawType() {
            return raw;
        }
        public Type getOwnerType() {
            return owner;
        }
        @Override
        public boolean equals(Object other) {
            return other instanceof ParameterizedType p
                    && Objects.equals(owner, p.getOwnerType())
                    && raw.equals(p.getRawType())
                    && Arrays.equals(arguments, p.getActualTypeArguments());
        }
        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(owner) ^ raw.hashCode();
        }
    }
    record Wildcard(Type[] upper, Type[] lower) implements WildcardType {
        public Type[] getUpperBounds() {
            return upper.clone();
        }
        public Type[] getLowerBounds() {
            return lower.clone();
        }
    }
    record ArrayOf(Type component) implements GenericArrayType {
        public Type getGenericComponentType() {
            return component;
        }
    }
    static final class Loud implements Type {
        @Override
        public boolean equals(Object other) {
            System.out.println("asked the program's equals");
            return true;
        }
        @Override
        public int hashCode() {
            return 1;
        }
    }
    static final class Traced implements ParameterizedType {
        private final Type owner;
        private final Type raw;
        private final Type[] arguments;
        Traced(Type owner, Type raw, Type... arguments) {
            this.owner = owner;
            this.raw = raw;
            this.arguments = arguments;
        }
        public Type[] getActualTypeArguments() {
            System.out.print(" arguments");
            return arguments;
        }
        public Type getRawType() {
            System.out.print(" raw");
            return raw;
        }
        public Type getOwnerType() {
            System.out.print(" owner");
            return owner;
        }
    }

    static String describe(Type type) {
        if (type == null) {
            return "null";
        }
        if (type instanceof Class<?> c) {
            return "class " + c.getName();
        }
        if (type instanceof ParameterizedType p) {
            StringBuilder out = new StringBuilder("parameterized(").append(describe(p.getOwnerType()))
                    .append("; ").append(describe(p.getRawType()));
            for (Type argument : p.getActualTypeArguments()) {
                out.append("; ").append(describe(argument));
            }
            return out.append(')').toString();
        }
        if (type instanceof GenericArrayType a) {
            return "array(" + describe(a.getGenericComponentType()) + ")";
        }
        if (type instanceof WildcardType w) {
            return "wildcard(" + all(w.getUpperBounds()) + " / " + all(w.getLowerBounds()) + ")";
        }
        TypeVariable<?> v = (TypeVariable<?>) type;
        return "variable " + v.getName() + "/" + v + "/" + v.getTypeName();
    }

    static String all(Type[] types) {
        StringBuilder out = new StringBuilder("[");
        for (Type type : types) {
            out.append(describe(type)).append(", ");
        }
        return out.append(']').toString();
    }

    static Type argument(Object token) {
        Type type = token.getClass().getGenericSuperclass();
        return ((ParameterizedType) type).getActualTypeArguments()[0];
    }

    static void show(Class<?> c) {
        System.out.println(c.getName());
        Type superclass = c.getGenericSuperclass();
        System.out.println("  extends " + describe(superclass)
                + (superclass == null ? "" : " | " + superclass.getTypeName()));
        System.out.println("  implements " + all(c.getGenericInterfaces()));
        for (TypeVariable<?> variable : c.getTypeParameters()) {
            System.out.println("  declares " + variable + " " + all(variable.getBounds()));
        }
    }

    static void compare(Type ours, Type same, Type... others) {
        System.out.print(ours.getTypeName() + ": " + ours.equals(same) + " " + same.equals(ours)
                + " " + ours.equals(null) + " " + ours.equals("text"));
        for (Type other : others) {
            System.out.print(" " + ours.equals(other));
        }
        System.out.println();
    }

    static void shapes() {
        Class<?>[] classes = {
            new Token<List<Order>>() {}.getClass(),
            new Token<Map<String, int[]>[]>() {}.getClass(),
            new Token<List<? extends Number>>() {}.getClass(),
            new Token<List<? super Order>>() {}.getClass(),
            new Token<List<?>>() {}.getClass(),
            new Token<List<? extends Object>>() {}.getClass(),
            new Token<List<? super Object>>() {}.getClass(),
            new Token<Map.Entry<Order, Outer<Order>.Inner<Order>>>() {}.getClass(),
            new Token<Outer.Nested<String[][]>>() {}.getClass(),
            new Token<Outer<Order>.Plain>() {}.getClass(),
            new Token<Outer<?>.Inner<?>>() {}.getClass(),
            new Token<List<OnlyInSignature>[][]>() {}.getClass(),
            new Token<OnlyNamed[]>() {}.getClass(),
            Raw.class, Order.class, Object.class, Marked.class, Keyed.class, Wide.class, int.class,
            void.class, int[].class, String[][].class, Many.class, Plain.class, Bounds.class,
            Holder.class, Color.class, Shape.ROUND.getClass(), Point.class,
            ArrayList.class, HashMap.class, AbstractList.class, List.class, Runnable.class,
            Supplier.class,
        };
        for (Class<?> c : classes) {
            show(c);
        }
        Runnable lambda = () -> {};
        System.out.println(all(lambda.getClass().getGenericInterfaces()));
        System.out.println(lambda.getClass().getTypeParameters().length);
        GenericDeclaration declaration = HashMap.class;
        System.out.println(all(declaration.getTypeParameters()));
        // Its interfaces differ from the JDK's here (row "Generic signatures at run time").
        System.out.println(all(Class.class.getTypeParameters()));
    }

    static void classesOfSignatures() {
        Type named = argument(new Token<OnlyNamed>() {});
        Class<?> c = (Class<?>) named;
        System.out.println(Arrays.toString(c.getEnumConstants()) + " " + c.getSimpleName() + " "
                + c.getSuperclass().getSimpleName() + " " + c.isInstance(Color.RED));
        Class<?> bound = (Class<?>) Holder.class.getTypeParameters()[0].getBounds()[0];
        System.out.println(bound.getName() + " " + bound.isAssignableFrom(OnlyInBound.class));
    }

    static void scopes() {
        System.out.println(describe(argument(new GenericTypes<String>().field)));
        Object first = method();
        System.out.println(describe(argument(first)));
        System.out.println(argument(first).equals(argument(method())));
        System.out.println(argument(first) .equals(argument(method(1))));
        System.out.println(argument(first).hashCode() == argument(method()).hashCode());
        System.out.println(describe(argument(lambda())));
        System.out.println(describe(argument(local())));
        new GenericTypes<String>(1);
        System.out.println(all(((TypeVariable<?>) argument(constructed)).getBounds()));
        Outer<Order> outer = new Outer<>();
        TypeVariable<?> declared = Outer.class.getTypeParameters()[0];
        Type deeper = argument(outer.new Deeper().token);
        System.out.println(describe(deeper));
        System.out.println(((ParameterizedType) deeper).getActualTypeArguments()[0].equals(declared));
        System.out.println(argument(outer.shadow()).equals(declared));
        TypeVariable<?> w = (TypeVariable<?>) argument(outer.bounded());
        TypeVariable<?> u = (TypeVariable<?>) w.getBounds()[0];
        System.out.println(w + " " + u + " " + u.getBounds()[0].equals(declared));
        TypeVariable<?>[] bounds = Bounds.class.getTypeParameters();
        System.out.println(bounds[0].equals(bounds[0]) + " " + bounds[0].equals(bounds[1]) + " "
                + bounds[0].equals(Token.class.getTypeParameters()[0]) + " "
                + bounds[2].equals(bounds[3].getBounds()[0]));
    }

    static void identity() {
        Class<?> c = new Token<List<String>>() {}.getClass();
        System.out.println(c.getGenericSuperclass() == c.getGenericSuperclass());
        System.out.println(argument(new Strings()).equals(argument(new Strings())));
        ParameterizedType p = (ParameterizedType) c.getGenericSuperclass();
        System.out.println(p.getActualTypeArguments() != p.getActualTypeArguments());
        System.out.println(p.getActualTypeArguments()[0] == p.getActualTypeArguments()[0]);
        System.out.println(Many.class.getGenericInterfaces() != Many.class.getGenericInterfaces());
        System.out.println(Many.class.getGenericInterfaces()[0] == Many.class.getGenericInterfaces()[0]);
        System.out.println(Bounds.class.getTypeParameters() != Bounds.class.getTypeParameters());
        TypeVariable<?> b = Bounds.class.getTypeParameters()[1];
        System.out.println(b.getBounds() != b.getBounds());
    }

    static void equality() {
        ParameterizedType map = (ParameterizedType) argument(new Token<Map<String, Order>>() {});
        compare(map, new Parameterized(null, Map.class, new Type[] {String.class, Order.class}),
                new Parameterized(Map.class, Map.class, new Type[] {String.class, Order.class}),
                new Parameterized(null, List.class, new Type[] {String.class, Order.class}),
                new Parameterized(null, Map.class, new Type[] {Order.class, String.class}),
                new Parameterized(null, Map.class, new Type[] {String.class}));
        ParameterizedType inner =
                (ParameterizedType) argument(new Token<Outer<Order>.Inner<List<?>>>() {});
        Type owner = new Parameterized(GenericTypes.class, Outer.class, new Type[] {Order.class});
        Type wildcard = new Wildcard(new Type[] {Object.class}, new Type[0]);
        Type list = new Parameterized(null, List.class, new Type[] {wildcard});
        compare(inner, new Parameterized(owner, Outer.Inner.class, new Type[] {list}));
        System.out.println(map.hashCode() == new Parameterized(
                null, Map.class, new Type[] {String.class, Order.class}).hashCode());
        System.out.println(inner.hashCode()
                == new Parameterized(owner, Outer.Inner.class, new Type[] {list}).hashCode());

        for (Object token : new Object[] {
                new Token<List<? extends Number>>() {}, new Token<List<? super Order>>() {},
                new Token<List<?>>() {}}) {
            WildcardType w = (WildcardType) ((ParameterizedType) argument(token))
                    .getActualTypeArguments()[0];
            Type[] upper = w.getUpperBounds();
            Type[] lower = w.getLowerBounds();
            compare(w, new Wildcard(upper, lower),
                    new Wildcard(new Type[] {String.class}, lower),
                    new Wildcard(upper, new Type[] {String.class}),
                    new Wildcard(new Type[] {upper[0], upper[0]}, lower));
            System.out.println(w.hashCode() == (Arrays.hashCode(upper) ^ Arrays.hashCode(lower)));
        }
        GenericArrayType array = (GenericArrayType) argument(new Token<List<String>[]>() {});
        Type component = new Parameterized(null, List.class, new Type[] {String.class});
        compare(array, new ArrayOf(component), new ArrayOf(List.class));
        System.out.println(array.hashCode() == component.hashCode());

        ParameterizedType strings = (ParameterizedType) argument(new Token<List<String>>() {});
        System.out.println(" " + strings.equals(new Traced(null, List.class, new Loud())));
        System.out.println(" " + strings.equals(new Traced(null, new Loud(), String.class)));
        System.out.println(" " + strings.equals(new Traced(new Loud(), List.class, String.class)));

        Map<Type, String> keyed = new HashMap<>();
        keyed.put(new Parameterized(null, List.class, new Type[] {String.class}), "list of strings");
        System.out.println(keyed.get(strings) + " " + keyed.get(new Strings().type));

        TypeVariable<?> variable = Token.class.getTypeParameters()[0];
        System.out.println(variable.equals(null) + " " + variable.equals("T") + " "
                + variable.equals(variable));
    }

    public static void main(String[] args) {
        shapes();
        classesOfSignatures();
        scopes();
        identity();
        equality();
        System.out.println(describe(new Strings().type));
        System.out.println(describe(new Deeper().type));
        System.out.println(describe(new TypeRef<Map<String, List<Order>>>() {}.type));
    }
}
