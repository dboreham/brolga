import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** The per-char loops of UTF-8 encoding and line counting, at every boundary they branch on. */
public class TextLoops {
    /** The first and last char of each size of encoding and of each half of the surrogates. */
    static final char[] EDGES = {
        'a', '\n', '\r', '\u007f', '\u0080', '\u07ff', '\u0800', '\ud7ff', '\ud800', '\udbff', '\udc00', '\udfff',
        '\ue000', '\uffff'
    };

    static long hash;

    static void mix(long value) {
        hash = hash * 1_000_003 + value;
    }

    static void mix(byte[] bytes) {
        mix(bytes.length);
        for (byte b : bytes) {
            mix(b);
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> texts = new ArrayList<>();
        texts.add("");
        for (int from = 0, length = 1; length <= 3; length++) {
            int to = texts.size();
            for (int i = from; i < to; i++) {
                for (char c : EDGES) {
                    texts.add(texts.get(i) + c);
                }
            }
            from = to;
        }
        strings(texts);
        encoders(texts);
        failingBuffers();
        writers();
        lineNumbers();
        throwingSources();
    }

    static void strings(List<String> texts) {
        hash = 0;
        for (String text : texts) {
            mix(text.getBytes(StandardCharsets.UTF_8));
            // The same chars after a prefix that is one byte a char.
            mix(("plain " + text).getBytes(StandardCharsets.UTF_8));
            mix((text + text + " and " + text).getBytes(StandardCharsets.UTF_8));
        }
        System.out.println("strings " + texts.size() + " " + hash);
        // Short mixed strings, so that the output outgrows the string's length at every place.
        Random random = new Random(3);
        hash = 0;
        for (int round = 0; round < 20_000; round++) {
            StringBuilder text = new StringBuilder();
            for (int i = random.nextInt(24); i > 0; i--) {
                int pick = random.nextInt(8);
                if (pick == 0) {
                    text.append("\ud83d\ude00");
                } else {
                    text.append(pick < 5 ? 'a' : EDGES[random.nextInt(EDGES.length)]);
                }
            }
            mix(text.toString().getBytes(StandardCharsets.UTF_8));
        }
        System.out.println("mixed " + hash);
        // Long strings, which fill the output in stretches that must not split a pair.
        hash = 0;
        String[] units = {"\ud83d\ude00", "a\ud83d\ude00", "aaaaaaa\ud83d\ude00", "\u00e9\ud83d\ude00", "\ud800", "\udc00\ud800", "\u6f22"};
        for (String unit : units) {
            for (int lead = 0; lead < 12; lead++) {
                for (int times : new int[] {7, 16, 25, 60}) {
                    mix(("b".repeat(lead) + unit.repeat(times)).getBytes(StandardCharsets.UTF_8));
                    mix(("\u00e9" + "b".repeat(lead * 9) + unit.repeat(times) + "c".repeat(lead))
                            .getBytes(StandardCharsets.UTF_8));
                }
            }
        }
        System.out.println("long " + hash);
        System.out.println(Arrays.toString("a\u0080\u0800\ud800\udc00\udc00\ud800".getBytes(StandardCharsets.UTF_8)));
    }

    /** Encodes into outputs of every small size, emptying them until the input is used up. */
    static void drain(CharBuffer in, ByteBuffer out) {
        CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();
        while (true) {
            CoderResult result = encoder.encode(in, out, false);
            mix(in.position());
            mix(out.position());
            mix(result.isOverflow() ? 1 : result.isUnderflow() ? 2 : 10 + result.length());
            for (int i = 0; i < out.position(); i++) {
                mix(out.get(i));
            }
            if (result.isUnderflow() || result.isOverflow() && out.position() == 0) {
                return;
            }
            if (result.isMalformed()) {
                in.position(in.position() + result.length());
            }
            out.clear();
        }
    }

    static void encoders(List<String> texts) {
        hash = 0;
        for (int n = 0; n < texts.size(); n += 7) {
            String text = "x" + texts.get(n) + texts.get(texts.size() - 1 - n) + "yz";
            for (int size = 0; size <= 9; size++) {
                drain(CharBuffer.wrap(text), ByteBuffer.allocate(size));
                drain(CharBuffer.wrap(text.toCharArray()), ByteBuffer.allocate(size));
            }
            // Buffers that start inside their arrays.
            char[] around = ("<<" + text + ">>").toCharArray();
            byte[] room = new byte[20];
            drain(CharBuffer.wrap(around, 2, text.length()).slice(), ByteBuffer.wrap(room, 3, 11).slice());
            drain(CharBuffer.wrap("<<" + text + ">>", 2, 2 + text.length()), ByteBuffer.wrap(room, 5, 7));
            drain(CharBuffer.wrap(text), ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN));
            mix(room);
        }
        System.out.println("encoders " + hash);
    }

    /** A sequence whose charAt fails at one index. */
    static final class Broken implements CharSequence {
        final String text;
        final int bad;

        Broken(String text, int bad) {
            this.text = text;
            this.bad = bad;
        }

        public int length() {
            return text.length();
        }

        public char charAt(int index) {
            if (index == bad) {
                throw new IllegalStateException("at " + index);
            }
            return text.charAt(index);
        }

        public CharSequence subSequence(int start, int end) {
            throw new UnsupportedOperationException();
        }
    }

