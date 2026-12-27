package java.lang;

import java.lang.constant.Constable;

public abstract class Enum<E extends Enum<E>> implements Constable, Comparable<E>, java.io.Serializable {
    private final String name;
    private final int ordinal;

    protected Enum(String name, int ordinal) {
        this.name = name;
        this.ordinal = ordinal;
    }

    public final String name() {
        return name;
    }

    public final int ordinal() {
        return ordinal;
    }

    /** The enum class, which is the superclass of a constant that has its own class body. */
    @SuppressWarnings("unchecked")
    public final Class<E> getDeclaringClass() {
        Class<?> type = getClass();
        while (type.getSuperclass() != Enum.class) {
            type = type.getSuperclass();
        }
        return (Class<E>) type;
    }

    @Override
    public String toString() {
        return name;
    }

    @Override
    public final boolean equals(Object other) {
        return this == other;
    }

    @Override
    public final int hashCode() {
        return super.hashCode();
    }

    @Override
    public final int compareTo(E o) {
        if (getClass() != o.getClass() && getDeclaringClass() != o.getDeclaringClass()) {
            throw new ClassCastException();
        }
        return this.ordinal - o.ordinal();
    }

    public static <T extends Enum<T>> T valueOf(Class<T> enumClass, String name) {
        if (name == null) {
            throw new NullPointerException("Name is null");
        }
        T[] constants = enumClass.getEnumConstants();
        // Null for a class that is not an enum, and for an enum whose constants are not
        // assigned yet, as inside its own constructor.
        if (constants == null) {
            throw new IllegalArgumentException(enumClass.getName() + " is not an enum class");
        }
        for (int i = 0; i < constants.length; i++) {
            if (constants[i].name().equals(name)) {
                return constants[i];
            }
        }
        // The canonical name, which is null for a local enum.
        throw new IllegalArgumentException(
                "No enum constant " + enumClass.getCanonicalName() + "." + name);
    }
}
