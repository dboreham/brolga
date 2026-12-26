import java.io.Serializable;
import java.util.Arrays;

/** Tests against arrays of the eight primitive types, and the primitive class literals. */
public class PrimitiveArrayTests {
    static final Class<?> IN_INIT;
    static final boolean INIT_FITS;

    static {
        IN_INIT = float.class;
        Object made = new float[1];
        INIT_FITS = made instanceof float[] && made.getClass().getComponentType() == float.class;
    }

    // One test of each form per type. A wrong yes would let the cast's caller read the array
    // as the wrong type.
    static String instanceofAll(Object o) {
        StringBuilder out = new StringBuilder();
        out.append(o instanceof boolean[] ? 'Z' : '.');
        out.append(o instanceof byte[] ? 'B' : '.');
        out.append(o instanceof char[] ? 'C' : '.');
        out.append(o instanceof short[] ? 'S' : '.');
        out.append(o instanceof int[] ? 'I' : '.');
        out.append(o instanceof long[] ? 'J' : '.');
        out.append(o instanceof float[] ? 'F' : '.');
        out.append(o instanceof double[] ? 'D' : '.');
        out.append(o instanceof Object[] ? 'O' : '.');
        out.append(o instanceof int[][] ? '2' : '.');
        return out.toString();
    }

    static String fromCloneable(Cloneable c) {
        return (c instanceof byte[] b ? "B" + b.length : ".")
                + (c instanceof int[] i ? "I" + i.length : ".");
    }

    static String fromSerializable(Serializable s) {
        return (s instanceof char[] c ? "C" + c.length : ".")
                + (s instanceof double[] d ? "D" + d.length : ".");
    }

    static String castResult(Object o, int to) {
        try {
            Object cast = switch (to) {
                case 0 -> (boolean[]) o;
                case 1 -> (byte[]) o;
                case 2 -> (char[]) o;
                case 3 -> (short[]) o;
                case 4 -> (int[]) o;
                case 5 -> (long[]) o;
                case 6 -> (float[]) o;
                case 7 -> (double[]) o;
                case 8 -> (Object[]) o;
                default -> (int[][]) o;
            };
            return cast == null ? "null" : "ok";
        } catch (ClassCastException e) {
            return e.getMessage();
        }
    }

    static String castFromInterfaces(Cloneable c, Serializable s) {
        String out = "";
        try {
            short[] shorts = (short[]) c;
            out += shorts == null ? "null" : "" + shorts.length;
        } catch (ClassCastException e) {
            out += e.getMessage();
        }
        try {
            long[] longs = (long[]) s;
            out += longs == null ? " null" : " " + longs.length;
        } catch (ClassCastException e) {
            out += " " + e.getMessage();
        }
        return out;
    }

    static String pattern(Object o) {
        return switch (o) {
            case null -> "null";
            case boolean[] a -> "boolean " + a.length;
            case byte[] a -> "byte " + a.length;
            case char[] a -> "char " + a.length;
            case short[] a -> "short " + a.length;
            case int[] a -> "int " + a.length;
            case long[] a -> "long " + a.length;
            case float[] a -> "float " + a.length;
            case double[] a -> "double " + a.length;
            case int[][] a -> "int2 " + a.length;
            case Object[] a -> "object " + a.length;
            default -> "other";
        };
    }

    static String classTests(Object o, Class<?>[] types) {
        StringBuilder out = new StringBuilder();
        for (Class<?> type : types) {
            out.append(type.isInstance(o) ? '1' : '0');
            out.append(o != null && o.getClass() == type ? '1' : '0');
            out.append(' ');
        }
        out.append(o != null && o.getClass() == boolean[].class ? 'Z' : '.');
        out.append(o != null && o.getClass() == byte[].class ? 'B' : '.');
        out.append(o != null && o.getClass() == char[].class ? 'C' : '.');
        out.append(o != null && o.getClass() == short[].class ? 'S' : '.');
        out.append(o != null && o.getClass() == int[].class ? 'I' : '.');
        out.append(o != null && o.getClass() == long[].class ? 'J' : '.');
        out.append(o != null && o.getClass() == float[].class ? 'F' : '.');
        out.append(o != null && o.getClass() == double[].class ? 'D' : '.');
        return out.toString();
    }

    static String store(Object[] into, Object value) {
        try {
            into[0] = value;
            return "stored";
        } catch (ArrayStoreException e) {
            return "ASE " + e.getMessage();
        }
    }

    static Class<?> literal(int i) {
        return switch (i) {
            case 0 -> boolean.class;
            case 1 -> byte.class;
            case 2 -> char.class;
            case 3 -> short.class;
            case 4 -> int.class;
            case 5 -> long.class;
            case 6 -> float.class;
            case 7 -> double.class;
            default -> void.class;
        };
    }

    public static void main(String[] args) {
        Object[] values = {
            null,
            new boolean[1], new byte[2], new char[3], new short[4],
            new int[5], new long[6], new float[7], new double[8],
            new Object[9], new int[2][3], new String[1], "text", new Object(),
            // Arrays the program's own `new` expressions do not make.
            new byte[3].clone(), Arrays.copyOf(new int[1], 4), new float[2][3][1],
            new char[2][2][0], new long[2][2][0],
        };
        Class<?>[] types = {
            boolean[].class, byte[].class, char[].class, short[].class, int[].class,
            long[].class, float[].class, double[].class, Object[].class, int[][].class,
            Cloneable.class, Serializable.class,
        };
        for (Object o : values) {
            String name = o == null ? "null" : o.getClass().getName();
            System.out.println(name + " " + instanceofAll(o) + " | " + pattern(o));
            System.out.println("  " + classTests(o, types));
            if (o == null || o instanceof Cloneable) {
                Cloneable c = (Cloneable) o;
                Serializable s = (Serializable) o;
                System.out.println("  " + fromCloneable(c) + " " + fromSerializable(s));
                System.out.println("  " + castFromInterfaces(c, s));
            }
            for (int to = 0; to < 10; to++) {
                System.out.println("  " + to + " " + castResult(o, to));
            }
        }

        Object[][] targets = {
            new boolean[1][], new byte[1][], new char[1][], new short[1][], new int[1][],
            new long[1][], new float[1][], new double[1][], new int[1][][],
        };
        for (Object[] into : targets) {
            for (Object value : values) {
                System.out.println(into.getClass().getName() + " " + store(into, value));
            }
        }

        for (int round = 0; round < 3; round++) {
            for (int i = 0; i <= 8; i++) {
                Class<?> type = literal(i);
                System.out.println(type + " " + (type == literal(i)) + " " + type.isPrimitive()
                        + " " + type.isInstance(values[5]));
            }
            System.gc();
        }
        System.out.println(int.class == Integer.TYPE);
        System.out.println(float.class == values[7].getClass().getComponentType());
        System.out.println(IN_INIT == float.class);
        System.out.println(INIT_FITS);
    }
}
