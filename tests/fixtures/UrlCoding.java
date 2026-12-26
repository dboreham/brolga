import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * URLEncoder and URLDecoder over every char, surrogate pairs and lone surrogates, charsets by
 * name and by object, names that are refused and escapes that are malformed. Large ranges print
 * one digest per group.
 */
public class UrlCoding {
    static final Charset[] CHARSETS = {
        StandardCharsets.UTF_8, StandardCharsets.UTF_16, StandardCharsets.ISO_8859_1,
        StandardCharsets.US_ASCII,
    };

    static final String[] NAMES = {
        "UTF-8", "utf-8", "UTF8", "UTF-16", "utf-16", "UTF-16BE", "UTF-16LE", "ISO-8859-1",
        "latin1", "US-ASCII", "ascii", "", "nope", "UTF 8", "bad name!", "-x", "\u00e9",
    };

    static final String[] ENCODED = {
        "", "a+b", "+", "%", "%1", "a%", "a%2", "%%", "%zz", "%1z", "%z1", "%+1", "%-1", "% 1",
        "%1 ", "%\uff11\uff12", "%\u06601", "%41%", "%41%4", "%41%zz", "%41zz%", "%u0041", "%41",
        "%4a%4A", "%C3%A9", "%c3%a9x", "%C3", "%C3+%A9", "%C3x%A9", "%FE%FF%00%41", "%00%41",
        "%FF%FE%41%00", "%ED%A0%80", "%F0%9F%98%80", "%E2%82", "%80", "+%2B+", "%20+", "a b",
        "\u00e9%41\u00e9", "\ud83d%41\ude00", "%00", "=&;/?:@#", "%3D%26",
    };

    static final String[] PLAIN = {
        "", " ", "a b c", "The string \u00fc@foo-bar", "a.b-c*d_e", "~!'()", "100%+1=?&#",
        "\ud800", "\udc00", "\ud800\ud800", "\udc00\ud800", "a\ud800", "\ud800a", "\ud800 \udc00",
        "\udc00\udc00", "x\ud83d\ude00y", "\u00e9\u00e9 \u00e9a\u00e9", "\0\1\u007f\u0080",
        "\ufeff\ufffe\uffff", "\u65e5\u672c \u8a9e",
    };

    static long digest = 0xcbf29ce484222325L;

    static void add(String line) {
        for (int i = 0; i < line.length(); i++) {
            digest = (digest ^ line.charAt(i)) * 0x100000001b3L;
        }
        digest = (digest ^ '\n') * 0x100000001b3L;
    }

    static void group(String label) {
        System.out.println(label + " " + Long.toHexString(digest));
    }

    static String encodeAll(String s) {
        StringBuilder out = new StringBuilder();
        for (Charset charset : CHARSETS) {
            String encoded = URLEncoder.encode(s, charset);
            out.append(encoded).append(' ').append(URLDecoder.decode(encoded, charset)).append('|');
        }
        return out.toString();
    }

    @SuppressWarnings("deprecation")
    static void defaults(String s) {
        String encoded = URLEncoder.encode(s);
        add(encoded + " " + URLDecoder.decode(encoded));
    }

    /** 1, or larger where the test thins the generated cases: a collection per allocation. */
    static int step() {
        String step = System.getenv("URI_STEP");
        return step == null ? 1 : Integer.parseInt(step);
    }

    static void everyChar() {
        int step = step();
        for (int c = 0; c <= 0xffff; c++) {
            if (c % step == 0) {
                oneChar(c);
            }
            if (c % 0x1000 == 0xfff) {
                group("chars to " + Integer.toHexString(c));
            }
        }
    }

    static void oneChar(int c) {
        String s = String.valueOf((char) c);
        add(encodeAll(s));
        add(encodeAll("a " + s + s + "*" + s));
        defaults(s);
        add(decoded(s, "UTF-8"));
        add(decoded("%" + s + "1", "UTF-8"));
        add(decoded("%1" + s, "UTF-8"));
    }

