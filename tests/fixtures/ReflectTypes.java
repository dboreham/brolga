import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

public class ReflectTypes {
    static final class Parameterized implements ParameterizedType {
        private final Type raw;
        private final Type[] arguments;

        Parameterized(Type raw, Type... arguments) {
            this.raw = raw;
            this.arguments = arguments;
        }

        @Override
        public Type[] getActualTypeArguments() {
            return arguments.clone();
        }

        @Override
        public Type getRawType() {
            return raw;
        }

        @Override
        public Type getOwnerType() {
            return null;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ParameterizedType that && that.getOwnerType() == null
                && raw.equals(that.getRawType())
                && Arrays.equals(arguments, that.getActualTypeArguments());
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(raw);
        }

        @Override
        public String toString() {
            StringJoiner joined = new StringJoiner(", ", raw.getTypeName() + "<", ">");
            for (Type argument : arguments) {
                joined.add(argument.getTypeName());
            }
            return joined.toString();
        }
    }

    record ArrayOf(Type component) implements GenericArrayType {
        @Override
        public Type getGenericComponentType() {
            return component;
        }

        @Override
        public String toString() {
            return component.getTypeName() + "[]";
        }
    }

    record Wildcard(Type upper) implements WildcardType {
        @Override
        public Type[] getUpperBounds() {
            return new Type[] {upper};
        }

        @Override
        public Type[] getLowerBounds() {
            return new Type[0];
        }

        @Override
        public String getTypeName() {
            return "? extends " + upper.getTypeName();
        }
    }

    record Declaration(String name) implements GenericDeclaration {
        @Override
        public TypeVariable<?>[] getTypeParameters() {
            return new TypeVariable<?>[] {new Variable(this, "T")};
        }

        @Override
        public <T extends Annotation> T getAnnotation(Class<T> type) {
            return null;
        }

        @Override
        public Annotation[] getAnnotations() {
            return null;
        }

        @Override
        public Annotation[] getDeclaredAnnotations() {
            return null;
        }
    }

    record Variable(Declaration declaration, String name) implements TypeVariable<Declaration> {
        @Override
        public Type[] getBounds() {
            return new Type[] {Object.class};
        }

        @Override
        public Declaration getGenericDeclaration() {
            return declaration;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public AnnotatedType[] getAnnotatedBounds() {
            return null;
        }

        @Override
        public <T extends Annotation> T getAnnotation(Class<T> type) {
            return null;
        }

        @Override
        public Annotation[] getAnnotations() {
            return null;
        }

        @Override
        public Annotation[] getDeclaredAnnotations() {
            return null;
        }
    }

    sealed interface Shape extends Type {}

    record Leaf(Class<?> type) implements Shape {}

    record Listed(Shape element) implements Shape {}

    static String describe(Shape shape) {
        return switch (shape) {
            case Leaf leaf -> leaf.type().getTypeName();
            case Listed listed -> "list of " + describe(listed.element());
        };
    }

    static String kind(Object value) {
        return switch (value) {
            case Class<?> c -> "class " + c.getTypeName();
            case ParameterizedType p -> "parameterized " + p.getRawType().getTypeName();
            case GenericArrayType a -> "array of " + a.getGenericComponentType().getTypeName();
            case TypeVariable<?> v -> "variable " + v.getName();
            case WildcardType w -> "wildcard " + w.getUpperBounds().length;
            case GenericDeclaration d -> "declaration";
            case Type t -> "other type";
            default -> "no type";
        };
    }

    static void tests(Object value) {
        System.out.println((value instanceof Type) + " " + (value instanceof GenericDeclaration)
            + " " + (value instanceof AnnotatedElement) + " " + (value instanceof ParameterizedType)
            + " " + Type.class.isInstance(value));
    }

    static class Nested {}

    public static void main(String[] args) {
        class Local {}
        Object anonymous = new Object() {};
        Runnable lambda = () -> {};

        Class<?>[] classes = {
            int.class, void.class, boolean[].class, String.class, String[][].class, Nested.class,
            Nested[].class, Local.class, Local[][].class, anonymous.getClass(), Map.Entry.class,
        };
        for (Class<?> c : classes) {
            Type type = c;
            System.out.println(type.getTypeName() + " | " + c.getTypeName() + " | " + type);
        }
        Type hidden = lambda.getClass();
        System.out.println(hidden.getTypeName().equals(lambda.getClass().getName()));

        GenericDeclaration declaration = String.class;
        AnnotatedElement element = Integer.class;
        System.out.println(declaration + " " + element);

        Type list = new Parameterized(List.class, String.class);
        Type nested = new Parameterized(Map.class, String.class, new Wildcard(Number.class));
        Declaration owner = new Declaration("Box");
        Type[] types = {
            String.class, list, nested, new ArrayOf(list), new Variable(owner, "T"),
            new Wildcard(int[].class), new Leaf(long.class),
        };
        for (Type type : types) {
            System.out.println(kind(type) + " = " + type.getTypeName());
            tests(type);
        }
        System.out.println(kind(owner) + " " + kind("text") + " " + kind(null == null ? 1 : 2));
        tests(owner);
        tests("text");
        tests(int.class);
        tests(null);
        System.out.println(describe(new Listed(new Listed(new Leaf(String[].class)))));

        Map<Type, String> names = new HashMap<>();
        names.put(String.class, "text");
        names.put(list, "list of text");
        names.put(new ArrayOf(list), "array of lists");
        System.out.println(names.get(String.class) + ", "
            + names.get(new Parameterized(List.class, String.class)) + ", "
            + names.get(new ArrayOf(new Parameterized(List.class, String.class))) + ", "
            + names.get(new Parameterized(List.class, Integer.class)) + ", " + names.size());

        Type asType = String.class;
        System.out.println(asType.equals(String.class) + " " + asType.equals(list) + " "
            + list.equals(asType) + " " + (asType.hashCode() == String.class.hashCode()));

        List<Type> collected = new ArrayList<>(List.of(types));
        System.out.println(collected.indexOf(new Parameterized(List.class, String.class)));
        Object[] stored = new Type[2];
        stored[0] = Object.class;
        stored[1] = list;
        System.out.println(Arrays.toString(stored));
        try {
            stored[0] = "text";
        } catch (ArrayStoreException e) {
            System.out.println(e.getMessage());
        }
        Object[] declarations = new GenericDeclaration[] {owner, Nested.class};
        System.out.println(declarations.length + " " + declarations[1]);
        Object text = "text";
        try {
            Type bad = (Type) text;
            System.out.println(bad);
        } catch (ClassCastException e) {
            System.out.println(e.getMessage());
        }
        Object someClass = Nested.class;
        System.out.println(((Type) someClass).getTypeName());
        System.out.println(Type.class.cast(someClass));
        System.out.println(Type.class.isAssignableFrom(Class.class) + " "
            + GenericDeclaration.class.isAssignableFrom(someClass.getClass()) + " "
            + AnnotatedElement.class.isAssignableFrom(Class.class) + " "
            + Type.class.isAssignableFrom(String.class));
    }
}
