import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * java.util.Base64: the basic, URL and MIME encoders and decoders, padding, line wrapping, the
 * buffer forms, and the decoder's errors. An implicit NullPointerException prints without its
 * message.
 */
public class Base64Codec {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            Object result = step.run();
            if (result instanceof byte[] b) {
                result = Arrays.toString(b);
            }
            System.out.println(label + ": " + result);
        } catch (Exception e) {
            boolean implicit = e instanceof NullPointerException && (e.getMessage() == null || e.getMessage().startsWith("Cannot "));
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    static String text(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    static String visible(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n");
    }

    static byte[] range(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) (i * 37 + 11);
        }
        return b;
    }

    static String buffer(ByteBuffer b) {
        return "pos=" + b.position() + " lim=" + b.limit() + " cap=" + b.capacity() + " " + text(Arrays.copyOfRange(b.array(), b.position(), b.limit()));
    }

    public static void main(String[] args) {
        Base64.Encoder enc = Base64.getEncoder();
        Base64.Decoder dec = Base64.getDecoder();
        for (String s : new String[] {"", "f", "fo", "foo", "foob", "fooba", "foobar"}) {
            show("encode " + s, () -> enc.encodeToString(bytes(s)) + " " + enc.withoutPadding().encodeToString(bytes(s)));
        }
        show("encode all bytes", () -> {
            byte[] all = new byte[256];
            for (int i = 0; i < 256; i++) {
                all[i] = (byte) i;
            }
            String e = enc.encodeToString(all);
            String u = Base64.getUrlEncoder().encodeToString(all);
            return e.length() + " " + e.hashCode() + " " + e.substring(320) + " | " + u.substring(320) + " " + Arrays.equals(dec.decode(e), all)
                    + Arrays.equals(Base64.getUrlDecoder().decode(u), all);
        });
        show("encode bytes", () -> text(enc.encode(bytes("hello world"))));
        show("encode into", () -> {
            byte[] dst = new byte[10];
            int n = enc.encode(bytes("abcd"), dst);
            return n + " " + text(dst);
        });
        show("encode into small", () -> enc.encode(bytes("abcd"), new byte[7]));
        show("encode buffer", () -> {
            ByteBuffer src = ByteBuffer.wrap(bytes("xxhixx"), 2, 2);
            ByteBuffer out = enc.encode(src);
            return buffer(out) + " src pos=" + src.position();
        });
        show("encode null", () -> enc.encode((byte[]) null));
        show("url encode", () -> Base64.getUrlEncoder().encodeToString(new byte[] {(byte) 0xfb, (byte) 0xff, (byte) 0xfe}) + " "
                + enc.encodeToString(new byte[] {(byte) 0xfb, (byte) 0xff, (byte) 0xfe}));
        show("url without padding", () -> Base64.getUrlEncoder().withoutPadding().encodeToString(bytes("ab")));
        show("mime short", () -> visible(Base64.getMimeEncoder().encodeToString(bytes("short"))));
        show("mime long", () -> visible(Base64.getMimeEncoder().encodeToString(range(120))));
        show("mime exact line", () -> visible(Base64.getMimeEncoder().encodeToString(range(57))));
        show("mime custom", () -> visible(Base64.getMimeEncoder(10, bytes("|")).encodeToString(range(20))));
        show("mime custom rounds down", () -> visible(Base64.getMimeEncoder(11, bytes("\n")).encodeToString(range(20))));
        show("mime custom tiny", () -> visible(Base64.getMimeEncoder(3, bytes("\n")).encodeToString(range(20))));
        show("mime custom no separator", () -> visible(Base64.getMimeEncoder(8, new byte[0]).encodeToString(range(12))));
        show("mime without padding", () -> visible(Base64.getMimeEncoder(4, bytes("\r\n")).withoutPadding().encodeToString(range(7))));
        show("mime bad separator", () -> Base64.getMimeEncoder(10, bytes("A")));
        show("mime bad separator equals", () -> Base64.getMimeEncoder(10, bytes("=")));
        show("mime null separator", () -> Base64.getMimeEncoder(10, null));

        for (String s : new String[] {"", "Zg==", "Zg", "Zm8=", "Zm8", "Zm9v", "Zm9vYg==", "Zm9vYmFy"}) {
            show("decode " + s, () -> text(dec.decode(s)));
        }
        show("decode bytes", () -> text(dec.decode(bytes("aGVsbG8="))));
        show("decode into", () -> {
            byte[] dst = new byte[6];
            int n = dec.decode(bytes("aGk="), dst);
            return n + " " + Arrays.toString(dst);
        });
        show("decode into small", () -> dec.decode(bytes("aGVsbG8="), new byte[4]));
        show("decode buffer", () -> {
            ByteBuffer src = ByteBuffer.wrap(bytes("..aGk=.."), 2, 4);
            ByteBuffer out = dec.decode(src);
            return buffer(out) + " src pos=" + src.position();
        });
        show("decode bad buffer", () -> {
            ByteBuffer src = ByteBuffer.wrap(bytes("a$Gk"));
            try {
                return dec.decode(src);
            } catch (IllegalArgumentException e) {
                return e.getMessage() + " src pos=" + src.position();
            }
        });
        show("decode illegal char", () -> dec.decode("ab$d"));
        show("decode illegal high char", () -> dec.decode("ab\u00e9d"));
        show("decode illegal url char", () -> dec.decode("ab-_"));
        show("decode url chars", () -> Base64.getUrlDecoder().decode("-_-_"));
        show("decode basic in url", () -> Base64.getUrlDecoder().decode("+/+/"));
        show("decode single char", () -> dec.decode("Q"));
        show("decode five chars", () -> dec.decode("QUJDR"));
        show("decode extra padding", () -> dec.decode("Zg==="));
        show("decode padding inside", () -> dec.decode("Zg==Zg=="));
        show("decode one padding where two", () -> dec.decode("Zg="));
        show("decode lone padding", () -> dec.decode("="));
        show("decode padding first", () -> dec.decode("=Zg="));
        show("decode padding after three", () -> dec.decode("Zm9=="));
        show("decode non-zero trailing bits", () -> Arrays.toString(dec.decode("Zh==")) + " " + Arrays.toString(dec.decode("Zm9=")));
        show("decode whitespace", () -> dec.decode("Zm9v\nYmFy"));
        show("decode null", () -> dec.decode((String) null));
        show("mime decode", () -> text(Base64.getMimeDecoder().decode("Zm9v\r\nYmFy")));
        show("mime decode junk", () -> text(Base64.getMimeDecoder().decode("Zm$9v*Ym~Fy!")));
        show("mime decode high junk", () -> text(Base64.getMimeDecoder().decode("Zm9v\u00e9YmFy")));
        show("mime decode after padding", () -> text(Base64.getMimeDecoder().decode("Zg==\r\nignored")));
        show("mime decode padding junk", () -> text(Base64.getMimeDecoder().decode("Zg=*=")));
        show("mime decode bad tail", () -> Base64.getMimeDecoder().decode("Zm9vY"));
        show("mime decode no padding", () -> text(Base64.getMimeDecoder().decode("Zm9vYg")));
        show("mime round trip", () -> Arrays.equals(Base64.getMimeDecoder().decode(Base64.getMimeEncoder().encode(range(500))), range(500)));
        show("round trips", () -> {
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < 40; n++) {
                byte[] b = range(n);
                boolean ok = Arrays.equals(dec.decode(enc.encode(b)), b)
                        && Arrays.equals(dec.decode(enc.withoutPadding().encode(b)), b)
                        && Arrays.equals(Base64.getUrlDecoder().decode(Base64.getUrlEncoder().encodeToString(b)), b);
                sb.append(ok ? '.' : 'x');
            }
            return sb;
        });
        for (String s : new String[] {"Zg=A", "==", "Zm9=A", "Zm9vZ", "Zm9v=", "Zm9vZg=", "A===", "AA=", "\u0100AA", "QQ", "QQ=", "QUI",
                "QQ==QQ", "AB=C", "ABC=D", "Z=", "Zm9v====", "QUJDRA="}) {
            show("basic edge " + visible(s), () -> dec.decode(s));
        }
        for (String s : new String[] {"Q", "=", "*", "*Q", "Zg==x", "Zg==\r\n=", "Zg=\r\n=", "Zm9=x", "Zm9v=", "Q*", "=Zg=", "Zg==*x", "Zm9=**Zm",
                "Zm9v=x", "Q=", "*=", "**Q**", "Zg**==", "Zg*=*=", "Zg==Zm9v"}) {
            show("mime edge " + visible(s), () -> Base64.getMimeDecoder().decode(s));
        }
        String[][] sized = {{"m", "Zm9v****", "3"}, {"b", "$$$$", "1"}, {"b", "$$$$$$$$", "6"}, {"m", "Zm9vZg==", "2"}, {"m", "Zm9vZg**", "2"},
                {"b", "Zm9vZg==", "3"}, {"b", "Zm9vZg", "3"}, {"b", "QUJDR", "3"}, {"m", "Q", "0"}, {"b", "Zg==", "1"}, {"b", "Zg=", "1"},
                {"b", "Q", "0"}, {"m", "Zg==Zm9v", "1"}, {"b", "", "0"}};
        for (String[] c : sized) {
            Base64.Decoder d = c[0].equals("m") ? Base64.getMimeDecoder() : dec;
            show("decode " + c[0] + " " + c[1] + " into " + c[2], () -> d.decode(bytes(c[1]), new byte[Integer.parseInt(c[2])]));
        }
        show("decode slice index", () -> dec.decode(ByteBuffer.wrap(bytes("..Zg==x")).slice(2, 5)));
        show("decode read-only buffer", () -> {
            ByteBuffer src = ByteBuffer.wrap(bytes("Zm9v")).asReadOnlyBuffer();
            return buffer(ByteBuffer.wrap(dec.decode(src).array())) + " src pos=" + src.position();
        });
        show("mime encode buffer", () -> buffer(Base64.getMimeEncoder().encode(ByteBuffer.wrap(range(60)))).length());
        show("mime lines", () -> Base64.getMimeEncoder().encodeToString(range(114)).length() + " " + Base64.getMimeEncoder(-5, bytes("\n")).encodeToString(range(60)).length()
                + " " + Base64.getMimeEncoder(Integer.MAX_VALUE, bytes("\n")).encodeToString(range(60)).length());
        show("mime separators", () -> {
            StringBuilder sb = new StringBuilder();
            for (String sep : new String[] {"-", "_", "\u00ff", "+", "\nz", "\t"}) {
                try {
                    Base64.getMimeEncoder(8, bytes(sep));
                    sb.append(" ok");
                } catch (IllegalArgumentException e) {
                    sb.append(' ').append(e.getMessage());
                }
            }
            return sb;
        });
        show("mime short line bad separator", () -> Base64.getMimeEncoder(2, bytes("A")));
        show("encode empty into empty", () -> enc.encode(new byte[0], new byte[0]));
        // tests/probes/Base64Decode.java: what reaches the destination before an error, and the index
        // when other bytes stand between the padding and what follows it.
        for (String s : new String[] {"QUI=**x", "QQ==**x", "QQ==\r\n\r\nQQ", "QQ====", "QQ=\r\n=", "QUJD=x", "QUJDQ=", "QUJDQQ=x",
                "QUJDQUI=x", "QUJDQUJD*", "QU*JD", "Q\r\nU\r\nJ\r\nD", "Q*=", "*="}) {
            for (Base64.Decoder d : new Base64.Decoder[] {dec, Base64.getMimeDecoder()}) {
                byte[] dst = bytes("............");
                show("decode kept " + visible(s), () -> d.decode(bytes(s), dst));
                System.out.println("  " + text(dst));
            }
        }
        // A byte that is no digit at each place in a long input, in and between units.
        String unbroken = enc.encodeToString(range(31));
        for (String extra : new String[] {"", "\n", "\r\n", "*", "=", "==", "\u00e9"}) {
            for (Base64.Decoder d : new Base64.Decoder[] {dec, Base64.getMimeDecoder()}) {
                StringBuilder outcomes = new StringBuilder();
                for (int at = 0; at <= unbroken.length(); at++) {
                    String s = unbroken.substring(0, at) + extra + unbroken.substring(at);
                    byte[] dst = new byte[40];
                    try {
                        int n = d.decode(bytes(s), dst);
                        outcomes.append(n).append(' ').append(Arrays.hashCode(dst));
                    } catch (IllegalArgumentException e) {
                        outcomes.append(e.getMessage()).append(' ').append(Arrays.hashCode(dst));
                    }
                    outcomes.append("; ");
                }
                System.out.println("decode with " + visible(extra) + " anywhere: " + outcomes);
            }
        }
        // Pad counts after each unit length, the bits left over, and the URL decoder's ending.
        Base64.Decoder[] all = {dec, Base64.getUrlDecoder(), Base64.getMimeDecoder()};
        for (String s : new String[] {"Q==", "Q===", "QQ===", "QQ===x", "QUI=\r\n=", "=x", "=QUJD", "QUJD=QUJD", "QR", "QR==",
                "Qf", "QUJ", "QUJ=", "-_8=", "-_8=x", "-_+=", "QU J=", "QUJD QQ== "}) {
            for (Base64.Decoder d : all) {
                byte[] dst = bytes("............");
                show("decode ending " + visible(s), () -> d.decode(bytes(s), dst));
                System.out.println("  " + Arrays.toString(dst));
            }
        }
        // What lies in the array beyond the buffer's limit is not read.
        for (String[] c : new String[][] {{"QQ=", "="}, {"QQ", "=="}, {"QUJ", "D"}, {"QUI", "="}, {"Q", "UJD"}, {"QQ==", "x"}}) {
            byte[] array = bytes(c[0] + c[1]);
            for (Base64.Decoder d : all) {
                show("decode limit " + c[0] + "|" + c[1], () -> d.decode(ByteBuffer.wrap(array, 0, c[0].length())).remaining());
            }
        }
        // The destination is the source array.
        for (String s : new String[] {"QUJDREVGR0hJSktM", "QUJD\r\nREVG\r\nRw==", "QUJDREVGRw==x", "QUJDREVG*"}) {
            for (Base64.Decoder d : all) {
                byte[] array = bytes(s);
                show("decode in place " + visible(s), () -> d.decode(array, array));
                System.out.println("  " + visible(text(array)));
            }
        }
        show("same instances", () -> (Base64.getEncoder() == Base64.getEncoder()) + " " + (Base64.getDecoder() == Base64.getDecoder()));
    }
}
