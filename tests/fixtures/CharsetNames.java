import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Formatter;
import java.util.Locale;
import java.util.Properties;
import java.util.Scanner;
import java.util.TreeSet;

/**
 * Looks a charset up by every name and alias in three cases, and by illegal, unknown and non-ASCII
 * names, through every method that takes a charset's name, under an English and a Turkish default
 * locale.
 */
public class CharsetNames {
    static final String NAMES = "US-ASCII 646 ANSI_X3.4-1968 ANSI_X3.4-1986 ASCII IBM367 ISO646-US "
            + "ISO_646.irv:1991 ascii7 cp367 csASCII iso-ir-6 iso_646.irv:1983 us "
            + "ISO-8859-1 819 8859_1 IBM-819 IBM819 ISO8859-1 ISO8859_1 ISO_8859-1 ISO_8859-1:1987 "
            + "ISO_8859_1 cp819 csISOLatin1 iso-ir-100 l1 latin1 "
            + "ISO-8859-15 8859_15 923 IBM-923 IBM923 ISO8859-15 ISO8859_15 ISO8859_15_FDIS ISO_8859-15 "
            + "L9 LATIN0 LATIN9 Latin-9 cp923 csISO885915 csISOlatin0 csISOlatin9 "
            + "UTF-8 UTF8 unicode-1-1-utf-8 "
            + "UTF-16 UTF_16 UnicodeBig unicode utf16 "
            + "UTF-16BE ISO-10646-UCS-2 UTF_16BE UnicodeBigUnmarked X-UTF-16BE "
            + "UTF-16LE UTF_16LE UnicodeLittleUnmarked X-UTF-16LE "
            + "UTF-32 UTF32 UTF_32 UTF-32BE UTF_32BE X-UTF-32BE UTF-32LE UTF_32LE X-UTF-32LE";

    /** Illegal and unknown names. U+212A lower-cases to k, and U+0130 and U+0131 are Turkish i's. */
    static final String[] OTHERS = {
        "", "-utf8", "_utf8", ".utf8", "+utf8", ":utf8", "a b", "UTF 8", "utf-8 ", " utf-8",
        "\u212A", "\u212Aoi8-r", "latin\u0131", "lat\u0131n1", "\u0130SO-8859-1", "\u0130BM819",
        "I\u017FO-8859-1", "u\u017F", "UTF\u20108", "ut\uFF46-8", "\u00E9", "utf-8\u0000", "utf/8",
        "nosuch", "UTF-9", "x-nosuch", "1", "a+b:c.d_e-f",
    };

    interface Call {
        String run() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        File file = Files.createTempFile("charset", ".txt").toFile();
        try {
            for (String tag : new String[] {"en-US", "tr-TR"}) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                System.out.println("default locale " + Locale.getDefault());
                for (String name : NAMES.split(" ")) {
                    walk(name, file);
                    walk(name.toLowerCase(Locale.ROOT), file);
                    walk(name.toUpperCase(Locale.ROOT), file);
                    walk(mixed(name), file);
                }
                for (String name : OTHERS) {
                    walk(name, file);
                }
                walk(null, file);
            }
        } finally {
            file.delete();
        }
        for (String name : new String[] {"US-ASCII", "ISO-8859-1", "ISO-8859-15", "UTF-8", "UTF-16",
                "UTF-16BE", "UTF-16LE", "UTF-32", "UTF-32BE", "UTF-32LE"}) {
            System.out.println(name + " " + new TreeSet<>(Charset.forName(name).aliases()));
        }
    }

    static String mixed(String name) {
        char[] chars = name.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            chars[i] = i % 2 == 0 ? Character.toLowerCase(chars[i]) : Character.toUpperCase(chars[i]);
        }
        return new String(chars);
    }

    static void walk(String name, File file) {
        System.out.println("name " + shown(name));
        check("forName", () -> Charset.forName(name).name());
        check("fallback", () -> "" + Charset.forName(name, StandardCharsets.US_ASCII));
        check("null fallback", () -> "" + Charset.forName(name, null));
        check("isSupported", () -> "" + Charset.isSupported(name));
        check("getBytes", () -> bytes("A\u00E9".getBytes(name)));
        byte[] input = {0, 65, 0, 66};
        check("new String", () -> shown(new String(input, name)));
        check("new String range", () -> shown(new String(input, 1, 2, name)));
        check("reader", () -> {
            InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(input), name);
            return reader.getEncoding() + " " + reader.read();
        });
        check("writer", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OutputStreamWriter writer = new OutputStreamWriter(out, name);
            writer.write("A");
            writer.flush();
            return writer.getEncoding() + " " + bytes(out.toByteArray());
        });
        check("print stream", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new PrintStream(out, true, name).print("A");
            return bytes(out.toByteArray());
        });
        check("print stream to name", () -> {
            new PrintStream(file.getPath(), name).close();
            return "opened";
        });
        check("print stream to file", () -> {
            new PrintStream(file, name).close();
            return "opened";
        });
        check("print writer to name", () -> {
            new PrintWriter(file.getPath(), name).close();
            return "opened";
        });
        check("print writer to file", () -> {
            new PrintWriter(file, name).close();
            return "opened";
        });
        check("formatter", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new Formatter(out, name).format("A").close();
            return bytes(out.toByteArray());
        });
        check("scanner", () -> new Scanner(new ByteArrayInputStream("word".getBytes()), name).hasNext() + "");
        check("toString", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(65);
            out.write(66);
            return shown(out.toString(name));
        });
        check("URLEncoder", () -> URLEncoder.encode("a \u00E9", name));
        check("URLDecoder", () -> shown(URLDecoder.decode("a+%41%00", name)));
        check("storeToXML", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new Properties().storeToXML(out, null, name);
            return "" + out.size();
        });
    }

    static void check(String method, Call call) {
        String result;
        try {
            result = call.run();
        } catch (NullPointerException e) {
            result = e.getClass().getName();
        } catch (Exception e) {
            result = e.getClass().getName() + ": " + shown(e.getMessage());
        }
        System.out.println("  " + method + ": " + result);
    }

    static String bytes(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(b & 0xFF).append(' ');
        }
        return out.toString();
    }

    /** The text with every char outside printable ASCII as its number. */
    static String shown(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('{').append((int) c).append('}');
            }
        }
        return out.toString();
    }
}
