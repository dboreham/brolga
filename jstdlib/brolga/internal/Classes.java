package brolga.internal;

/**
 * The static methods that implement {@code Class.getSimpleName} and
 * {@code Class.getCanonicalName}. A program carries each class's declared names only when it
 * compiles one of them.
 */
public final class Classes {
    private Classes() {
    }

    /** The simple name of a class that is not an array: its declared name, empty if anonymous. */
    private static native String declaredSimpleName(Class<?> cls);

    private static native String nameOfClassOf(Object object);

    /** The canonical name of a class that is not an array, or null if it has none. */
    private static native String declaredCanonicalName(Class<?> cls);

    /**
     * {@code object.getClass().getSimpleName()}, for the message of an exception. A program that
     * compiles this and neither method below carries no declared names, only how long each
     * nested class's simple name is, which takes no space. Codegen looks for this method, which
     * is why the native behind it is not called directly.
     */
    public static String simpleNameOf(Object object) {
        return nameOfClassOf(object);
    }

    /** {@code cls.getSimpleName()}: an array's is its element's followed by {@code []} per rank. */
    public static String getSimpleName(Class<?> cls) {
        Class<?> element = cls;
        int rank = 0;
        for (Class<?> next = element.getComponentType(); next != null;
                next = element.getComponentType()) {
            element = next;
            rank++;
        }
        return withRank(declaredSimpleName(element), rank);
    }

    /** {@code cls.getCanonicalName()}: null when the class or its element class has none. */
    public static String getCanonicalName(Class<?> cls) {
        Class<?> element = cls;
        int rank = 0;
        for (Class<?> next = element.getComponentType(); next != null;
                next = element.getComponentType()) {
            element = next;
            rank++;
        }
        String canonical = declaredCanonicalName(element);
        return canonical == null ? null : withRank(canonical, rank);
    }

    private static String withRank(String name, int rank) {
        if (rank == 0) {
            return name;
        }
        StringBuilder text = new StringBuilder(name);
        for (int i = 0; i < rank; i++) {
            text.append("[]");
        }
        return text.toString();
    }
}
