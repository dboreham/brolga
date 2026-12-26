import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** The supported charsets: parameters, aliases, malformed input, coder states and results. */
public class Charsets {
    public static void main(String[] args) throws Exception {
        P13.main(args);
        Averages.main(args);
        Flushes.main(args);
        TrailingSurrogate.run();
        Replacements.run();
        NewDecoders.main(args);
        // P14 ends with an uncaught exception, so it runs last.
        P14.main(args);
    }

    /** What a program's own decoder sees when its encoder checks a replacement. */
    static class Replacements {
        static final StringBuilder LOG = new StringBuilder();
        // Set once the encoder is made, so that the constructor's own check is left out.
        static boolean checking;
        static float perByte = 1.5f;
        static int behaviour;
        static int failingActions;

        static final Charset OWN = new Charset("x-replacements", null) {
            public boolean contains(Charset cs) { return false; }
            public CharsetEncoder newEncoder() { return null; }

            public CharsetDecoder newDecoder() {
                LOG.append("newDecoder ");
                return new CharsetDecoder(this, 1, perByte) {
                    protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                        LOG.append("decodeLoop(" + in.remaining() + ", " + out.remaining() + ") ");
                        switch (behaviour) {
                            case 1: return CoderResult.OVERFLOW;
                            case 2: return CoderResult.UNDERFLOW;
                            case 3: return CoderResult.unmappableForLength(1);
                            case 4: throw new UnsupportedOperationException("loop");
                            default:
                                in.position(in.limit());
                                return CoderResult.UNDERFLOW;
                        }
                    }

                    protected CoderResult implFlush(CharBuffer out) {
                        LOG.append("implFlush ");
                        throw new UnsupportedOperationException("flush");
                    }

                    protected void implReset() { LOG.append("implReset "); }

                    protected void implOnMalformedInput(CodingErrorAction action) {
                        LOG.append("malformed=" + action + " ");
                        if (failingActions > 0) {
                            failingActions--;
                            throw new IllegalStateException("actions");
                        }
                    }

                    protected void implOnUnmappableCharacter(CodingErrorAction action) {
                        LOG.append("unmappable=" + action + " ");
                    }
                };
            }
        };

        static CharsetEncoder encoder() {
            checking = false;
            CharsetEncoder encoder = new CharsetEncoder(OWN, 1, 8, new byte[] {'?'}) {
                public boolean isLegalReplacement(byte[] r) { return !checking || super.isLegalReplacement(r); }
                protected CoderResult encodeLoop(CharBuffer in, ByteBuffer out) { return CoderResult.UNDERFLOW; }
            };
            checking = true;
            return encoder;
        }

        static void check(CharsetEncoder encoder, byte[] replacement) {
            String result;
            try {
                result = String.valueOf(encoder.isLegalReplacement(replacement));
            } catch (NullPointerException e) {
                result = "NullPointerException";
            } catch (Throwable e) {
                result = e.getClass().getName() + ": " + e.getMessage();
            }
            System.out.println("replacement " + behaviour + " " + result + " | " + LOG);
            LOG.setLength(0);
        }

