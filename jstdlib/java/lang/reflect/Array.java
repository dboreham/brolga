package java.lang.reflect;

/**
 * Creates and reads arrays of a type that is known only at run time. Every read and write is an
 * ordinary typed array access, so the compiler sees it.
 *
 * <p>The order of the checks and the messages are what the JVM shows (fixture ReflectArray).
 */
public final class Array {
    private static final int MAX_DIMENSIONS = 255;

    private Array() {
    }

    /** A new array of {@code length} elements of a reference type, from the runtime. */
    private static native Object newArray(Class<?> componentType, int length);

    public static Object newInstance(Class<?> componentType, int length)
            throws NegativeArraySizeException {
        componentType.getClass();
        requireLength(length);
        requireType(componentType, 1);
        return allocate(componentType, length);
    }

    public static Object newInstance(Class<?> componentType, int... dimensions)
            throws IllegalArgumentException, NegativeArraySizeException {
        componentType.getClass();
        int count = dimensions.length;
        // More dimensions than a class may have are refused before any length is looked at.
        if (count > MAX_DIMENSIONS) {
            throw new IllegalArgumentException();
        }
        for (int length : dimensions) {
            requireLength(length);
        }
        if (count == 0) {
            throw new IllegalArgumentException();
        }
        requireType(componentType, count);
        // The component type of the array made at each depth.
        Class<?>[] types = new Class<?>[count];
        types[count - 1] = componentType;
        for (int depth = count - 2; depth >= 0; depth--) {
            types[depth] = allocate(types[depth + 1], 0).getClass();
        }
        return fill(types, dimensions, 0);
    }

    private static Object fill(Class<?>[] types, int[] dimensions, int depth) {
        Object array = allocate(types[depth], dimensions[depth]);
        if (depth + 1 < types.length) {
            Object[] outer = (Object[]) array;
            for (int i = 0; i < outer.length; i++) {
                outer[i] = fill(types, dimensions, depth + 1);
            }
        }
        return array;
    }

    private static void requireLength(int length) {
        if (length < 0) {
            throw new NegativeArraySizeException(String.valueOf(length));
        }
    }

    /** Refuses {@code void}, and more dimensions than the class file format can name. */
    private static void requireType(Class<?> componentType, int added) {
        int rank = added;
        for (Class<?> type = componentType.getComponentType(); type != null;
                type = type.getComponentType()) {
            rank++;
        }
        if (componentType == void.class || rank > MAX_DIMENSIONS) {
            throw new IllegalArgumentException();
        }
    }

    private static Object allocate(Class<?> type, int length) {
        if (!type.isPrimitive()) {
            return newArray(type, length);
        }
        if (type == int.class) {
            return new int[length];
        }
        if (type == long.class) {
            return new long[length];
        }
        if (type == double.class) {
            return new double[length];
        }
        if (type == float.class) {
            return new float[length];
        }
        if (type == char.class) {
            return new char[length];
        }
        if (type == byte.class) {
            return new byte[length];
        }
        if (type == short.class) {
            return new short[length];
        }
        return new boolean[length];
    }

    public static int getLength(Object array) throws IllegalArgumentException {
        if (array instanceof Object[] a) {
            return a.length;
        }
        if (array instanceof int[] a) {
            return a.length;
        }
        if (array instanceof long[] a) {
            return a.length;
        }
        if (array instanceof double[] a) {
            return a.length;
        }
        if (array instanceof float[] a) {
            return a.length;
        }
        if (array instanceof char[] a) {
            return a.length;
        }
        if (array instanceof byte[] a) {
            return a.length;
        }
        if (array instanceof short[] a) {
            return a.length;
        }
        if (array instanceof boolean[] a) {
            return a.length;
        }
        array.getClass();
        throw new IllegalArgumentException("Argument is not an array");
    }

    private static void requireIndex(int index, int length) {
        if (index < 0 || index >= length) {
            throw new ArrayIndexOutOfBoundsException();
        }
    }

    /**
     * Why a typed accessor cannot take {@code array}: it is not a primitive array, or else the
     * index is outside it, or else its type does not convert.
     */
    private static IllegalArgumentException refusal(Object array, int index) {
        if (array instanceof Object[]) {
            return new IllegalArgumentException("Argument is not an array of primitive type");
        }
        requireIndex(index, getLength(array));
        return new IllegalArgumentException("argument type mismatch");
    }