    /** Prints what failed and what was written. */
    static void attempt(CharBuffer in, ByteBuffer out) {
        String thrown = "none";
        try {
            StandardCharsets.UTF_8.newEncoder().encode(in, out, false);
        } catch (Error e) {
            thrown = e.getClass().getSimpleName() + "/" + e.getCause().getClass().getSimpleName();
        }
        System.out.print(thrown + " out=" + out.position() + " [");
        for (int i = 0; i < out.position(); i++) {
            System.out.print(" " + out.get(i));
        }
        System.out.println(" ]");
    }

    static void failingBuffers() {
        String text = "ab\u00e9\u6f22\ud83d\ude00cd";
        for (int bad = 0; bad < text.length(); bad++) {
            attempt(CharBuffer.wrap(new Broken(text, bad)), ByteBuffer.allocate(64));
        }
        attempt(CharBuffer.wrap(text), ByteBuffer.allocate(64).asReadOnlyBuffer());
        attempt(CharBuffer.wrap("\u00e9"), ByteBuffer.allocate(64).asReadOnlyBuffer());
        attempt(CharBuffer.wrap(""), ByteBuffer.allocate(64).asReadOnlyBuffer());
        attempt(CharBuffer.wrap("abc"), ByteBuffer.allocate(0).asReadOnlyBuffer());
    }

    static void writers() throws IOException {
        String unit = "abc \u00e9\u6f22\ud83d\ude00 \ud800x\udc00 ";
        String text = unit.repeat(700);
        for (int step : new int[] {1, 2, 3, 5, 171, 512, 513, 2730, 2731, 8191, text.length()}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (Writer writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
                for (int at = 0; at < text.length(); at += step) {
                    int length = Math.min(step, text.length() - at);
                    if (step % 2 == 0) {
                        writer.write(text.toCharArray(), at, length);
                    } else {
                        writer.write(text, at, length);
                    }
                }
            }
            hash = 0;
            mix(bytes.toByteArray());
            System.out.println("writer " + step + " " + bytes.size() + " " + hash);
        }
    }

    static String text(Random random) {
        StringBuilder text = new StringBuilder();
        int length = random.nextInt(40);
        for (int i = 0; i < length; i++) {
            text.append("ab\n\r\n\r\u000b\f\u0085\u2028\u010a\u010d".charAt(random.nextInt(12)));
        }
        return text.toString();
    }

    static void lineNumbers() throws IOException {
        Random random = new Random(7);
        hash = 0;
        for (int round = 0; round < 6_000; round++) {
            // Every other round marks and resets, on a text whose last line has its terminator.
            boolean marks = round % 2 == 0;
            String text = marks ? text(random) + "\n" : text(random);
            LineNumberReader reader = new LineNumberReader(new StringReader(text), 1 + random.nextInt(9));
            char[] into = new char[16];
            boolean marked = false;
            for (int step = 0; step < 30; step++) {
                switch (random.nextInt(10)) {
                    case 0 -> mix(reader.read());
                    case 1 -> {
                        String line = reader.readLine();
                        mix(line == null ? -1 : line.hashCode());
                    }
                    case 2 -> {
                        if (marks) {
                            reader.mark(100);
                            marked = true;
                        }
                    }
                    case 3 -> {
                        if (marked) {
                            reader.reset();
                        }
                    }
                    case 4 -> mix(reader.skip(random.nextInt(4)));
                    case 5 -> reader.setLineNumber(random.nextInt(5));
                    default -> {
                        int off = random.nextInt(5);
                        int got = reader.read(into, off, random.nextInt(into.length - off));
                        mix(got);
                        for (int i = 0; i < got; i++) {
                            mix(into[off + i]);
                        }
                    }
                }
                mix(reader.getLineNumber());
            }
            // What the flags hold shows in how the rest is counted.
            while (reader.read(into, 0, 1) >= 0) {
                mix(reader.getLineNumber());
            }
            mix(reader.getLineNumber());
        }
        System.out.println("lineNumbers " + hash);
    }

    /** Gives its text a few chars at a time, and fails once at each of the listed positions. */
    static final class Faulty extends Reader {
        final String text;
        final int step;
        final Set<Integer> faults;
        int at;

        Faulty(String text, int step, Set<Integer> faults) {
            this.text = text;
            this.step = step;
            this.faults = faults;
        }

        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            if (faults.remove(at)) {
                throw new IOException("fault at " + at);
            }
            if (at == text.length()) {
                return -1;
            }
            int got = Math.min(Math.min(len, step), text.length() - at);
            text.getChars(at, at + got, cbuf, off);
            at += got;
            return got;
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    static void throwingSources() throws IOException {
        Random random = new Random(11);
        hash = 0;
        int thrown = 0;
        for (int round = 0; round < 3_000; round++) {
            String text = text(random);
            Set<Integer> faults = new HashSet<>();
            for (int i = 0; i < 3; i++) {
                faults.add(random.nextInt(text.length() + 1));
            }
            LineNumberReader reader =
                    new LineNumberReader(new Faulty(text, 1 + random.nextInt(4), faults), 1 + random.nextInt(9));
            char[] into = new char[12];
            for (int step = 0; step < 50; step++) {
                try {
                    int got = reader.read(into, 0, 1 + random.nextInt(into.length));
                    mix(got);
                    for (int i = 0; i < got; i++) {
                        mix(into[i]);
                    }
                } catch (IOException e) {
                    thrown++;
                    mix(e.getMessage().hashCode());
                }
                mix(reader.getLineNumber());
            }
        }
        System.out.println("throwing " + thrown + " " + hash);
    }
}