    static void everyByte() {
        for (int b = 0; b < 256; b++) {
            String escape = "%" + Character.forDigit(b >> 4, 16) + Character.forDigit(b & 15, 16);
            for (Charset charset : CHARSETS) {
                add(URLDecoder.decode(escape, charset));
                add(URLDecoder.decode(escape + "%41", charset));
                add(URLDecoder.decode("%C3" + escape, charset));
                add(URLDecoder.decode("%00" + escape, charset));
            }
        }
        group("bytes");
    }

    static void pairs() {
        for (int point = 0x10000; point <= 0x10ffff; point += 61 * step()) {
            add(encodeAll(new String(Character.toChars(point))));
        }
        group("pairs");
        for (int high = 0xd800; high <= 0xdbff; high += 7) {
            for (char low : new char[] {0xdc00, 0xdfff, 'a', 0xd800, ' '}) {
                add(encodeAll("" + (char) high + low));
                add(encodeAll("" + low + (char) high));
            }
        }
        group("surrogates");
    }

    static String decoded(String s, String name) {
        try {
            return URLDecoder.decode(s, name);
        } catch (IllegalArgumentException e) {
            return "IAE " + e.getMessage();
        } catch (UnsupportedEncodingException e) {
            return "UEE " + e.getMessage();
        }
    }

    static String visible(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 32 && c < 127) {
                out.append(c);
            } else {
                out.append("\\x").append(Integer.toHexString(c)).append(';');
            }
        }
        return out.toString();
    }

    static void names() {
        for (String name : NAMES) {
            for (String s : new String[] {"a b", "a%20b", "\u00e9", "%", ""}) {
                String encoded;
                try {
                    encoded = URLEncoder.encode(s, name);
                } catch (UnsupportedEncodingException e) {
                    encoded = "UEE " + e.getMessage();
                }
                System.out.println(visible(name + " " + s + " -> " + encoded + " / "
                        + decoded(s, name)));
            }
        }
    }

    static void lists() {
        for (String s : PLAIN) {
            System.out.println(visible(s + " => " + encodeAll(s)));
        }
        for (String s : ENCODED) {
            System.out.println(visible(s + " <= " + decoded(s, "UTF-8") + " | "
                    + decoded(s, "UTF-16") + " | " + decoded(s, "ISO-8859-1") + " | "
                    + decoded(s, "US-ASCII")));
            for (Charset charset : CHARSETS) {
                try {
                    System.out.println(visible("  " + URLDecoder.decode(s, charset)));
                } catch (IllegalArgumentException e) {
                    System.out.println(visible("  " + e.getMessage()));
                }
            }
        }
    }

    interface Call {
        String run() throws Exception;
    }

    static void refused(String label, Call call) {
        try {
            System.out.println(label + " " + call.run());
        } catch (NullPointerException e) {
            System.out.println(label + " NPE");
        } catch (Exception e) {
            System.out.println(label + " " + e.getClass().getName() + " " + e.getMessage());
        }
    }

    @SuppressWarnings("deprecation")
    static void nulls() {
        refused("encode null", () -> URLEncoder.encode(null));
        refused("encode null utf-8", () -> URLEncoder.encode(null, StandardCharsets.UTF_8));
        refused("encode null charset", () -> URLEncoder.encode("a", (Charset) null));
        refused("encode null name", () -> URLEncoder.encode("a", (String) null));
        refused("encode null unknown", () -> URLEncoder.encode(null, "nope"));
        refused("encode null known", () -> URLEncoder.encode(null, "UTF-8"));
        refused("decode null", () -> URLDecoder.decode(null));
        refused("decode null utf-8", () -> URLDecoder.decode(null, StandardCharsets.UTF_8));
        refused("decode null charset", () -> URLDecoder.decode("a", (Charset) null));
        refused("decode null name", () -> URLDecoder.decode("a", (String) null));
        refused("decode null unknown", () -> URLDecoder.decode(null, "nope"));
        refused("decode null known", () -> URLDecoder.decode(null, "UTF-8"));
        refused("decode empty name", () -> URLDecoder.decode("a", ""));
    }

    public static void main(String[] args) {
        lists();
        names();
        nulls();
        everyByte();
        pairs();
        everyChar();
    }
}
