/*
 *  Copyright 2013 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TArrays to java.util.Arrays,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.BinaryOperator;
import java.util.function.DoubleBinaryOperator;
import java.util.function.IntBinaryOperator;
import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.LongBinaryOperator;
import java.util.function.Predicate;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

public final class Arrays {
    private Arrays() {
    }

    public static char[] copyOf(char[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Character.BYTES) {
            return copyElements(array, 0, length);
        }
        char[] result = new char[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static byte[] copyOf(byte[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES) {
            return copyElements(array, 0, length);
        }
        byte[] result = new byte[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static short[] copyOf(short[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Short.BYTES) {
            return copyElements(array, 0, length);
        }
        short[] result = new short[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static int[] copyOf(int[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Integer.BYTES) {
            return copyElements(array, 0, length);
        }
        int[] result = new int[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static long[] copyOf(long[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Long.BYTES) {
            return copyElements(array, 0, length);
        }
        long[] result = new long[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static float[] copyOf(float[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Float.BYTES) {
            return copyElements(array, 0, length);
        }
        float[] result = new float[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static double[] copyOf(double[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES / Double.BYTES) {
            return copyElements(array, 0, length);
        }
        double[] result = new double[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    public static boolean[] copyOf(boolean[] array, int length) {
        // Read first: a null array is reported before a bad length, as on the JVM (FreshCopies).
        int available = array.length;
        if (length >= RUNTIME_COPY_BYTES) {
            return copyElements(array, 0, length);
        }
        boolean[] result = new boolean[length];
        System.arraycopy(array, 0, result, 0, Math.min(length, available));
        return result;
    }

    @SuppressWarnings("unchecked")
    public static <T> T[] copyOf(T[] original, int newLength) {
        if (original != null && newLength >= 0) {
            return (T[]) copyElements((Object[]) original, 0, newLength);
        }
        return copyOf(original, newLength, (Class<? extends T[]>) original.getClass());
    }

    @SuppressWarnings("unchecked")
    public static <T, U> T[] copyOf(U[] original, int newLength, Class<? extends T[]> cls) {
        T[] copy = (T[]) newArray(cls, newLength);
        System.arraycopy(original, 0, copy, 0, Math.min(newLength, original.length));
        return copy;
    }

    public static boolean[] copyOfRange(boolean[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES) {
            return longCopyOfRange(array, from, length);
        }
        boolean[] copy = new boolean[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static boolean[] longCopyOfRange(boolean[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        boolean[] copy = new boolean[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static byte[] copyOfRange(byte[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES) {
            return longCopyOfRange(array, from, length);
        }
        byte[] copy = new byte[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static byte[] longCopyOfRange(byte[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        byte[] copy = new byte[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static char[] copyOfRange(char[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Character.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        char[] copy = new char[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static char[] longCopyOfRange(char[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        char[] copy = new char[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static short[] copyOfRange(short[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Short.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        short[] copy = new short[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static short[] longCopyOfRange(short[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        short[] copy = new short[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static int[] copyOfRange(int[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Integer.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        int[] copy = new int[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static int[] longCopyOfRange(int[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        int[] copy = new int[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static long[] copyOfRange(long[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Long.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        long[] copy = new long[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static long[] longCopyOfRange(long[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        long[] copy = new long[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static float[] copyOfRange(float[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Float.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        float[] copy = new float[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static float[] longCopyOfRange(float[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        float[] copy = new float[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    public static double[] copyOfRange(double[] array, int from, int to) {
        int length = checkCopyOfRange(array, from, to);
        if (length >= RUNTIME_COPY_BYTES / Double.BYTES) {
            return longCopyOfRange(array, from, length);
        }
        double[] copy = new double[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    // Apart from copyOfRange, so that the method stays small enough to be inlined.
    private static double[] longCopyOfRange(double[] array, int from, int length) {
        if (array != null && from >= 0 && from <= array.length) {
            return copyElements(array, from, length);
        }
        double[] copy = new double[length];
        System.arraycopy(array, from, copy, 0, Math.min(length, array.length - from));
        return copy;
    }

    @SuppressWarnings("unchecked")
    public static <T> T[] copyOfRange(T[] original, int from, int to) {
        if (original != null && from >= 0 && from <= original.length && to >= from) {
            return (T[]) copyElements((Object[]) original, from, to - from);
        }
        return copyOfRange(original, from, to, (Class<? extends T[]>) original.getClass());
    }

    @SuppressWarnings("unchecked")
    public static <T, U> T[] copyOfRange(U[] original, int from, int to, Class<? extends T[]> newType) {
        int length = checkCopyOfRange(from, to);
        T[] copy = (T[]) newArray(newType, length);
        System.arraycopy(original, from, copy, 0, Math.min(length, original.length - from));
        return copy;
    }

    // Copies of primitive elements this long or longer are made by the runtime, which does not
    // zero them first. Shorter ones are quicker to allocate and copy in compiled code.
    private static final int RUNTIME_COPY_BYTES = 64;

    // A new array of the given one's class: its elements from from on, as many as there are up to
    // length, and the default value after them. The runtime fills it before anything can see it.
    // The callers check that from is within the array and that length is not negative.
    private static native char[] copyElements(char[] array, int from, int length);

    private static native byte[] copyElements(byte[] array, int from, int length);

    private static native short[] copyElements(short[] array, int from, int length);

    private static native int[] copyElements(int[] array, int from, int length);

    private static native long[] copyElements(long[] array, int from, int length);

    private static native float[] copyElements(float[] array, int from, int length);

    private static native double[] copyElements(double[] array, int from, int length);

    private static native boolean[] copyElements(boolean[] array, int from, int length);

    private static native Object[] copyElements(Object[] array, int from, int length);

    /**
     * The length of the copy {@code copyOfRange} makes. The JVM refuses a range as reversed when this number is
     * negative, also when it has only wrapped around, and leaves every other bad range to the copy.
     */
    private static int checkCopyOfRange(int from, int to) {
        int length = to - from;
        if (length < 0) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        return length;
    }

    // Of a primitive array: the JVM reports a null one before it looks at a range that starts at 0
    // (fixture ArrayCopyOfNull).
    private static int checkCopyOfRange(Object array, int from, int to) {
        if (from == 0 && array == null) {
            throw new NullPointerException();
        }
        return checkCopyOfRange(from, to);
    }

    /** Checks the requested half-open range before an array operation. */
    private static void checkArrayRange(int length, int fromIndex, int toIndex) {
        if (fromIndex < 0 || fromIndex > toIndex || toIndex > length) {
            throw arrayRangeError(fromIndex, toIndex);
        }
    }

    // What to throw for a range that checkArrayRange refuses. A reversed range is reported first.
    private static RuntimeException arrayRangeError(int fromIndex, int toIndex) {
        if (fromIndex > toIndex) {
            return new IllegalArgumentException("fromIndex(" + fromIndex + ") > toIndex(" + toIndex + ")");
        }
        return new ArrayIndexOutOfBoundsException(fromIndex < 0 ? fromIndex : toIndex);
    }

    // The range forms of compare name the null array, and brolgac composes no message of its own.
    // A bad range of a is reported before a null b, as on the JVM.
    private static NullPointerException nullArrayError(int aLength, int aFromIndex, int aToIndex) {
        String name = "a";
        if (aLength >= 0) {
            checkArrayRange(aLength, aFromIndex, aToIndex);
            name = "b";
        }
        return new NullPointerException("Cannot read the array length because \"" + name + "\" is null");
    }

    // A stream words a reversed range as its spliterator's origin and fence.
    private static void checkStreamRange(int length, int origin, int fence) {
        if (origin > fence) {
            throw new ArrayIndexOutOfBoundsException("origin(" + origin + ") > fence(" + fence + ")");
        }
        checkArrayRange(length, origin, fence);
    }

    public static String toString(Object[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(boolean[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(byte[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(short[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(char[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(int[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(long[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(float[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    public static String toString(double[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < a.length; ++i) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    // A longer primitive fill is one runtime call, which stores several elements at a time.
    private static final int LOOP_FILL = 8;

    private static native void fillElements(Object array, int fromIndex, int toIndex, long bits);

    public static void fill(long[] a, int fromIndex, int toIndex, long val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(long[] a, long val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(int[] a, int fromIndex, int toIndex, int val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(int[] a, int val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(short[] a, int fromIndex, int toIndex, short val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(short[] a, short val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(char[] a, int fromIndex, int toIndex, char val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(char[] a, char val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(byte[] a, int fromIndex, int toIndex, byte val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(byte[] a, byte val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(boolean[] a, int fromIndex, int toIndex, boolean val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, val ? 1 : 0);
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(boolean[] a, boolean val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(float[] a, int fromIndex, int toIndex, float val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, Float.floatToRawIntBits(val));
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(float[] a, float val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(double[] a, int fromIndex, int toIndex, double val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (toIndex - fromIndex > LOOP_FILL) {
            fillElements(a, fromIndex, toIndex, Double.doubleToRawLongBits(val));
            return;
        }
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(double[] a, double val) {
        fill(a, 0, a.length, val);
    }

    public static void fill(Object[] a, int fromIndex, int toIndex, Object val) {
        checkArrayRange(a.length, fromIndex, toIndex);
        while (fromIndex < toIndex) {
            a[fromIndex++] = val;
        }
    }

    public static void fill(Object[] a, Object val) {
        fill(a, 0, a.length, val);
    }

    public static void sort(int[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(int[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(long[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(long[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(short[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(short[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(char[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(char[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(byte[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(byte[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(float[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(float[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(double[] a, int fromIndex, int toIndex) {
        checkArrayRange(a.length, fromIndex, toIndex);
        PrimitiveSort.sort(a, fromIndex, toIndex);
    }

    public static void sort(double[] a) {
        PrimitiveSort.sort(a, 0, a.length);
    }

    public static void sort(Object[] a) {
        sort(a, NaturalOrder.instance());
    }

    public static void sort(Object[] a, int fromIndex, int toIndex) {
        sort(a, fromIndex, toIndex, NaturalOrder.instance());
    }

    public static <T> void sort(T[] a, int fromIndex, int toIndex, Comparator<? super T> c) {
        checkArrayRange(a.length, fromIndex, toIndex);
        if (c == null) {
            c = NaturalOrder.instance();
        }
        @SuppressWarnings("unchecked")
        T[] subarray = (T[]) new Object[toIndex - fromIndex];
        for (int i = fromIndex; i < toIndex; ++i) {
            subarray[i - fromIndex] = a[i];
        }
        sort(subarray, c);
        for (int i = fromIndex; i < toIndex; ++i) {
            a[i] = subarray[i - fromIndex];
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> void sort(T[] a, Comparator<? super T> c) {
        if (a.length == 0) {
            return;
        }
        if (c == null) {
            c = NaturalOrder.instance();
        }
        Object[] first = a;
        Object[] second = new Object[a.length];
        int chunkSize = 1;
        while (chunkSize < a.length) {
            for (int from = 0, to; from < first.length; from = to) {
                int split = from + Math.min(chunkSize, first.length - from);
                to = split + Math.min(chunkSize, first.length - split);
                merge(first, second, from, split, to, (Comparator<Object>) c);
            }
            Object[] tmp = first;
            first = second;
            second = tmp;
            chunkSize = chunkSize < first.length - chunkSize ? chunkSize * 2 : first.length;
        }
        if (first != a) {
            for (int i = 0; i < first.length; ++i) {
                second[i] = first[i];
            }
        }
    }

    private static void merge(Object[] a, Object[] b, int from, int split, int to, Comparator<Object> comp) {
        int index = from;
        int from2 = split;
        while (true) {
            if (from == split) {
                while (from2 < to) {
                    b[index++] = a[from2++];
                }
                break;
            } else if (from2 == to) {
                while (from < split) {
                    b[index++] = a[from++];
                }
                break;
            }
            Object p = a[from];
            Object q = a[from2];
            if (comp.compare(p, q) <= 0) {
                b[index++] = p;
                ++from;
            } else {
                b[index++] = q;
                ++from2;
            }
        }
    }

    public static int binarySearch(int[] a, int key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(int[] a, int fromIndex, int toIndex, int key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            int e = a[i];
            if (e == key) {
                return i;
            } else if (key < e) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(long[] a, long key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(long[] a, int fromIndex, int toIndex, long key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            long e = a[i];
            if (e == key) {
                return i;
            } else if (e > key) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(short[] a, short key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(short[] a, int fromIndex, int toIndex, short key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            short e = a[i];
            if (e == key) {
                return i;
            } else if (e > key) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(char[] a, char key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(char[] a, int fromIndex, int toIndex, char key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            char e = a[i];
            if (e == key) {
                return i;
            } else if (e > key) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(byte[] a, byte key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(byte[] a, int fromIndex, int toIndex, byte key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            byte e = a[i];
            if (e == key) {
                return i;
            } else if (e > key) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(double[] a, double key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(double[] a, int fromIndex, int toIndex, double key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            double e = a[i];
            int cmp = Double.compare(e, key);
            if (cmp < 0) {
                l = i + 1;
            } else if (cmp > 0) {
                u = i - 1;
            } else {
                return i;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(float[] a, float key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(float[] a, int fromIndex, int toIndex, float key) {
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            float e = a[i];
            int cmp = Float.compare(e, key);
            if (cmp < 0) {
                l = i + 1;
            } else if (cmp > 0) {
                u = i - 1;
            } else {
                return i;
            }
        }
        return -l - 1;
    }

    public static int binarySearch(Object[] a, Object key) {
        return binarySearch(a, 0, a.length, key);
    }

    public static int binarySearch(Object[] a, int fromIndex, int toIndex, Object key) {
        return binarySearch(a, fromIndex, toIndex, key, NaturalOrder.instance());
    }

    public static <T> int binarySearch(T[] a, T key, Comparator<? super T> c) {
        return binarySearch(a, 0, a.length, key, c);
    }

    public static <T> int binarySearch(T[] a, int fromIndex, int toIndex, T key, Comparator<? super T> c) {
        if (c == null) {
            c = NaturalOrder.instance();
        }
        checkArrayRange(a.length, fromIndex, toIndex);
        int l = fromIndex;
        int u = toIndex - 1;
        while (l <= u) {
            int i = (l + u) >>> 1;
            T e = a[i];
            int cmp = c.compare(key, e);
            if (cmp == 0) {
                return i;
            } else if (cmp < 0) {
                u = i - 1;
            } else {
                l = i + 1;
            }
        }
        return -l - 1;
    }

    /*
     * The most elements a comparison looks at without calling the runtime, for elements of at most
     * two bytes and for wider ones. The loop for these is a method of its own, small enough to be
     * inlined into its callers.
     */
    private static final int SHORT_NARROW_MISMATCH = 7;
    private static final int SHORT_WIDE_MISMATCH = 12;

    /** The index of the first of {@code length} elements that differ, or -1, for ranges already checked. */
    private static native int mismatchElements(Object a, int aStart, Object b, int bStart, int length);

    private static int mismatchImpl(long[] a, int aStart, long[] a2, int a2Start, int length) {
        return length > SHORT_WIDE_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(long[] a, int aStart, long[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(long[] a, long[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(long[] a, long[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(int[] a, int aStart, int[] a2, int a2Start, int length) {
        return length > SHORT_WIDE_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(int[] a, int aStart, int[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(int[] a, int[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(int[] a, int[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(short[] a, int aStart, short[] a2, int a2Start, int length) {
        return length > SHORT_NARROW_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(short[] a, int aStart, short[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(short[] a, short[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(short[] a, short[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(char[] a, int aStart, char[] a2, int a2Start, int length) {
        return length > SHORT_NARROW_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(char[] a, int aStart, char[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(char[] a, char[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(char[] a, char[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(char[] a, int aFromIndex, int aToIndex, char[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(char[] a, int aFromIndex, int aToIndex, char[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(byte[] a, int aStart, byte[] a2, int a2Start, int length) {
        return length > SHORT_NARROW_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(byte[] a, int aStart, byte[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(byte[] a, byte[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(byte[] a, byte[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(float[] a, int aStart, float[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (Float.compare(a[i + aStart], a2[i + a2Start]) != 0) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(float[] a, float[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(float[] a, float[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(float[] a, int aFromIndex, int aToIndex, float[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(float[] a, int aFromIndex, int aToIndex, float[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(double[] a, int aStart, double[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (Double.compare(a[i + aStart], a2[i + a2Start]) != 0) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(double[] a, double[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(double[] a, double[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(double[] a, int aFromIndex, int aToIndex, double[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(double[] a, int aFromIndex, int aToIndex, double[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(boolean[] a, boolean[] a2, int length) {
        return length > SHORT_NARROW_MISMATCH
                ? (a[0] != a2[0] ? 0 : mismatchElements(a, 0, a2, 0, length))
                : mismatchShort(a, a2, length);
    }

    private static int mismatchShort(boolean[] a, boolean[] a2, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i] != a2[i]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(boolean[] a, boolean[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, a2, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(boolean[] a, boolean[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, a2, a.length) < 0;
    }

    private static int mismatchImpl(boolean[] a, int aStart, boolean[] a2, int a2Start, int length) {
        return length > SHORT_NARROW_MISMATCH
                ? (a[aStart] != a2[a2Start] ? 0 : mismatchElements(a, aStart, a2, a2Start, length))
                : mismatchShort(a, aStart, a2, a2Start, length);
    }

    private static int mismatchShort(boolean[] a, int aStart, boolean[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (a[i + aStart] != a2[i + a2Start]) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(boolean[] a, int aFromIndex, int aToIndex, boolean[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(boolean[] a, int aFromIndex, int aToIndex, boolean[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    private static int mismatchImpl(Object[] a, int aStart, Object[] a2, int a2Start, int length) {
        for (int i = 0; i < length; ++i) {
            if (!Objects.equals(a[i + aStart], a2[i + a2Start])) {
                return i;
            }
        }
        return -1;
    }

    public static int mismatch(Object[] a, Object[] a2) {
        int length = Math.min(a.length, a2.length);
        if (a == a2) {
            return -1;
        }

        int mismatch = mismatchImpl(a, 0, a2, 0, length);
        return mismatch < 0 && a.length != a2.length ? length : mismatch;
    }

    public static boolean equals(Object[] a, Object[] a2) {
        if (a == a2) {
            return true;
        }
        if (a == null || a2 == null || a.length != a2.length) {
            return false;
        }
        return mismatchImpl(a, 0, a2, 0, a.length) < 0;
    }

    public static int mismatch(Object[] a, int aFromIndex, int aToIndex, Object[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        int length = Math.min(aLength, bLength);
        int mismatch = mismatchImpl(a, aFromIndex, b, bFromIndex, length);
        return mismatch < 0 && aLength != bLength ? length : mismatch;
    }

    public static boolean equals(Object[] a, int aFromIndex, int aToIndex, Object[] b, int bFromIndex, int bToIndex) {
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);

        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        return aLength == bLength && mismatchImpl(a, aFromIndex, b, bFromIndex, aLength) < 0;
    }

    // The comparator forms. By probe (fixture ArraysCompare), equals asks about every pair, the same
    // reference twice included, and mismatch asks only about two different references.
    public static <T> boolean equals(T[] a, T[] a2, Comparator<? super T> cmp) {
        Objects.requireNonNull(cmp);
        if (a == a2) {
            return true;
        }
        return a != null && a2 != null && a.length == a2.length && allEqual(a, 0, a2, 0, a.length, cmp);
    }

    public static <T> boolean equals(T[] a, int aFromIndex, int aToIndex,
            T[] b, int bFromIndex, int bToIndex, Comparator<? super T> cmp) {
        Objects.requireNonNull(cmp);
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);
        int length = aToIndex - aFromIndex;
        return length == bToIndex - bFromIndex && allEqual(a, aFromIndex, b, bFromIndex, length, cmp);
    }

    private static <T> boolean allEqual(T[] a, int i, T[] b, int j, int length, Comparator<? super T> cmp) {
        for (int k = 0; k < length; k++) {
            if (cmp.compare(a[i + k], b[j + k]) != 0) {
                return false;
            }
        }
        return true;
    }

    public static <T> int mismatch(T[] a, T[] b, Comparator<? super T> cmp) {
        Objects.requireNonNull(cmp);
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : 0, 0, 0);
        }
        return firstToldApart(a, 0, a.length, b, 0, b.length, cmp);
    }

    public static <T> int mismatch(T[] a, int aFromIndex, int aToIndex,
            T[] b, int bFromIndex, int bToIndex, Comparator<? super T> cmp) {
        Objects.requireNonNull(cmp);
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);
        return firstToldApart(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex, cmp);
    }

    // The offset of the first pair cmp tells apart, else the shorter length, or -1 for equal lengths.
    private static <T> int firstToldApart(T[] a, int i, int aEnd, T[] b, int j, int bEnd, Comparator<? super T> cmp) {
        int shared = Math.min(aEnd - i, bEnd - j);
        for (int k = nextDifference(a, i, b, j, 0, shared); k < shared;
                k = nextDifference(a, i, b, j, k + 1, shared)) {
            if (cmp.compare(a[i + k], b[j + k]) != 0) {
                return k;
            }
        }
        return aEnd - i == bEnd - j ? -1 : shared;
    }

    public static int compare(boolean[] a, boolean[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Boolean.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(boolean[] a, int aFromIndex, int aToIndex,
            boolean[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Boolean.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(byte[] a, byte[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Byte.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(byte[] a, int aFromIndex, int aToIndex,
            byte[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Byte.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compareUnsigned(byte[] a, byte[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Byte.compareUnsigned(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compareUnsigned(byte[] a, int aFromIndex, int aToIndex,
            byte[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Byte.compareUnsigned(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(short[] a, short[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Short.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(short[] a, int aFromIndex, int aToIndex,
            short[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Short.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compareUnsigned(short[] a, short[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Short.compareUnsigned(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compareUnsigned(short[] a, int aFromIndex, int aToIndex,
            short[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Short.compareUnsigned(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(char[] a, char[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Character.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(char[] a, int aFromIndex, int aToIndex,
            char[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Character.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(int[] a, int[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Integer.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(int[] a, int aFromIndex, int aToIndex,
            int[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Integer.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compareUnsigned(int[] a, int[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Integer.compareUnsigned(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compareUnsigned(int[] a, int aFromIndex, int aToIndex,
            int[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Integer.compareUnsigned(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(long[] a, long[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Long.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(long[] a, int aFromIndex, int aToIndex,
            long[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Long.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compareUnsigned(long[] a, long[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Long.compareUnsigned(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compareUnsigned(long[] a, int aFromIndex, int aToIndex,
            long[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Long.compareUnsigned(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(float[] a, float[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Float.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(float[] a, int aFromIndex, int aToIndex,
            float[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Float.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static int compare(double[] a, double[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; ++i) {
            int result = Double.compare(a[i], b[i]);
            if (result != 0) {
                return result;
            }
        }
        return a.length - b.length;
    }

    public static int compare(double[] a, int aFromIndex, int aToIndex,
            double[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        int first = mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex);
        int aLength = aToIndex - aFromIndex;
        int bLength = bToIndex - bFromIndex;
        if (first >= 0 && first < aLength && first < bLength) {
            return Double.compare(a[aFromIndex + first], b[bFromIndex + first]);
        }
        return aLength - bLength;
    }

    public static <T extends Comparable<? super T>> int compare(T[] a, T[] b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        return compare(a, 0, a.length, b, 0, b.length);
    }

    public static <T extends Comparable<? super T>> int compare(T[] a, int aFromIndex,
            int aToIndex, T[] b, int bFromIndex, int bToIndex) {
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);
        // The scan never passes one reference as both arguments, so at most one of them is null.
        return scanRanges(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex,
                (x, y) -> x == null ? -1 : y == null ? 1 : x.compareTo(y));
    }

    public static <T> int compare(T[] a, T[] b, Comparator<? super T> cmp) {
        if (cmp == null) {
            throw new NullPointerException();
        }
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        return compare(a, 0, a.length, b, 0, b.length, cmp);
    }

    public static <T> int compare(T[] a, int aFromIndex, int aToIndex,
            T[] b, int bFromIndex, int bToIndex, Comparator<? super T> cmp) {
        Objects.requireNonNull(cmp);
        if (a == null || b == null) {
            throw nullArrayError(a == null ? -1 : a.length, aFromIndex, aToIndex);
        }
        checkArrayRange(a.length, aFromIndex, aToIndex);
        checkArrayRange(b.length, bFromIndex, bToIndex);
        return scanRanges(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex, cmp);
    }

    // The first two different references that cmp tells apart decide, and otherwise the lengths.
    private static <T> int scanRanges(T[] a, int i, int aEnd, T[] b, int j, int bEnd, Comparator<? super T> cmp) {
        int shared = Math.min(aEnd - i, bEnd - j);
        for (int k = nextDifference(a, i, b, j, 0, shared); k < shared;
                k = nextDifference(a, i, b, j, k + 1, shared)) {
            int order = cmp.compare(a[i + k], b[j + k]);
            if (order != 0) {
                return order;
            }
        }
        return (aEnd - i) - (bEnd - j);
    }

    // The first offset from k on at which the two ranges hold different references, or end.
    private static int nextDifference(Object[] a, int i, Object[] b, int j, int k, int end) {
        while (k < end && a[i + k] == b[j + k]) {
            k++;
        }
        return k;
    }

    public static int hashCode(boolean[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Boolean.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(long[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Long.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(int[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Integer.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(byte[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Byte.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(short[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Short.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(char[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + a[i];
        }
        return hash;
    }

    public static int hashCode(float[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Float.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(double[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Double.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(Object[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            hash = 31 * hash + Objects.hashCode(a[i]);
        }
        return hash;
    }

    public static int deepHashCode(Object[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; ++i) {
            Object el = a[i];
            int h;
            if (a[i] instanceof boolean[]) {
                h = hashCode((boolean[]) el);
            } else if (a[i] instanceof byte[]) {
                h = hashCode((byte[]) el);
            } else if (a[i] instanceof short[]) {
                h = hashCode((short[]) el);
            } else if (a[i] instanceof char[]) {
                h = hashCode((char[]) el);
            } else if (a[i] instanceof int[]) {
                h = hashCode((int[]) el);
            } else if (a[i] instanceof long[]) {
                h = hashCode((long[]) el);
            } else if (a[i] instanceof float[]) {
                h = hashCode((float[]) el);
            } else if (a[i] instanceof double[]) {
                h = hashCode((double[]) el);
            } else if (a[i] instanceof Object[]) {
                h = deepHashCode((Object[]) el);
            } else {
                h = Objects.hashCode(el);
            }
            hash = 31 * hash + h;
        }
        return hash;
    }

    public static boolean deepEquals(Object[] a1, Object[] a2) {
        if (a1 == a2) {
            return true;
        }
        if (a1 == null || a2 == null || a1.length != a2.length) {
            return false;
        }
        for (int i = 0; i < a1.length; ++i) {
            Object e1 = a1[i];
            Object e2 = a2[i];
            if (!Objects.deepEquals(e1, e2)) {
                return false;
            }
        }
        return true;
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    public static <T> List<T> asList(final T... a) {
        Objects.requireNonNull(a);
        return new ArrayAsList<>(a);
    }

    static class ArrayAsList<T> extends AbstractList<T> implements RandomAccess, Serializable {
        private T[] array;

        public ArrayAsList(T[] array) {
            this.array = array;
        }

        @Override
        boolean __jrtKeepsCause(boolean listIterator) {
            return listIterator;
        }

        @Override public T get(int index) {
            return array[index];
        }
        @Override public T set(int index, T element) {
            T old = array[index];
            array[index] = element;
            return old;
        }
        @Override public int size() {
            return array.length;
        }

        /** Reads the caller's array when the terminal operation runs, so writes through set show. */
        @Override public Stream<T> stream() {
            return Stream.__jrtFromArray(array, 0, array.length, __jrtCharacteristics());
        }
    }

    public static String deepToString(Object[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        deepToString(a, sb, new ArrayList<>());
        return sb.toString();
    }

    private static void deepToString(Object[] a, StringBuilder out, List<Object[]> visited) {
        out.append('[');
        if (visited.contains(a)) {
            out.append("...");
        } else {
            visited.add(a);
            if (a.length > 0) {
                deepToString(a[0], out, visited);
                for (int i = 1; i < a.length; ++i) {
                    out.append(", ");
                    deepToString(a[i], out, visited);
                }
            }
            visited.remove(visited.size() - 1);
        }
        out.append(']');
    }

    private static void deepToString(Object a, StringBuilder out, List<Object[]> visited) {
        if (a instanceof Object[]) {
            deepToString((Object[]) a, out, visited);
        } else if (a instanceof boolean[]) {
            out.append(toString((boolean[]) a));
        } else if (a instanceof byte[]) {
            out.append(toString((byte[]) a));
        } else if (a instanceof short[]) {
            out.append(toString((short[]) a));
        } else if (a instanceof char[]) {
            out.append(toString((char[]) a));
        } else if (a instanceof int[]) {
            out.append(toString((int[]) a));
        } else if (a instanceof long[]) {
            out.append(toString((long[]) a));
        } else if (a instanceof float[]) {
            out.append(toString((float[]) a));
        } else if (a instanceof double[]) {
            out.append(toString((double[]) a));
        } else {
            out.append(a);
        }
    }

    /** A new array of the reference array class {@code arrayType}, filled with nulls. */
    static native Object[] newArray(Class<?> arrayType, int length);

    // The indexes below count of the elements filter accepts, followed by count, or null if it
    // accepts none.
    static <E> int[] matchingIndexes(Object[] elements, int count, Predicate<? super E> filter) {
        return matchingIndexes(elements, 0, count, count, filter);
    }

    // The same over the range from from to to of count elements.
    @SuppressWarnings("unchecked")
    static <E> int[] matchingIndexes(Object[] elements, int from, int to, int count,
            Predicate<? super E> filter) {
        int[] found = null;
        int matches = 0;
        for (int i = from; i < to; i++) {
            if (filter.test((E) elements[i])) {
                if (found == null) {
                    found = new int[to - i + 1];
                }
                found[matches++] = i;
            }
        }
        if (found != null) {
            found[matches] = count;
        }
        return found;
    }

    // Removes the elements at the indexes matchingIndexes() gave, by moving down each run of
    // elements between two of them. Returns how many of the count elements remain.
    static int closeGaps(Object[] elements, int count, int[] gaps) {
        int kept = gaps[0];
        for (int i = 0; gaps[i] < count; i++) {
            int from = gaps[i] + 1;
            int run = gaps[i + 1] - from;
            System.arraycopy(elements, from, elements, kept, run);
            kept += run;
        }
        Arrays.fill(elements, kept, count, null);
        return kept;
    }

    public static <T> Spliterator<T> spliterator(T[] array) {
        return Spliterators.spliterator(array, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static <T> Spliterator<T> spliterator(T[] array, int startInclusive, int endExclusive) {
        return Spliterators.spliterator(array, startInclusive, endExclusive,
                Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfInt spliterator(int[] array) {
        return Spliterators.spliterator(array, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfInt spliterator(int[] array, int startInclusive, int endExclusive) {
        return Spliterators.spliterator(array, startInclusive, endExclusive,
                Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfLong spliterator(long[] array) {
        return Spliterators.spliterator(array, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfLong spliterator(long[] array, int startInclusive, int endExclusive) {
        return Spliterators.spliterator(array, startInclusive, endExclusive,
                Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfDouble spliterator(double[] array) {
        return Spliterators.spliterator(array, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfDouble spliterator(double[] array, int startInclusive, int endExclusive) {
        return Spliterators.spliterator(array, startInclusive, endExclusive,
                Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static <T> Stream<T> stream(T[] array) {
        return Stream.of(array);
    }

    public static <T> Stream<T> stream(T[] array, int startInclusive, int endExclusive) {
        checkStreamRange(array.length, startInclusive, endExclusive);
        return Stream.__jrtFromRange(array, startInclusive, endExclusive);
    }

    public static IntStream stream(int[] array) {
        return IntStream.of(array);
    }

    public static IntStream stream(int[] array, int startInclusive, int endExclusive) {
        checkStreamRange(array.length, startInclusive, endExclusive);
        return IntStream.__jrtFromArray(array, startInclusive, endExclusive);
    }

    public static LongStream stream(long[] array) {
        return LongStream.of(array);
    }

    public static LongStream stream(long[] array, int startInclusive, int endExclusive) {
        checkStreamRange(array.length, startInclusive, endExclusive);
        return LongStream.__jrtFromArray(array, startInclusive, endExclusive);
    }

    public static DoubleStream stream(double[] array) {
        return DoubleStream.of(array);
    }

    public static DoubleStream stream(double[] array, int startInclusive, int endExclusive) {
        checkStreamRange(array.length, startInclusive, endExclusive);
        return DoubleStream.__jrtFromArray(array, startInclusive, endExclusive);
    }

    public static <T> void setAll(T[] array, IntFunction<? extends T> generator) {
        for (int i = 0; i < array.length; ++i) {
            array[i] = generator.apply(i);
        }
    }

    public static void setAll(int[] array, IntUnaryOperator generator) {
        for (int i = 0; i < array.length; ++i) {
            array[i] = generator.applyAsInt(i);
        }
    }

    public static void setAll(long[] array, IntToLongFunction generator) {
        for (int i = 0; i < array.length; ++i) {
            array[i] = generator.applyAsLong(i);
        }
    }

    public static void setAll(double[] array, IntToDoubleFunction generator) {
        for (int i = 0; i < array.length; ++i) {
            array[i] = generator.applyAsDouble(i);
        }
    }

    /*
     * The prefix methods run on the calling thread, which the API allows: the function is
     * documented as associative and free of side effects, so any order of application gives the
     * documented result.
     */
    public static <T> void parallelPrefix(T[] array, BinaryOperator<T> op) {
        Objects.requireNonNull(op);
        for (int i = 1; i < array.length; ++i) {
            array[i] = op.apply(array[i - 1], array[i]);
        }
    }

    public static <T> void parallelPrefix(T[] array, int fromIndex, int toIndex, BinaryOperator<T> op) {
        Objects.requireNonNull(op);
        checkArrayRange(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; ++i) {
            array[i] = op.apply(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(long[] array, LongBinaryOperator op) {
        Objects.requireNonNull(op);
        for (int i = 1; i < array.length; ++i) {
            array[i] = op.applyAsLong(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(long[] array, int fromIndex, int toIndex, LongBinaryOperator op) {
        Objects.requireNonNull(op);
        checkArrayRange(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; ++i) {
            array[i] = op.applyAsLong(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(double[] array, DoubleBinaryOperator op) {
        Objects.requireNonNull(op);
        for (int i = 1; i < array.length; ++i) {
            array[i] = op.applyAsDouble(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(double[] array, int fromIndex, int toIndex, DoubleBinaryOperator op) {
        Objects.requireNonNull(op);
        checkArrayRange(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; ++i) {
            array[i] = op.applyAsDouble(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(int[] array, IntBinaryOperator op) {
        Objects.requireNonNull(op);
        for (int i = 1; i < array.length; ++i) {
            array[i] = op.applyAsInt(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(int[] array, int fromIndex, int toIndex, IntBinaryOperator op) {
        Objects.requireNonNull(op);
        checkArrayRange(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; ++i) {
            array[i] = op.applyAsInt(array[i - 1], array[i]);
        }
    }
}
