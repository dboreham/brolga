import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Type references and generic supertypes, as injection and JSON libraries use them. */
public class TypeReference {
    /** Names a type by the argument its anonymous subclass gives. */
    static abstract class TypeRef<T> {
        final Type type;

        TypeRef() {
            Type superclass = getClass().getGenericSuperclass();
            if (!(superclass instanceof ParameterizedType parameterized)) {
                throw new IllegalStateException("a TypeRef needs its type argument");
            }
            type = parameterized.getActualTypeArguments()[0];
        }
    }

    interface Handler<E> {}
    interface Command {}
    static class Start implements Command {}
    static class Stop implements Command {}
    static class StartHandler implements Handler<Start> {}
    static abstract class Base<E> implements Handler<E> {}
    static class StopHandler extends Base<Stop> {}
    static class RawHandler extends Base {}

    /** The argument that {@code type} gives {@code Handler}, found through its supertypes. */
    static Type handled(Class<?> type, Map<TypeVariable<?>, Type> bound) {
        for (Type implemented : type.getGenericInterfaces()) {
            if (implemented instanceof ParameterizedType p && p.getRawType() == Handler.class) {
                Type argument = p.getActualTypeArguments()[0];
                return bound.getOrDefault(argument, argument);
            }
        }
        Type superclass = type.getGenericSuperclass();
        if (superclass instanceof ParameterizedType p) {
            Class<?> raw = (Class<?>) p.getRawType();
            Map<TypeVariable<?>, Type> inner = new HashMap<>();
            TypeVariable<?>[] variables = raw.getTypeParameters();
            for (int i = 0; i < variables.length; i++) {
                inner.put(variables[i], p.getActualTypeArguments()[i]);
            }
            return handled(raw, inner);
        }
        return superclass == null ? null : handled((Class<?>) superclass, Map.of());
    }

    public static void main(String[] args) {
        Map<Type, String> beans = new HashMap<>();
        beans.put(new TypeRef<List<String>>() {}.type, "names");
        beans.put(new TypeRef<Map<String, List<Integer>>>() {}.type, "index");
        beans.put(new TypeRef<String[]>() {}.type, "array");
        System.out.println(beans.get(new TypeRef<List<String>>() {}.type));
        System.out.println(beans.get(new TypeRef<Map<String, List<Integer>>>() {}.type));
        System.out.println(beans.get(new TypeRef<String[]>() {}.type));
        System.out.println(beans.get(new TypeRef<List<Integer>>() {}.type));
        System.out.println(new TypeRef<List<? extends Command>[]>() {}.type.getTypeName());

        Object[] handlers = {new StartHandler(), new StopHandler(), new RawHandler()};
        for (Object handler : handlers) {
            Type type = handled(handler.getClass(), Map.of());
            System.out.println(handler.getClass().getSimpleName() + " " + type.getTypeName());
        }
    }
}
