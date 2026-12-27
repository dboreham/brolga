import java.util.Arrays;
import java.util.function.IntSupplier;

/**
 * Arrays.copyOf and copyOfRange, every element type, T[] and the overload with a Class, of a null
 * array and of an array of one element, over ranges that are good, reversed, outside the array and
 * too long for the heap.
 */
public class ArrayCopyOfNull {
    static void copy(String name, IntSupplier call) {
        String result;
        try {
            result = "length " + call.getAsInt();
        } catch (NullPointerException e) {
            result = "NPE";
        } catch (IllegalArgumentException | NegativeArraySizeException | ArrayIndexOutOfBoundsException e) {
            result = e.getClass().getName();
        } catch (OutOfMemoryError e) {
            result = "OOM";
        }
        System.out.println(name + " " + result);
    }

    static void present(int from, int to) {
        copy("boolean array", () -> Arrays.copyOfRange(new boolean[1], from, to).length);
        copy("byte array", () -> Arrays.copyOfRange(new byte[1], from, to).length);
        copy("char array", () -> Arrays.copyOfRange(new char[1], from, to).length);
        copy("short array", () -> Arrays.copyOfRange(new short[1], from, to).length);
        copy("int array", () -> Arrays.copyOfRange(new int[1], from, to).length);
        copy("long array", () -> Arrays.copyOfRange(new long[1], from, to).length);
        copy("float array", () -> Arrays.copyOfRange(new float[1], from, to).length);
        copy("double array", () -> Arrays.copyOfRange(new double[1], from, to).length);
        copy("Object array", () -> Arrays.copyOfRange(new String[1], from, to).length);
        copy("Class array", () -> Arrays.copyOfRange(new String[1], from, to, Object[].class).length);
    }

    public static void main(String[] args) {
        for (int to : new int[] {-1, 0, 5, Integer.MAX_VALUE}) {
            System.out.println("to " + to);
            copy("boolean", () -> Arrays.copyOfRange((boolean[]) null, 0, to).length);
            copy("byte", () -> Arrays.copyOfRange((byte[]) null, 0, to).length);
            copy("char", () -> Arrays.copyOfRange((char[]) null, 0, to).length);
            copy("short", () -> Arrays.copyOfRange((short[]) null, 0, to).length);
            copy("int", () -> Arrays.copyOfRange((int[]) null, 0, to).length);
            copy("long", () -> Arrays.copyOfRange((long[]) null, 0, to).length);
            copy("float", () -> Arrays.copyOfRange((float[]) null, 0, to).length);
            copy("double", () -> Arrays.copyOfRange((double[]) null, 0, to).length);
            copy("Object", () -> Arrays.copyOfRange((String[]) null, 0, to).length);
            copy("boolean copyOf", () -> Arrays.copyOf((boolean[]) null, to).length);
            copy("byte copyOf", () -> Arrays.copyOf((byte[]) null, to).length);
            copy("char copyOf", () -> Arrays.copyOf((char[]) null, to).length);
            copy("short copyOf", () -> Arrays.copyOf((short[]) null, to).length);
            copy("int copyOf", () -> Arrays.copyOf((int[]) null, to).length);
            copy("long copyOf", () -> Arrays.copyOf((long[]) null, to).length);
            copy("float copyOf", () -> Arrays.copyOf((float[]) null, to).length);
            copy("double copyOf", () -> Arrays.copyOf((double[]) null, to).length);
            copy("Object copyOf", () -> Arrays.copyOf((String[]) null, to).length);
        }
        int[][] reversed = {{1, 0}, {3, 1}, {-1, -2}};
        for (int[] range : reversed) {
            copy("reversed null", () -> Arrays.copyOfRange((int[]) null, range[0], range[1]).length);
            copy("reversed", () -> Arrays.copyOfRange(new int[1], range[0], range[1]).length);
        }
        // Every element type, with the ranges where neither side allocates before it looks at the array.
        int max = Integer.MAX_VALUE;
        int min = Integer.MIN_VALUE;
        int[][] ranges = {{0, 0}, {1, 1}, {1, 2}, {2, 1}, {1, 0}, {0, -1}, {0, max}, {-1, 5}, {-1, -2},
            {-1, max}, {max, max}, {max, min}, {min, 0}, {min, max}, {-1, min}, {0, 64}, {0, 1000},
            {1, 64}, {1, 1000}, {-1, 1000}, {2, 1000}, {1, max}, {-1, max - 1}, {0, min}};
        for (int[] range : ranges) {
            int from = range[0];
            int to = range[1];
            System.out.println(from + " " + to);
            copy("boolean", () -> Arrays.copyOfRange((boolean[]) null, from, to).length);
            copy("byte", () -> Arrays.copyOfRange((byte[]) null, from, to).length);
            copy("char", () -> Arrays.copyOfRange((char[]) null, from, to).length);
            copy("short", () -> Arrays.copyOfRange((short[]) null, from, to).length);
            copy("int", () -> Arrays.copyOfRange((int[]) null, from, to).length);
            copy("long", () -> Arrays.copyOfRange((long[]) null, from, to).length);
            copy("float", () -> Arrays.copyOfRange((float[]) null, from, to).length);
            copy("double", () -> Arrays.copyOfRange((double[]) null, from, to).length);
            copy("Object", () -> Arrays.copyOfRange((String[]) null, from, to).length);
            copy("Class", () -> Arrays.copyOfRange((String[]) null, from, to, Object[].class).length);
            present(from, to);
        }
        for (int n : new int[] {min, -1, 0, 1, 64, 1000, max}) {
            System.out.println("length " + n);
            copy("Class copyOf null", () -> Arrays.copyOf((String[]) null, n, Object[].class).length);
            copy("boolean copyOf", () -> Arrays.copyOf(new boolean[1], n).length);
            copy("byte copyOf", () -> Arrays.copyOf(new byte[1], n).length);
            copy("char copyOf", () -> Arrays.copyOf(new char[1], n).length);
            copy("short copyOf", () -> Arrays.copyOf(new short[1], n).length);
            copy("int copyOf", () -> Arrays.copyOf(new int[1], n).length);
            copy("long copyOf", () -> Arrays.copyOf(new long[1], n).length);
            copy("float copyOf", () -> Arrays.copyOf(new float[1], n).length);
            copy("double copyOf", () -> Arrays.copyOf(new double[1], n).length);
            copy("Object copyOf", () -> Arrays.copyOf(new String[1], n).length);
            copy("Class copyOf", () -> Arrays.copyOf(new String[1], n, Object[].class).length);
        }
        copy("null from 1", () -> Arrays.copyOfRange((int[]) null, 1, 2).length);
        copy("from 1", () -> Arrays.copyOfRange(new int[1], 1, 2).length);
    }
}