        static void run() {
            CharsetEncoder encoder = encoder();
            failingActions = 1;
            check(encoder, new byte[1]);
            for (behaviour = 0; behaviour <= 4; behaviour++) {
                check(encoder, new byte[3]);
            }
            behaviour = 0;
            check(encoder, new byte[0]);
            check(encoder, null);
            check(encoder(), new byte[5]);
            for (String name : new String[] {"ISO-8859-1", "US-ASCII", "UTF-8", "UTF-16", "UTF-16BE", "UTF-16LE"}) {
                CharsetEncoder built = Charset.forName(name).newEncoder();
                StringBuilder line = new StringBuilder(name);
                for (byte[] replacement : new byte[][] {null, {}, {'?'}, {(byte) 0x80}, {0, '?'}}) {
                    try {
                        line.append(' ').append(built.isLegalReplacement(replacement));
                    } catch (NullPointerException e) {
                        line.append(" NullPointerException");
                    }
                }
                System.out.println(line);
            }
        }
    }

    /** The replacement for input that only the last call can reject is kept when the output has to grow. */
    static class TrailingSurrogate {
        static void run() {
            for (int length = 0; length <= 3; length++) {
                String text = "a".repeat(length) + "\ud800";
                for (String name : new String[] {"UTF-16", "UTF-16BE", "UTF-16LE", "UTF-8", "US-ASCII", "ISO-8859-1"}) {
                    Charset charset = Charset.forName(name);
                    ByteBuffer encoded = charset.encode(text);
                    byte[] bytes = new byte[encoded.remaining()];
                    encoded.get(bytes);
                    System.out.println(name + " " + length + " " + Arrays.toString(text.getBytes(charset)) + " " + Arrays.toString(bytes));
                }
            }
        }
    }

    /** What a one-call decode or encode does with each result flush can return. */
    static class Flushes {
        static final Charset OWN = new Charset("x-flushes", null) {
            public boolean contains(Charset cs) { return false; }
            public CharsetDecoder newDecoder() { return null; }
            public CharsetEncoder newEncoder() { return null; }
        };

        static CharsetDecoder decoder(CoderResult[] flushes) {
            return new CharsetDecoder(OWN, 1, 1) {
                int n;

                protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                    while (in.hasRemaining()) {
                        if (!out.hasRemaining()) {
                            return CoderResult.OVERFLOW;
                        }
                        out.put((char) in.get());
                    }
                    return CoderResult.UNDERFLOW;
                }

                protected CoderResult implFlush(CharBuffer out) {
                    return n < flushes.length ? flushes[n++] : CoderResult.UNDERFLOW;
                }
            };
        }

        static CharsetEncoder encoder(CoderResult[] flushes) {
            return new CharsetEncoder(OWN, 1, 1, new byte[] {'?'}) {
                int n;

                public boolean isLegalReplacement(byte[] r) { return true; }

                protected CoderResult encodeLoop(CharBuffer in, ByteBuffer out) {
                    while (in.hasRemaining()) {
                        if (!out.hasRemaining()) {
                            return CoderResult.OVERFLOW;
                        }
                        out.put((byte) in.get());
                    }
                    return CoderResult.UNDERFLOW;
                }

                protected CoderResult implFlush(ByteBuffer out) {
                    return n < flushes.length ? flushes[n++] : CoderResult.UNDERFLOW;
                }
            };
        }

        public static void main(String[] args) {
            CoderResult[][] cases = {
                {CoderResult.malformedForLength(1)}, {CoderResult.unmappableForLength(2)},
                {CoderResult.OVERFLOW, CoderResult.malformedForLength(3)}, {CoderResult.OVERFLOW, CoderResult.OVERFLOW},
            };
            for (int i = 0; i < cases.length; i++) {
                try {
                    System.out.println("decode flush " + i + ": " + decoder(cases[i]).decode(ByteBuffer.wrap(new byte[] {65, 66})));
                } catch (CharacterCodingException e) {
                    System.out.println("decode flush " + i + ": " + e);
                }
                try {
                    System.out.println("encode flush " + i + ": " + encoder(cases[i]).encode(CharBuffer.wrap("AB")).remaining());
                } catch (CharacterCodingException e) {
                    System.out.println("encode flush " + i + ": " + e);
                }
            }
        }
    }

    /** Coders that declare an average below one unit, and empty input. */
    static class Averages {
        static class Encoder extends CharsetEncoder {
            final int trailer;
            int left;

            Encoder(float average, int trailer) {
                super(StandardCharsets.UTF_8, average, 100f);
                this.trailer = trailer;
            }

            protected CoderResult encodeLoop(CharBuffer in, ByteBuffer out) {
                while (in.hasRemaining()) {
                    if (!out.hasRemaining()) {
                        return CoderResult.OVERFLOW;
                    }
                    in.get();
                    out.put((byte) 'a');
                }
                return CoderResult.UNDERFLOW;
            }

            protected CoderResult implFlush(ByteBuffer out) {
                for (; left > 0; left--) {
                    if (!out.hasRemaining()) {
                        return CoderResult.OVERFLOW;
                    }
                    out.put((byte) 'f');
                }
                return CoderResult.UNDERFLOW;
            }

            protected void implReset() {
                System.out.println("encoder reset");
                left = trailer;
            }
        }

        static class Decoder extends CharsetDecoder {
            boolean done;

            Decoder(float average) {
                super(StandardCharsets.UTF_8, average, 100f);
            }

            protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                while (in.hasRemaining()) {
                    if (!out.hasRemaining()) {
                        return CoderResult.OVERFLOW;
                    }
                    in.get();
                    out.put('a');
                }
                return CoderResult.UNDERFLOW;
            }

            protected CoderResult implFlush(CharBuffer out) {
                if (!done) {
                    if (!out.hasRemaining()) {
                        return CoderResult.OVERFLOW;
                    }
                    out.put('f');
                    done = true;
                }
                return CoderResult.UNDERFLOW;
            }

            protected void implReset() {
                System.out.println("decoder reset");
                done = false;
            }
        }

        public static void main(String[] args) throws Exception {
            for (float average : new float[] {0.01f, 0.5f, 1f}) {
                for (int n : new int[] {0, 1, 2, 17}) {
                    ByteBuffer bytes = new Encoder(average, 3).encode(CharBuffer.wrap("q".repeat(n)));
                    System.out.println("encode " + average + " " + n + ": " + new String(bytes.array(), 0, bytes.limit()));
                    System.out.println("decode " + average + " " + n + ": " + new Decoder(average).decode(ByteBuffer.wrap(new byte[n])));
                }
            }
        }
    }

    static class P13 {
        static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16)); return s.toString(); }
        static String esc(String s) { StringBuilder b = new StringBuilder(); for (char c : s.toCharArray()) { if (c >= 0x20 && c < 0x7f) b.append(c); else { String h = Integer.toHexString(c); b.append("\\u").append("0000".substring(h.length())).append(h); } } return b.toString(); }
        static StringBuilder log = new StringBuilder();
        public static void main(String[] args) throws Exception {
            for (Charset cs : new Charset[] {StandardCharsets.UTF_8, StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1, StandardCharsets.UTF_16, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE}) {
                CharsetEncoder e = cs.newEncoder(); CharsetDecoder d = cs.newDecoder();
                System.out.println(cs + " enc avg=" + e.averageBytesPerChar() + " max=" + e.maxBytesPerChar() + " repl=" + hex(e.replacement()) + " dec avg=" + d.averageCharsPerByte() + " max=" + d.maxCharsPerByte() + " repl=" + esc(d.replacement()));
                System.out.println("  aliases=" + new TreeSet<>(cs.aliases()) + " display=" + cs.displayName() + " canEncode=" + cs.canEncode() + " registered=" + cs.isRegistered() + " hash=" + cs.hashCode());
                System.out.println("  encode=" + hex("aé€😀\ud800z".getBytes(cs)) + " canEncode(e9)=" + e.canEncode('é') + " canEncode(hi)=" + e.canEncode('\ud800'));
                System.out.println("  decode bad=" + esc(new String(new byte[] {(byte) 0xff, (byte) 0xfe, 0x41, (byte) 0x80}, cs)));
            }
            byte[][] shapes = {
                {(byte) 0xc3}, {(byte) 0xc3, 0x41}, {(byte) 0xe2, (byte) 0x82}, {(byte) 0xe2, (byte) 0x82, 0x41}, {(byte) 0xf0, (byte) 0x9f, (byte) 0x98},
                {(byte) 0xf0, (byte) 0x9f, (byte) 0x98, 0x41}, {(byte) 0xc0, (byte) 0x80}, {(byte) 0xc1, (byte) 0xbf}, {(byte) 0xe0, (byte) 0x80, (byte) 0x80},
                {(byte) 0xe0, (byte) 0x9f, (byte) 0xbf}, {(byte) 0xf0, (byte) 0x80, (byte) 0x80, (byte) 0x80}, {(byte) 0xf0, (byte) 0x8f, (byte) 0xbf, (byte) 0xbf},
                {(byte) 0xed, (byte) 0xa0, (byte) 0x80}, {(byte) 0xed, (byte) 0xbf, (byte) 0xbf}, {(byte) 0xed, (byte) 0xa0, (byte) 0xbd, (byte) 0xed, (byte) 0xb8, (byte) 0x80},
                {(byte) 0xf4, (byte) 0x90, (byte) 0x80, (byte) 0x80}, {(byte) 0xf5, (byte) 0x80, (byte) 0x80, (byte) 0x80}, {(byte) 0xf8, (byte) 0x88, (byte) 0x80, (byte) 0x80, (byte) 0x80},
                {(byte) 0xff}, {(byte) 0x80}, {(byte) 0x80, (byte) 0x80, 0x41}, {(byte) 0xc3, (byte) 0xc3, (byte) 0xa9}, {(byte) 0xe2, (byte) 0x28, (byte) 0xa1},
                {(byte) 0xf0, (byte) 0x28, (byte) 0x8c, (byte) 0xbc}, {(byte) 0xf0, (byte) 0x90, (byte) 0x28, (byte) 0xbc}, {(byte) 0xf4, (byte) 0x8f, (byte) 0xbf, (byte) 0xbf}
            };
            for (byte[] s : shapes) {
                String viaString = new String(s, StandardCharsets.UTF_8);
                Reader r = new InputStreamReader(new ByteArrayInputStream(s), StandardCharsets.UTF_8);
                StringBuilder sb = new StringBuilder(); int c; while ((c = r.read()) != -1) sb.append((char) c);
                String report;
                try { StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(s)); report = "ok"; } catch (CharacterCodingException e) { report = e.getClass().getSimpleName() + ":" + e.getMessage(); }
                CoderResult cr = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(s), CharBuffer.allocate(16), true);
                System.out.println(hex(s) + " -> " + esc(viaString) + " reader=" + esc(sb.toString()) + " " + report + " cr=" + cr);
            }
            for (Charset cs : new Charset[] {StandardCharsets.UTF_16, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE}) {
                byte[][] u = {{(byte) 0xfe, (byte) 0xff, 0, 0x41}, {(byte) 0xff, (byte) 0xfe, 0x41, 0}, {0, 0x41, 0}, {(byte) 0xd8, 0x3d, 0, 0x41}, {(byte) 0xdc, 0, 0, 0x41}, {(byte) 0xd8, 0x3d}, {0x3d, (byte) 0xd8, 0x41, 0}, {(byte) 0xfe, (byte) 0xff, (byte) 0xfe, (byte) 0xff}};
                for (byte[] s : u) System.out.println(cs + " " + hex(s) + " -> " + esc(new String(s, cs)));
                System.out.println(cs + " enc empty=" + hex("".getBytes(cs)) + " lone=" + hex("\udc00".getBytes(cs)));
            }
            System.out.println(esc(new String(new byte[] {(byte) 0x80, (byte) 0xff, 0x41}, StandardCharsets.US_ASCII)) + " " + hex("éĀ".getBytes(StandardCharsets.ISO_8859_1)));
            CharsetEncoder e = StandardCharsets.US_ASCII.newEncoder();
            try { e.encode(CharBuffer.wrap("aé")); } catch (CharacterCodingException x) { System.out.println(x.getClass().getSimpleName() + ":" + x.getMessage()); }
            try { StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap("a\ud800")); } catch (CharacterCodingException x) { System.out.println(x.getClass().getSimpleName() + ":" + x.getMessage()); }
            try { StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap("a\ud800b")); } catch (CharacterCodingException x) { System.out.println(x.getClass().getSimpleName() + ":" + x.getMessage()); }
            System.out.println(StandardCharsets.UTF_8.encode("hé").remaining() + " " + StandardCharsets.UTF_8.decode(ByteBuffer.wrap(new byte[] {0x68, (byte) 0xc3})));
            InputStream in = new InputStream() {
                int n = 0;
                public int read() { log.append(" r1"); return n++ < 20000 ? 'a' : -1; }
                public int read(byte[] b, int off, int len) { log.append(" r" + len); if (n >= 20000) return -1; int k = Math.min(len, 20000 - n); n += k; for (int i = 0; i < k; i++) b[off + i] = 'a'; return k; }
                public int available() { log.append(" av"); return 0; }
            };
            Reader r = new InputStreamReader(in, StandardCharsets.UTF_8);
            r.read(); System.out.println("isr read():" + log); log.setLength(0);
            r.read(new char[100]); System.out.println("isr read(100):" + log); log.setLength(0);
            r.read(new char[30000]); System.out.println("isr read(30000):" + log); log.setLength(0);
            System.out.println(r.ready() + ":" + log); log.setLength(0);
            byte[] text = "caf\u00e9 \u20ac\ud83d\ude00!".getBytes(StandardCharsets.UTF_8);
            byte[][] split = {text, {0x41, (byte) 0xe2, (byte) 0x82}, "a\u00e9\ud83d\ude00".getBytes(StandardCharsets.UTF_16)};
            Charset[] splitCs = {StandardCharsets.UTF_8, StandardCharsets.UTF_8, StandardCharsets.UTF_16};
            for (int i = 0; i < split.length; i++) {
                byte[] bytes = split[i];
                InputStream oneByte = new InputStream() {
                    int at = 0;
                    public int read() { return at < bytes.length ? bytes[at++] & 0xff : -1; }
                    public int read(byte[] b, int off, int len) { if (at >= bytes.length) return -1; if (len == 0) return 0; b[off] = bytes[at++]; return 1; }
                };
                Reader sr = new InputStreamReader(oneByte, splitCs[i]);
                StringBuilder got = new StringBuilder();
                char[] two = new char[2];
                int k;
                while ((k = sr.read(two)) != -1) got.append(k).append(':').append(esc(new String(two, 0, k))).append(' ');
                System.out.println("one byte per read " + splitCs[i] + ": " + got);
            }
        }
    }

    static class P14 {
        public static void main(String[] args) throws Exception {
            Charset[] all = {StandardCharsets.UTF_8, StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1, StandardCharsets.UTF_16, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE};
            for (Charset a : all) { StringBuilder s = new StringBuilder(a + ":"); for (Charset b : all) s.append(a.contains(b) ? " 1" : " 0"); System.out.println(s); }
            for (String n : new String[] {"utf-8", "UTF_8", "Utf8", " UTF-8", "", "x-foo", "a+b", "1a"}) {
                try { System.out.println("[" + n + "] " + Charset.isSupported(n) + " " + Charset.forName(n, StandardCharsets.US_ASCII)); } catch (Exception e) { System.out.println("[" + n + "] " + e); }
            }
            try { Charset.forName(null); } catch (Exception e) { System.out.println(e); }
            try { Charset.isSupported(null); } catch (Exception e) { System.out.println(e); }
            try { Charset.forName("nope"); } catch (Exception e) { System.out.println(e + " " + ((UnsupportedCharsetException) e).getCharsetName()); }
            try { Charset.forName("a b"); } catch (Exception e) { System.out.println(e + " " + ((IllegalCharsetNameException) e).getCharsetName()); }
            System.out.println(StandardCharsets.UTF_8.equals(Charset.forName("utf8")) + " " + StandardCharsets.UTF_8.compareTo(StandardCharsets.US_ASCII) + " " + Charset.defaultCharset());
            CharsetEncoder e = StandardCharsets.UTF_8.newEncoder();
            System.out.println(e.isLegalReplacement(new byte[] {(byte) 0xff}) + " " + e.isLegalReplacement(new byte[] {'?'}) + " " + e.malformedInputAction() + " " + e.unmappableCharacterAction());
            try { e.replaceWith(new byte[] {1, 2, 3, 4}); } catch (Exception x) { System.out.println(x); }
            try { e.replaceWith(new byte[0]); } catch (Exception x) { System.out.println(x); }
            e.replaceWith(new byte[] {'a', 'b', 'c'}); System.out.println(new String(e.replacement()));
            CharsetDecoder d = StandardCharsets.UTF_8.newDecoder();
            CharBuffer out = CharBuffer.allocate(10);
            System.out.println(d.decode(ByteBuffer.wrap(new byte[] {0x41, (byte) 0xe2, (byte) 0x82}), out, false) + " pos=" + out.position());
            try { d.decode(ByteBuffer.wrap(new byte[] {0x41})); } catch (Exception x) { System.out.println("decode mid " + x); }
            d.reset();
            System.out.println(d.decode(ByteBuffer.wrap(new byte[] {0x41, (byte) 0xe2, (byte) 0x82}), out, true) + " pos=" + out.position());
            System.out.println(d.flush(out) + " " + d.isAutoDetecting());
            try { d.decode(ByteBuffer.wrap(new byte[] {0x41}), out, false); } catch (Exception x) { System.out.println("after flush " + x); }
            CoderResult r = CoderResult.malformedForLength(2);
            System.out.println(r + " " + r.isError() + " " + r.length() + " " + (r == CoderResult.malformedForLength(2)) + " " + CoderResult.unmappableForLength(3) + " " + CoderResult.OVERFLOW + " " + CoderResult.UNDERFLOW);
            try { CoderResult.UNDERFLOW.length(); } catch (Exception x) { System.out.println(x); }
            try { CoderResult.malformedForLength(0); } catch (Exception x) { System.out.println(x); }
            try { r.throwException(); } catch (Exception x) { System.out.println(x); }
            try { CoderResult.OVERFLOW.throwException(); } catch (Exception x) { System.out.println(x); }
            try { CoderResult.UNDERFLOW.throwException(); } catch (Exception x) { System.out.println(x); }
            CharsetDecoder dr = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).replaceWith("#");
            System.out.println(dr.decode(ByteBuffer.wrap(new byte[] {0x41, (byte) 0xff, 0x42})));
            CharsetDecoder di = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.IGNORE);
            System.out.println(di.decode(ByteBuffer.wrap(new byte[] {0x41, (byte) 0xff, 0x42, (byte) 0xe2})));
            CharsetEncoder ea = StandardCharsets.US_ASCII.newEncoder();
            ByteBuffer bo = ByteBuffer.allocate(10);
            System.out.println(ea.encode(CharBuffer.wrap("aé😀b"), bo, true) + " " + bo.position());
            System.out.println(StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap("a\ud83d"), bo.clear(), false) + " " + bo.position());
            System.out.println(StandardCharsets.UTF_16.newEncoder().encode(CharBuffer.wrap("ab")).remaining() + " " + StandardCharsets.UTF_16.newEncoder().encode(CharBuffer.wrap("")).remaining());
            CharsetEncoder u16 = StandardCharsets.UTF_16.newEncoder(); ByteBuffer b16 = ByteBuffer.allocate(20);
            u16.encode(CharBuffer.wrap("a"), b16, false); u16.encode(CharBuffer.wrap("b"), b16, true); u16.flush(b16); System.out.println("u16 two calls " + b16.position());
            u16.reset(); b16.clear(); u16.encode(CharBuffer.wrap("a"), b16, true); System.out.println("u16 after reset " + b16.position());
            CharsetDecoder d16 = StandardCharsets.UTF_16.newDecoder(); CharBuffer c16 = CharBuffer.allocate(10);
            d16.decode(ByteBuffer.wrap(new byte[] {(byte) 0xff, (byte) 0xfe}), c16, false); d16.decode(ByteBuffer.wrap(new byte[] {0x41, 0}), c16, true); System.out.println("d16 split bom " + c16.flip());
            System.out.println(StandardCharsets.UTF_16.newDecoder().decode(ByteBuffer.wrap(new byte[] {(byte) 0xfe})).length());
        }
    }

    /** A new decoder sets its replacement through replaceWith. */
    static final class NewDecoders {
        static final class Telling extends CharsetDecoder {
            Telling(float max) {
                super(StandardCharsets.UTF_8, 0.5f, max);
            }

            protected void implReplaceWith(String replacement) {
                System.out.println("told " + (int) replacement.charAt(0) + " " + replacement.length() + " "
                        + (int) replacement().charAt(0) + " " + maxCharsPerByte() + " " + malformedInputAction());
            }

            protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
                return CoderResult.UNDERFLOW;
            }
        }

        public static void main(String[] args) {
            for (float max : new float[] {2, 1, 0.5f, 0}) {
                try {
                    new Telling(max);
                    System.out.println("decoder of " + max + " made");
                } catch (IllegalArgumentException e) {
                    System.out.println("decoder of " + max + ": " + e.getClass().getSimpleName()
                            + (max > 0 ? " " + e.getMessage() : ""));
                }
            }
        }
    }
}
