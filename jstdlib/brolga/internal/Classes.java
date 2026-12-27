package brolga.internal;

import java.lang.invoke.TypeDescriptor;
import java.lang.constant.Constable;
import java.io.Serializable;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Type;

/**
 * The static methods that implement members of {@code Class}. A program carries each class's
 * declared names only when it compiles {@code getSimpleName} or {@code getCanonicalName}.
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
        requireOuter(element, false);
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
        requireOuter(element, true);
        String canonical = declaredCanonicalName(element);
        return canonical == null ? null : withRank(canonical, rank);
    }

    /** {@code cls.getTypeName()}: its name, but an array's as its element's and {@code []} per rank. */
    public static String getTypeName(Class<?> cls) {
        Class<?> element = cls;
        int rank = 0;
        for (Class<?> next = element.getComponentType(); next != null;
                next = element.getComponentType()) {
            element = next;
            rank++;
        }
        return withRank(element.getName(), rank);
    }

    // The flags getModifiers reports beside the ones Modifier names (JVMS 4.1, fixture ClassKinds).
    private static final int ACC_FINAL = 0x0010;
    private static final int ACC_SYNTHETIC = 0x1000;
    private static final int ACC_ANNOTATION = 0x2000;
    private static final int ACC_ENUM = 0x4000;

    // The values jrt_class_nesting returns.
    private static final int MEMBER = 1;
    private static final int LOCAL = 2;
    private static final int ANONYMOUS = 3;

    private static native int nesting(Class<?> cls);

    private static native Class<?> enclosing(Class<?> cls);

    // The values jrt_class_outer_fault returns.
    private static final int NO_FAULT = 0;
    private static final int MISSING = 1;
    private static final int INACCESSIBLE = 3;

    private static native int outerFault(Class<?> cls, boolean canonical);

    private static native String outerFaultText(Class<?> cls, boolean canonical);

    /**
     * Throws what the JVM throws for a nesting question about a class whose enclosing class it
     * cannot load (fixtures MissingOuter and UnloadableOuter).
     */
    private static void requireOuter(Class<?> cls, boolean canonical) {
        int fault = outerFault(cls, canonical);
        if (fault == NO_FAULT) {
            return;
        }
        String text = outerFaultText(cls, canonical);
        if (fault == INACCESSIBLE) {
            throw new IllegalAccessError(text);
        }
        if (fault != MISSING) {
            throw new IncompatibleClassChangeError(text);
        }
        NoClassDefFoundError error = new NoClassDefFoundError(text);
        error.initCause(new ClassNotFoundException(text.replace('/', '.')));
        throw error;
    }

    private static native int interfaceCount(Class<?> cls);

    private static native Class<?> interfaceAt(Class<?> cls, int index);

    /** {@code cls.isEnum()}: a constant's class body has the flag's enum as its superclass. */
    public static boolean isEnum(Class<?> cls) {
        return (cls.getModifiers() & ACC_ENUM) != 0 && cls.getSuperclass() == Enum.class;
    }

    /** {@code cls.isRecord()}: a final class whose direct superclass is Record. */
    public static boolean isRecord(Class<?> cls) {
        return (cls.getModifiers() & ACC_FINAL) != 0 && cls.getSuperclass() == Record.class;
    }

    public static boolean isAnnotation(Class<?> cls) {
        return (cls.getModifiers() & ACC_ANNOTATION) != 0;
    }

    public static boolean isSynthetic(Class<?> cls) {
        return (cls.getModifiers() & ACC_SYNTHETIC) != 0;
    }

    /**
     * {@code cls.getPackageName()}. A nested class is in the package of the class around it, so
     * the binary name gives it; an array answers for its element and a primitive is in java.lang.
     */
    public static String getPackageName(Class<?> cls) {
        Class<?> element = cls;
        for (Class<?> next = element.getComponentType(); next != null;
                next = element.getComponentType()) {
            element = next;
        }
        if (element.isPrimitive()) {
            return "java.lang";
        }
        String name = element.getName();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(0, dot);
    }

    /** {@code cls.asSubclass(other)}. The message is what a probe prints: the class's text. */
    public static Class<?> asSubclass(Class<?> cls, Class<?> other) {
        if (other.isAssignableFrom(cls)) {
            return cls;
        }
        throw new ClassCastException(cls.toString());
    }

    /** {@code cls.getInterfaces()}: a new array at each call, in declaration order. */
    public static Class<?>[] getInterfaces(Class<?> cls) {
        if (cls.isArray()) {
            return new Class<?>[] {Cloneable.class, Serializable.class};
        }
        if (cls == Class.class) {
            // The runtime holds Class's own record. The order is the JVM's (fixture ClassKinds).
            return new Class<?>[] {Serializable.class, GenericDeclaration.class, Type.class,
                    AnnotatedElement.class, TypeDescriptor.OfField.class, Constable.class};
        }
        Class<?>[] interfaces = new Class<?>[interfaceCount(cls)];
        for (int i = 0; i < interfaces.length; i++) {
            interfaces[i] = interfaceAt(cls, i);
        }
        return interfaces;
    }

    public static Class<?> getEnclosingClass(Class<?> cls) {
        requireOuter(cls, false);
        return enclosing(cls);
    }

    /** {@code cls.getDeclaringClass()}: the enclosing class of a member class alone. */
    public static Class<?> getDeclaringClass(Class<?> cls) {
        requireOuter(cls, false);
        return nesting(cls) == MEMBER ? enclosing(cls) : null;
    }

    public static boolean isMemberClass(Class<?> cls) {
        requireOuter(cls, false);
        return nesting(cls) == MEMBER;
    }

    public static boolean isLocalClass(Class<?> cls) {
        return isNested(cls, LOCAL);
    }

    public static boolean isAnonymousClass(Class<?> cls) {
        return isNested(cls, ANONYMOUS);
    }

    /** A member class is neither kind whether or not its outer class can be loaded. */
    private static boolean isNested(Class<?> cls, int kind) {
        int declared = nesting(cls);
        if (declared != MEMBER) {
            requireOuter(cls, false);
        }
        return declared == kind;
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
