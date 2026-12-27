import java.lang.reflect.Modifier;

public class ReflectModifier {
    public static class Open {}

    private abstract static class Hidden {}

    protected interface Shape {}

    static final class Sealed {}

    enum Colour { RED }

    record Pair(int a, int b) {}

    static void show(int mod) {
        StringBuilder sb = new StringBuilder();
        sb.append(mod).append(" [").append(Modifier.toString(mod)).append("] ");
        boolean[] flags = {
            Modifier.isPublic(mod), Modifier.isPrivate(mod), Modifier.isProtected(mod),
            Modifier.isStatic(mod), Modifier.isFinal(mod), Modifier.isSynchronized(mod),
            Modifier.isVolatile(mod), Modifier.isTransient(mod), Modifier.isNative(mod),
            Modifier.isInterface(mod), Modifier.isAbstract(mod), Modifier.isStrict(mod),
        };
        for (boolean flag : flags) {
            sb.append(flag ? '1' : '0');
        }
        System.out.println(sb);
    }

    public static void main(String[] args) {
        for (int bit = 0; bit < 32; bit++) {
            show(1 << bit);
        }
        show(0);
        show(-1);
        show(Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL);
        show(Modifier.PRIVATE | Modifier.VOLATILE | Modifier.TRANSIENT | Modifier.NATIVE);
        show(Modifier.PROTECTED | Modifier.SYNCHRONIZED | Modifier.STRICT | Modifier.ABSTRACT | Modifier.INTERFACE);
        show(Modifier.classModifiers());
        show(Modifier.interfaceModifiers());
        show(Modifier.constructorModifiers());
        show(Modifier.methodModifiers());
        show(Modifier.fieldModifiers());
        show(Modifier.parameterModifiers());
        Class<?>[] types = {
            ReflectModifier.class, Open.class, Hidden.class, Shape.class, Sealed.class,
            Colour.class, Pair.class, int.class, int[].class, Hidden[].class, void.class,
        };
        for (Class<?> type : types) {
            show(type.getModifiers());
        }
    }
}
