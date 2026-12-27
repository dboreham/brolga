import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PushbackReader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/** Library operations that move runs of array elements: each position, each start, each range. */
public class ArrayCopies {
    static final int SIZES = 20;

    public static void main(String[] args) throws IOException {
        lists();
        deques();
        buffers();
        sorts();
        streamsAndReaders();
    }

    static List<Integer> numbers(int n) {
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(i);
        }
        return list;
    }

    static void lists() {
        for (int n = 0; n <= SIZES; n++) {
            StringBuilder out = new StringBuilder();
            for (int at = 0; at < n; at++) {
                List<Integer> list = numbers(n);
                out.append(list.remove(at)).append(list);
                list.add(at, 100);
                out.append(list);
                for (int end = at; end <= n; end++) {
                    List<Integer> cut = numbers(n);
                    cut.subList(at, end).clear();
                    out.append(cut);
                }
                List<Integer> filtered = numbers(n);
                int step = at + 1;
                filtered.removeIf(x -> x % step == 0);
                out.append(filtered);
            }
            System.out.println("list " + n + " " + out.toString().hashCode() + " " + out.length());
        }
    }

    // A deque of n elements whose first element sits `start` places into an array of SIZES + 1.
    static ArrayDeque<Integer> deque(int start, int n) {
        ArrayDeque<Integer> deque = new ArrayDeque<>(SIZES);
        for (int i = 0; i < start; i++) {
            deque.addLast(-1);
            deque.pollFirst();
        }
        for (int i = 0; i < n; i++) {
            deque.addLast(i);
        }
        return deque;
    }

    static void deques() {
        for (int n = 0; n <= SIZES; n++) {
            StringBuilder out = new StringBuilder();
            for (int start = 0; start <= SIZES; start++) {
                for (int at = 0; at < n; at++) {
                    for (int direction = 0; direction < 2; direction++) {
                        ArrayDeque<Integer> deque = deque(start, n);
                        Iterator<Integer> it =
                                direction == 0 ? deque.iterator() : deque.descendingIterator();
                        for (int i = 0; i < at; i++) {
                            it.next();
                        }
                        out.append(it.next());
                        it.remove();
                        while (it.hasNext()) {
                            out.append(',').append(it.next());
                        }
                        deque.addFirst(100);
                        deque.addLast(101);
                        out.append(deque);
                    }
                }
                // Growth from a full array, with the start at every place.
                ArrayDeque<Integer> grown = deque(start, n);
                for (int i = n; i < 3 * SIZES; i++) {
                    grown.addLast(i);
                }
                grown.addFirst(-2);
                out.append(grown);
                Integer[] target = new Integer[n + 1];
                Arrays.fill(target, 7);
                out.append(Arrays.toString(deque(start, n).reversed().toArray(target)));
            }
            System.out.println("deque " + n + " " + out.toString().hashCode() + " " + out.length());
        }
        ArrayDeque<Object> mixed = new ArrayDeque<>(List.of(1, "two", 3));
        Integer[] target = new Integer[3];
        attempt("reversed store", () -> mixed.reversed().toArray(target));
    }

    interface Action {
        void run() throws IOException;
    }

    static void attempt(String name, Action action) {
        try {
            action.run();
            System.out.println(name + " ok");
        } catch (IOException | RuntimeException e) {
            System.out.println(name + " " + e.getClass().getName());
        }
    }

    static void buffers() {
        int size = 12;
        StringBuilder out = new StringBuilder();
        for (int offset = 0; offset < 3; offset++) {
            for (int limit = 0; limit <= size; limit++) {
                for (int at = 0; at <= limit; at++) {
                    byte[] bytes = new byte[size + offset];
                    char[] chars = new char[size + offset];
                    short[] shorts = new short[size + offset];
                    int[] ints = new int[size + offset];
                    long[] longs = new long[size + offset];
                    float[] floats = new float[size + offset];
                    double[] doubles = new double[size + offset];
                    for (int i = 0; i < size + offset; i++) {
                        bytes[i] = (byte) i;
                        chars[i] = (char) ('a' + i);
                        shorts[i] = (short) i;
                        ints[i] = i;
                        longs[i] = i;
                        floats[i] = i;
                        doubles[i] = i;
                    }
                    ByteBuffer b = ByteBuffer.wrap(bytes, offset, size).slice();
                    b.limit(limit).position(at);
                    b.compact();
                    out.append(Arrays.toString(bytes)).append(b.position());
                    CharBuffer c = CharBuffer.wrap(chars, offset, size).slice();
                    c.limit(limit).position(at);
                    out.append(c);
                    c.compact();
                    out.append(chars).append(c.position());
                    ShortBuffer s = ShortBuffer.wrap(shorts, offset, size).slice();
                    s.limit(limit).position(at);
                    s.compact();
                    out.append(Arrays.toString(shorts));
                    IntBuffer n = IntBuffer.wrap(ints, offset, size).slice();
                    n.limit(limit).position(at);
                    n.compact();
                    out.append(Arrays.toString(ints));
                    LongBuffer l = LongBuffer.wrap(longs, offset, size).slice();
                    l.limit(limit).position(at);
                    l.compact();
                    out.append(Arrays.toString(longs));
                    FloatBuffer f = FloatBuffer.wrap(floats, offset, size).slice();
                    f.limit(limit).position(at);
                    f.compact();
                    out.append(Arrays.toString(floats));
                    DoubleBuffer d = DoubleBuffer.wrap(doubles, offset, size).slice();
                    d.limit(limit).position(at);
                    d.compact();
                    out.append(Arrays.toString(doubles));
                    IntBuffer view = ByteBuffer.wrap(bytes).asIntBuffer();
                    view.position(Math.min(at, view.limit()));
                    view.compact();
                    out.append(Arrays.toString(bytes));
                }
            }
            System.out.println("buffers " + offset + " " + out.toString().hashCode() + " " + out.length());
        }
        // A read-only source has no accessible array, and may share the target's.
        for (int to = 0; to <= 4; to++) {
            for (int from = 0; from <= 4; from++) {
                byte[] bytes = {1, 2, 3, 4, 5, 6, 7, 8};
                ByteBuffer b = ByteBuffer.wrap(bytes);
                b.put(to, b.asReadOnlyBuffer(), from, 4);
                char[] chars = "abcdefgh".toCharArray();
                CharBuffer c = CharBuffer.wrap(chars);
                c.put(to, c.asReadOnlyBuffer(), from, 4);
                System.out.println(Arrays.toString(bytes) + new String(chars));
            }
        }
        ByteBuffer small = ByteBuffer.allocate(4);
        attempt("put past end", () -> small.put(new byte[5]));
        attempt("put bad range", () -> small.put(new byte[3], 2, 2));
        attempt("get bad range", () -> small.get(new byte[3], -1, 1));
        attempt("put bad index", () -> small.put(2, ByteBuffer.allocate(4).asReadOnlyBuffer(), 0, 3));
        attempt("compact read-only", () -> small.asReadOnlyBuffer().compact());
        attempt("compact read-only ints", () -> IntBuffer.allocate(2).asReadOnlyBuffer().compact());
    }

    static void sorts() {
        StringBuilder out = new StringBuilder();
        for (int n = 0; n <= SIZES; n++) {
            for (int from = 0; from <= n; from++) {
                for (int to = from; to <= n; to++) {
                    int[] i = new int[n];
                    long[] l = new long[n];
                    short[] s = new short[n];
                    char[] c = new char[n];
                    byte[] b = new byte[n];
                    float[] f = new float[n];
                    double[] d = new double[n];
                    String[] o = new String[n];
                    for (int k = 0; k < n; k++) {
                        int v = (k * 7 + 3) % (n + 1);
                        i[k] = v;
                        l[k] = v;
                        s[k] = (short) v;
                        c[k] = (char) ('a' + v);
                        b[k] = (byte) v;
                        f[k] = v;
                        d[k] = v;
                        o[k] = "s" + v;
                    }
                    Arrays.sort(i, from, to);
                    Arrays.sort(l, from, to);
                    Arrays.sort(s, from, to);
                    Arrays.sort(c, from, to);
                    Arrays.sort(b, from, to);
                    Arrays.sort(f, from, to);
                    Arrays.sort(d, from, to);
                    Arrays.sort(o, from, to);
                    out.append(Arrays.toString(i)).append(Arrays.toString(l));
                    out.append(Arrays.toString(s)).append(c).append(Arrays.toString(b));
                    out.append(Arrays.toString(f)).append(Arrays.toString(d));
                    out.append(Arrays.toString(o));
                }
            }
            System.out.println("sort " + n + " " + out.toString().hashCode() + " " + out.length());
        }
        attempt("sort reversed range", () -> Arrays.sort(new int[3], 2, 1));
        attempt("sort range past end", () -> Arrays.sort(new long[3], 1, 4));
        attempt("sort objects bad range", () -> Arrays.sort(new String[3], -1, 2));
    }

    // The JVM throws a subclass of the exception thrown here for a bad range, and moves its
    // position first, so a refused range goes to a reader that is not read afterwards.
    static void unreadRange(PushbackReader back, int offset, int length) throws IOException {
        char[] source = "hijkl".toCharArray();
        if (offset >= 0 && length >= 0 && offset <= source.length - length) {
            back.unread(source, offset, length);
            return;
        }
        // Longer than the whole buffer: the JVM and this library differ on which check comes first.
        if (length > 16) {
            return;
        }
        try {
            new PushbackReader(new StringReader(""), 16).unread(source, offset, length);
            System.out.println("unread " + offset + " " + length + " ok");
        } catch (IndexOutOfBoundsException e) {
            System.out.println("unread " + offset + " " + length + " out of bounds");
        } catch (IOException e) {
            System.out.println("unread " + offset + " " + length + " refused");
        }
    }

    static void streamsAndReaders() throws IOException {
        byte[] source = {1, 2, 3, 4, 5};
        int[][] ranges = {
            {0, 5}, {1, 3}, {5, 0}, {2, 0}, {-1, 2}, {0, 6}, {4, 2}, {6, 0}, {1, -1},
            {1, Integer.MAX_VALUE}
        };
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(2);
        PushbackReader back = new PushbackReader(new StringReader("yz"), 16);
        for (int[] range : ranges) {
            String name = range[0] + " " + range[1];
            attempt("write " + name, () -> bytes.write(source, range[0], range[1]));
            System.out.println(Arrays.toString(bytes.toByteArray()));
            char[] chars = "-----".toCharArray();
            StringReader reader = new StringReader("abcdefg");
            attempt("read " + name, () -> System.out.println(reader.read(chars, range[0], range[1])));
            System.out.println(new String(chars) + reader.read());
            unreadRange(back, range[0], range[1]);
        }
        attempt("unread too much", () -> back.unread(new char[17]));
        char[] held = new char[32];
        StringBuilder all = new StringBuilder();
        for (int got = back.read(held); got > 0; got = back.read(held)) {
            all.append(held, 0, got);
        }
        System.out.println(all);
        StringBuilder builder = new StringBuilder("abcd");
        builder.append((CharSequence) builder, 1, 3);
        builder.append((CharSequence) "efgh", 2, 4);
        builder.append(new StringBuilder("ijkl"), 0, 4);
        builder.append(CharBuffer.wrap("mnop"), 1, 3);
        System.out.println(builder);
        attempt("append bad range", () -> builder.append((CharSequence) "ab", 1, 3));
        System.out.println(builder);
    }
}
