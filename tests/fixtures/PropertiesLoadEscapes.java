import java.util.*;
import java.io.*;
/** What load makes of backslashes: escapes, continuations and the malformed ones. */
public class PropertiesLoadEscapes {
    static String vis(String s) { var b = new StringBuilder(); s.chars().forEach(c -> b.append(c < 32 || c > 126 ? "<" + c + ">" : "" + (char) c)); return b.toString(); }
    public static void main(String[] args) throws IOException {
        String[] in = {"\\", "a\\\n", "\\\r\n", "\\\n\n", "\\\n#c=1", "  \\\n  !c=1", "a=1\\\n#2", "a=1\\\n\nb=2", "a\\\n \n", "\\\n=v",
            "\\u0041#x=1", "\\u0041!=1", "\\u0023x=1", "\\u0020x=1", "x\\u003dy=1", "\\u0041 = 2", "a \\u003d 2", "a=\\u0009b",
            "a=\\u00\\\r\n   41z", "a=\\u00\\\r41z", "a=\\\n\\u0041", "a=\\u0\\\n0\\\n4\\\n1", "a=\\u004\\\n", "a=\\u004\\\n\n",
            "a=\\u004\\\n 1\\\n2", "\\u0041\\", "a \\", "a = \\", "a b\\", "a=1\\\\", "a=1\\\\\\", "  \\", "#\\", "=\\", "a\\ \\",
            "k=v  \\\n  w", "\\u", "\\u0", "\\u00", "\\u004", "a=\\u00", "a=\\u00zz", "a=\\u00 b", "\\u00=1", "a=\\u123\nb=2",
            "a=\\u\nb=2", "a=1\\u00", "a=\\uu0041", "a=\\u004g", "a=\\u\uff10\uff10\uff14\uff11", "a=\\u+041", "#\\u00",
            "x=y\na=1\n\\u", "k \\u00",
            "\\\n", "\\\r", "\\\n\r", "\\\r\r", "  \\\n", "\\\n ", "\\\r\n ", "\\\n\\\n", "\\\r\n\\\r\n", "\\\n\\",
            "\\\n\r\n", "\\\r\n\\", "x\n\\\n", "abc\\\r\rb=2", "abc\\\r\nb=2", "abc\\\n\rb=2", "\\\n!x=1",
            "\\b", "dir=C:\\bin", "\\z\\\"\\'=\\b", "a\\\n#v", "\\\r\n#c"};
        for (String s : in) {
            var p = new Properties(); String r = "";
            try { p.load(new StringReader(s)); } catch (IllegalArgumentException e) { r = e.getMessage() + " "; }
            var t = new TreeMap<String, String>();
            for (var k : p.stringPropertyNames()) t.put(vis(k), vis(p.getProperty(k)));
            System.out.println(vis(s) + " => " + r + t);
        }
        // The same ends where the text crosses the end of a read buffer.
        for (int n : new int[] {38, 39, 40, 8190, 8191, 8192}) {
            for (String tail : new String[] {"\\", "\\\n", "\\\r", "\\\r\n", "\\\r\rb=2", "\\\r\nb=2", "\\\n#x", "\\b",
                "\\u00\\\r\n 41", "\\u00\\\n", "\\u0041\\", "\n\\\n", "\n#x\\\nb"}) {
                String s = "a".repeat(n) + tail;
                for (boolean bytes : new boolean[] {false, true}) {
                    var p = new Properties();
                    String r = "";
                    try {
                        if (bytes) {
                            p.load(new ByteArrayInputStream(s.getBytes()));
                        } else {
                            p.load(new StringReader(s));
                        }
                    } catch (IllegalArgumentException e) {
                        r = e.getMessage() + " ";
                    }
                    var t = new TreeMap<String, String>();
                    for (var k : p.stringPropertyNames()) {
                        t.put(vis(k.replace("a".repeat(n), "A")), vis(p.getProperty(k)));
                    }
                    System.out.println(n + " " + bytes + " " + vis(tail) + " => " + r + t);
                }
            }
        }
        try {
            new Properties().load(new ByteArrayInputStream("\\u00".getBytes()));
        } catch (IllegalArgumentException e) {
            System.out.println("stream: " + e.getMessage());
        }
    }
}