    public static Object get(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof Object[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        requireIndex(index, getLength(array));
        if (array instanceof int[] a) {
            return a[index];
        }
        if (array instanceof long[] a) {
            return a[index];
        }
        if (array instanceof double[] a) {
            return a[index];
        }
        if (array instanceof float[] a) {
            return a[index];
        }
        if (array instanceof char[] a) {
            return a[index];
        }
        if (array instanceof byte[] a) {
            return a[index];
        }
        if (array instanceof short[] a) {
            return a[index];
        }
        boolean[] a = (boolean[]) array;
        return a[index];
    }

    // Each typed accessor takes the arrays whose elements convert to or from its type by identity
    // or by a widening primitive conversion (JLS 5.1.2).

    public static boolean getBoolean(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof boolean[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static byte getByte(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static char getChar(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static short getShort(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static int getInt(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof int[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static long getLong(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof long[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof int[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static float getFloat(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof float[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof long[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof int[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static double getDouble(Object array, int index)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof double[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof float[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof long[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof int[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            return a[index];
        }
        throw refusal(array, index);
    }

    public static void set(Object array, int index, Object value)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof Object[] a) {
            requireIndex(index, a.length);
            try {
                a[index] = value;
            } catch (ArrayStoreException e) {
                throw new IllegalArgumentException("array element type mismatch");
            }
            return;
        }
        int length = getLength(array);
        // A null value is refused before the index is looked at.
        if (value == null) {
            throw new IllegalArgumentException();
        }
        if (value instanceof Integer v) {
            setInt(array, index, v);
        } else if (value instanceof Long v) {
            setLong(array, index, v);
        } else if (value instanceof Double v) {
            setDouble(array, index, v);
        } else if (value instanceof Float v) {
            setFloat(array, index, v);
        } else if (value instanceof Character v) {
            setChar(array, index, v);
        } else if (value instanceof Byte v) {
            setByte(array, index, v);
        } else if (value instanceof Short v) {
            setShort(array, index, v);
        } else if (value instanceof Boolean v) {
            setBoolean(array, index, v);
        } else {
            requireIndex(index, length);
            throw new IllegalArgumentException("argument type mismatch");
        }
    }

    public static void setBoolean(Object array, int index, boolean z)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof boolean[] a) {
            requireIndex(index, a.length);
            a[index] = z;
            return;
        }
        throw refusal(array, index);
    }

    public static void setByte(Object array, int index, byte b)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof byte[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else if (array instanceof short[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else if (array instanceof int[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else if (array instanceof long[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = b;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setChar(Object array, int index, char c)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof char[] a) {
            requireIndex(index, a.length);
            a[index] = c;
        } else if (array instanceof int[] a) {
            requireIndex(index, a.length);
            a[index] = c;
        } else if (array instanceof long[] a) {
            requireIndex(index, a.length);
            a[index] = c;
        } else if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = c;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = c;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setShort(Object array, int index, short s)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof short[] a) {
            requireIndex(index, a.length);
            a[index] = s;
        } else if (array instanceof int[] a) {
            requireIndex(index, a.length);
            a[index] = s;
        } else if (array instanceof long[] a) {
            requireIndex(index, a.length);
            a[index] = s;
        } else if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = s;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = s;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setInt(Object array, int index, int i)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof int[] a) {
            requireIndex(index, a.length);
            a[index] = i;
        } else if (array instanceof long[] a) {
            requireIndex(index, a.length);
            a[index] = i;
        } else if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = i;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = i;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setLong(Object array, int index, long l)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof long[] a) {
            requireIndex(index, a.length);
            a[index] = l;
        } else if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = l;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = l;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setFloat(Object array, int index, float f)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof float[] a) {
            requireIndex(index, a.length);
            a[index] = f;
        } else if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = f;
        } else {
            throw refusal(array, index);
        }
    }

    public static void setDouble(Object array, int index, double d)
            throws IllegalArgumentException, ArrayIndexOutOfBoundsException {
        if (array instanceof double[] a) {
            requireIndex(index, a.length);
            a[index] = d;
            return;
        }
        throw refusal(array, index);
    }
}
