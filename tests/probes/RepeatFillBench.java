import java.util.Arrays;

/** Ways to fill the characters of String.repeat, timed against a plain loop over the copies. */
public class RepeatFillBench {
    /** One copy of the string after another. */
    static String plain(String s, int count) {
        int length = s.length();
        char[] chars = new char[length * count];
        for (int copy = 0; copy < count; copy++) {
            s.getChars(0, length, chars, copy * length);
        }
        return new String(chars);
    }

    /** One character of the string after another, each written into all its places. */
    static String places(String s, int count) {
        int length = s.length();
        char[] chars = new char[length * count];
        for (int i = 0; i < length; i++) {
            char c = s.charAt(i);
            for (int copy = 0; copy < count; copy++) {
                chars[copy * length + i] = c;
            }
        }
        return new String(chars);
    }

    /** A block of whole copies, about {@code size} characters, then that block over and over. */
    static String blocks(String s, int count, int size, int byPlaces) {
        int length = s.length();
        int total = length * count;
        char[] chars = new char[total];
        int copies = Math.min(count, Math.max(1, size / length));
        int block = copies * length;
        if (length <= byPlaces) {
            for (int i = 0; i < length; i++) {
                char c = s.charAt(i);
                for (int at = i; at < block; at += length) {
                    chars[at] = c;
                }
            }
        } else {
            for (int at = 0; at < block; at += length) {
                s.getChars(0, length, chars, at);
            }
        }
        for (int at = block; at < total;) {
            int n = Math.min(block, total - at);
            System.arraycopy(chars, 0, chars, at, n);
            at += n;
        }
        return new String(chars);
    }

    static String filled(String s, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, s.charAt(0));
        return new String(chars);
    }

    static int sink;

    interface Way {
        String run(String s, int count);
    }

    /** Nanoseconds per call, the best of five rounds. */
    static long time(Way way, String s, int count) {
        int calls = Math.max(3, 4_000_000 / (s.length() * count));
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < calls; i++) {
                String r = way.run(s, count);
                sink += r.charAt(r.length() - 1);
            }
            best = Math.min(best, (System.nanoTime() - start) / calls);
        }
        return best;
    }

    public static void main(String[] args) {
        System.out.println("length count plain repeat fill places block256 block1024 block4096 places1024/4 places1024/8 places1024/16");
        for (int length : new int[] {1, 2, 3, 4, 8, 16, 20, 100, 1000}) {
            String s = "abcdefghij".repeat(length / 10 + 1).substring(0, length);
            for (int count : new int[] {2, 10, 100, 1000, 10000}) {
                System.out.println(length + " " + count
                        + " " + time(RepeatFillBench::plain, s, count)
                        + " " + time(String::repeat, s, count)
                        + " " + (length == 1 ? time(RepeatFillBench::filled, s, count) : -1)
                        + " " + time(RepeatFillBench::places, s, count)
                        + " " + time((t, n) -> blocks(t, n, 256, 0), s, count)
                        + " " + time((t, n) -> blocks(t, n, 1024, 0), s, count)
                        + " " + time((t, n) -> blocks(t, n, 4096, 0), s, count)
                        + " " + time((t, n) -> blocks(t, n, 1024, 4), s, count)
                        + " " + time((t, n) -> blocks(t, n, 1024, 8), s, count)
                        + " " + time((t, n) -> blocks(t, n, 1024, 16), s, count));
            }
        }
        if (sink == 42) {
            System.out.println();
        }
    }
}
