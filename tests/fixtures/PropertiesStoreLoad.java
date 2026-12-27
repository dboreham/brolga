import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Properties.store, save, storeToXML, loadFromXML and list(PrintWriter): the text written, with
 * the date line masked and entry order sorted where the JVM's order is its own (decision 0068),
 * the exceptions for bad arguments and documents, which writes and reads the caller's stream sees
 * with the table's monitor held, and how often loadFromXML closes its stream.
 */
public class PropertiesStoreLoad {
    static Properties props;

    static String lock() {
        return props != null && Thread.holdsLock(props) ? "H" : "-";
    }

    /** Records the table's monitor at each call that reaches it. */
    static final class LogWriter extends Writer {
        final StringBuilder text = new StringBuilder();
        final List<String> calls = new ArrayList<>();
        @Override public void write(char[] c, int o, int l) { calls.add(lock()); text.append(c, o, l); }
        @Override public void flush() { calls.add(lock() + "flush"); }
        @Override public void close() { calls.add(lock() + "close"); }
    }

    static final class LogOut extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final List<String> calls = new ArrayList<>();
        @Override public void write(int b) { calls.add(lock()); bytes.write(b); }
        @Override public void write(byte[] b, int o, int l) { calls.add(lock()); bytes.write(b, o, l); }
        @Override public void flush() { calls.add(lock() + "flush"); }
        @Override public void close() { calls.add(lock() + "close"); }
    }

    static class LogIn extends InputStream {
        final byte[] data;
        int at;
        int closes;
        final TreeSet<String> reads = new TreeSet<>();
        LogIn(byte[] data) { this.data = data; }
        @Override public int read() {
            reads.add(lock());
            return at < data.length ? data[at++] & 0xff : -1;
        }
        @Override public int read(byte[] b, int o, int l) {
            reads.add(lock());
            if (l == 0) return 0;
            if (at >= data.length) return -1;
            int n = Math.min(l, data.length - at);
            System.arraycopy(data, at, b, o, n);
            at += n;
            return n;
        }
        // How often and when the stream is closed differs on purpose: PropertiesXmlDifferences.
        @Override public void close() throws IOException { closes++; }
    }

    /** Runs of calls with the same monitor state folded into one. */
    static String shape(List<String> calls) {
        StringBuilder s = new StringBuilder();
        String last = null;
        for (String c : calls) {
            if (!c.equals(last)) {
                s.append(c).append(' ');
            }
            last = c;
        }
        return s.toString().trim();
    }

    static String show(String text) {
        StringBuilder s = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.matches("#\\w{3} \\w{3} .*\\d{4}")) line = "#<date>";
            for (char c : line.toCharArray()) {
                if (c < 0x20 || c > 0x7e) s.append(String.format("<%04x>", (int) c));
                else s.append(c);
            }
            if (i < lines.length - 1) s.append("|\n");
        }
        return s.toString();
    }

    /** The lines of an XML document, the entries sorted since their order is the table's. */
    static String showXml(String text) {
        List<String> head = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        for (String line : show(text).split("\n")) {
            (line.startsWith("<entry") ? entries : head).add(line);
        }
        Collections.sort(entries);
        head.addAll(head.size() - 1, entries);
        return String.join("\n", head);
    }

    static Properties sample() {
        Properties p = new Properties();
        p.put("zeta", "last");
        p.put("alpha", "first");
        p.put("k e:y=#!", " v a:l=#!\\ ");
        p.put("  two", "  two ");
        p.put("ctl", "\u00e9\u20ac\u0001\ud83d\ude00");
        p.put("", "");
        p.put("Mid", "upper");
        return p;
    }

    interface Body { void run() throws Exception; }

    static void outcome(String label, boolean message, Body body) {
        try {
            body.run();
            System.out.println(label + ": ok");
        } catch (Throwable e) {
            System.out.println(label + ": " + e.getClass().getName() + (message ? ": " + e.getMessage() : ""));
        }
    }

    @SuppressWarnings("deprecation")
    static void store() throws Exception {
        String comment = "one\ntwo\r\nthree\r#four\n!five\u00e9\u20ac\u0001";
        System.out.println("== store(Writer)");
        props = sample();
        LogWriter w = new LogWriter();
        props.store(w, comment);
        System.out.println(show(w.text.toString()));
        System.out.println("calls " + shape(w.calls));

        System.out.println("== store(Writer), no comment and comments that end in a line break");
        for (String c : new String[] {null, "", "end\n", "end\r\n", "end\r", "\n#"}) {
            w = new LogWriter();
            props.store(w, c);
            System.out.println(show(w.text.toString()));
        }

        System.out.println("== store(OutputStream)");
        LogOut o = new LogOut();
        props.store(o, comment);
        System.out.println(show(o.bytes.toString(StandardCharsets.ISO_8859_1)));
        System.out.println("calls " + shape(o.calls));

        System.out.println("== save");
        o = new LogOut();
        props.save(o, "c");
        System.out.println(show(o.bytes.toString(StandardCharsets.ISO_8859_1)));

        System.out.println("== store(BufferedWriter subclass)");
        // The writes of one line are joined: the '#' of a comment may come apart from its text.
        StringBuilder seen = new StringBuilder();
        Writer sub = new BufferedWriter(new StringWriter()) {
            @Override public void write(String s, int off, int len) throws IOException {
                seen.append(s.substring(off, off + len).replaceAll("\\d", "9").replaceAll("[A-Za-z]{3,}", "w"));
                super.write(s, off, len);
            }
            @Override public void write(int c) throws IOException { seen.append("<wc>"); super.write(c); }
            @Override public void write(char[] c, int off, int len) throws IOException { seen.append("<wa>"); super.write(c, off, len); }
            @Override public void newLine() throws IOException { seen.append("<newLine>"); super.newLine(); }
            @Override public void flush() throws IOException { seen.append("<flush>"); super.flush(); }
        };
        Properties small = new Properties();
        small.put("a", "b");
        small.store(sub, "c");
        System.out.println(seen.toString().replace("\n", "|"));

        System.out.println("== a subclass's entrySet gives the order");
        Properties ordered = new Properties() {
            @Override public Set<Map.Entry<Object, Object>> entrySet() {
                Set<Map.Entry<Object, Object>> s = new LinkedHashSet<>();
                s.add(Map.entry("z", "1"));
                s.add(Map.entry("a", "2"));
                return s;
            }
        };
        ordered.put("m", "3");
        w = new LogWriter();
        ordered.store(w, null);
        System.out.println(show(w.text.toString()));
        o = new LogOut();
        ordered.storeToXML(o, null);
        System.out.println(show(o.bytes.toString(StandardCharsets.UTF_8)));
        Properties inherited = new Properties() {
            @Override public Set<Map.Entry<Object, Object>> entrySet() {
                return super.entrySet();
            }
        };
        inherited.put("z", "1");
        inherited.put("a", "2");
        inherited.put("m", "3");
        w = new LogWriter();
        inherited.store(w, null);
        System.out.println(show(w.text.toString()));

        props = null;
    }

    static void storeErrors() {
        System.out.println("== bad arguments and tables");
        Properties small = new Properties();
        small.put("a", "b");
        Properties badValue = new Properties();
        badValue.put("a", 1);
        Properties badKey = new Properties();
        badKey.put(1, "a");
        outcome("value", false, () -> badValue.store(new StringWriter(), null));
        outcome("key", false, () -> badKey.store(new StringWriter(), null));
        outcome("xml value", true, () -> badValue.storeToXML(new ByteArrayOutputStream(), null));
        outcome("xml key", true, () -> badKey.storeToXML(new ByteArrayOutputStream(), null));
        Properties partial = new Properties();
        partial.put("a", "b");
        partial.put("c", 1);
        StringWriter sw = new StringWriter();
        outcome("partial", false, () -> partial.store(sw, "c"));
        System.out.println("  wrote [" + sw + "]");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        outcome("xml partial", true, () -> partial.storeToXML(bo, "c"));
        System.out.println("  wrote [" + bo + "]");
        outcome("null writer", true, () -> small.store((Writer) null, null));
        outcome("null stream", true, () -> small.store((OutputStream) null, null));
        outcome("xml null stream", true, () -> small.storeToXML(null, null));
        outcome("xml null stream, encoding", true, () -> small.storeToXML(null, null, "UTF-8"));
        outcome("xml null stream, charset", true, () -> small.storeToXML(null, null, StandardCharsets.UTF_8));
        outcome("xml null encoding", true, () -> small.storeToXML(new ByteArrayOutputStream(), null, (String) null));
        outcome("xml null charset", true, () -> small.storeToXML(new ByteArrayOutputStream(), null, (Charset) null));
        outcome("xml unknown encoding", true, () -> small.storeToXML(new ByteArrayOutputStream(), null, "a"));
        outcome("xml illegal encoding name", true, () -> small.storeToXML(new ByteArrayOutputStream(), null, "a b"));
        outcome("save null", true, () -> small.save(null, null));
        outcome("list null", false, () -> small.list((PrintWriter) null));
    }

    static void storeToXml() throws Exception {
        for (String enc : new String[] {"UTF-8", "ISO-8859-1", "US-ASCII", "utf8", "latin1"}) {
            System.out.println("== storeToXML " + enc);
            props = sample();
            props.put("amp&lt<gt>quot\"apos'", "amp&lt<gt>quot\"apos'\t\n\r");
            props.put("tab\tnl\n", "\ud800");
            LogOut o = new LogOut();
            props.storeToXML(o, "c&<>\"'\u00e9\u20ac\n2\ud83d\ude00", enc);
            System.out.println(showXml(o.bytes.toString(Charset.forName(enc))));
            System.out.println("calls " + shape(o.calls));
        }
        System.out.println("== storeToXML Charset US-ASCII, no comment");
        LogOut o = new LogOut();
        props.storeToXML(o, null, StandardCharsets.US_ASCII);
        System.out.println(showXml(o.bytes.toString(StandardCharsets.US_ASCII)));
        System.out.println("== storeToXML, empty comment and table");
        o = new LogOut();
        new Properties().storeToXML(o, "");
        System.out.println(show(o.bytes.toString(StandardCharsets.UTF_8)));
        props = null;
    }

    static void list() {
        System.out.println("== list(PrintWriter)");
        props = sample();
        props.put("long", "x".repeat(50));
        LogWriter lw = new LogWriter();
        PrintWriter pw = new PrintWriter(lw);
        props.list(pw);
        System.out.println("calls " + shape(lw.calls));
        pw.flush();
        String[] lines = show(lw.text.toString()).split("\n");
        System.out.println(lines[0]);
        String[] rest = Arrays.copyOfRange(lines, 1, lines.length);
        Arrays.sort(rest);
        System.out.println(String.join("\n", rest));
        Properties defaults = new Properties();
        defaults.put("base", "0");
        Properties layered = new Properties(defaults);
        layered.put("own", "1");
        lw = new LogWriter();
        pw = new PrintWriter(lw);
        layered.list(pw);
        pw.flush();
        lines = lw.text.toString().split("\n");
        Arrays.sort(lines);
        System.out.println(String.join("|", lines));
        layered.put(7, "seven");
        PrintWriter npw = new PrintWriter(new StringWriter());
        outcome("list, a key that is not a String", false, () -> layered.list(npw));
        props = null;
    }

    static final String D = "<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\">";

    static void load(String label, byte[] bytes) {
        load(label, new LogIn(bytes), false);
    }

    static void load(String label, LogIn in, boolean message) {
        props = new Properties();
        props.put("pre", "x");
        outcome("loadFromXML " + label, message, () -> props.loadFromXML(in));
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Object, Object> e : new TreeMap<>(props).entrySet()) {
            s.append('[');
            for (char c : (e.getKey() + "=" + e.getValue()).toCharArray()) {
                s.append(c < 0x20 || c > 0x7e ? String.format("<%x>", (int) c) : "" + c);
            }
            s.append(']');
        }
        System.out.println("  " + s + " stream " + in.reads);
        props = null;
    }

    static void load(String label, String doc) {
        load(label, doc.getBytes(StandardCharsets.UTF_8));
    }

    static void loadFromXml() throws Exception {
        System.out.println("== loadFromXML");
        load("good", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n" + D + "\n"
            + "<properties>\n<comment>hi</comment>\n<entry key=\"a\">b&amp;&lt;&#65;&#x42;<![CDATA[<x>]]></entry>\n"
            + "<!-- note --><entry key=\"e\"/>\n<entry key=\"s\">  sp  </entry>\n</properties>\n");
        load("no doctype", "<?xml version=\"1.0\"?><properties><entry key=\"a\">b</entry></properties>");
        load("no declaration", D + "<properties><entry key=\"a\">b</entry></properties>");
        load("other root", D + "<props/>");
        load("no key", D + "<properties><entry>b</entry></properties>");
        load("two comments", D + "<properties><comment/><comment/></properties>");
        load("unknown element", D + "<properties><x/></properties>");
        load("text in properties", D + "<properties>t<entry key=\"a\">1</entry></properties>");
        load("version attribute", D + "<properties version=\"2\"/>");
        load("unclosed", D + "<properties>");
        load("not xml", "a=b\nc=d\n");
        load("empty", "");
        load("repeated key", D + "<properties><entry key=\"a\">1</entry><entry key=\"a\">2</entry></properties>");
        load("other system id", "<!DOCTYPE properties SYSTEM \"other.dtd\"><properties/>");
        load("other doctype name", "<!DOCTYPE entry SYSTEM \"http://java.sun.com/dtd/properties.dtd\"><entry key=\"a\">1</entry>");
        load("latin1", ("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>" + D + "<properties><entry key=\"a\">\u00e9</entry></properties>")
            .getBytes(StandardCharsets.ISO_8859_1));
        load("us-ascii", "<?xml version=\"1.0\" encoding=\"us-ascii\"?>" + D + "<properties><entry key=\"a\">&#x20ac;</entry></properties>");
        load("unsupported encoding", "<?xml version=\"1.0\" encoding=\"nope\"?>" + D + "<properties/>");
        props = new Properties();
        outcome("unsupported encoding message", true,
            () -> props.loadFromXML(new ByteArrayInputStream(("<?xml version=\"1.0\" encoding=\"nope\"?>" + D).getBytes())));
        load("undefined entity", D + "<properties><entry key=\"a\">x&foo;y</entry></properties>");
        load("entry kept before an error", D + "<properties><entry key=\"a\">1</entry><x/></properties>");
        load("entry kept before the end", D + "<properties><entry key=\"a\">1</entry>");
        load("line breaks", D + "<properties><entry key=\"t\tn\nr\r\nx\">a\r\nb\rc</entry></properties>");
        load("unknown attribute", D + "<properties><entry key=\"a\" x=\"1\">1</entry></properties>");
        load("comment after entries", D + "<properties><entry key=\"a\">1</entry><comment/></properties>");
        load("two comments around an entry", D + "<properties><comment/><entry key=\"a\">1</entry><comment/></properties>");
        load("nested entry", D + "<properties><entry key=\"a\">1<entry key=\"b\"/></entry></properties>");
        load("entry in a comment", D + "<properties><comment><entry key=\"a\">1</entry></comment></properties>");
        load("element in a comment", D + "<properties><comment><x/></comment></properties>");
        load("properties in an entry", D + "<properties><entry key=\"a\"><properties/></entry></properties>");
        load("space before the declaration", " <?xml version=\"1.0\"?>" + D + "<properties/>");
        load("space before the doctype", "\n\n" + D + "<properties/>");
        load("byte order mark", "\ufeff" + D + "<properties><entry key=\"a\">\u00e9</entry></properties>");
        load("utf16", ("<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + D + "<properties><entry key=\"a\">\u20ac</entry></properties>")
            .getBytes(StandardCharsets.UTF_16));
        load("utf16le", ("\ufeff" + D + "<properties><entry key=\"a\">\u20ac</entry></properties>").getBytes(StandardCharsets.UTF_16LE));
        load("utf16 declared, utf8 read", "<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + D + "<properties/>");
        load("single quotes", "<!DOCTYPE properties SYSTEM 'http://java.sun.com/dtd/properties.dtd'><properties><entry key='a'>1</entry></properties>");
        load("internal subset", "<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\" [ <!ENTITY foo \"bar\"> ]><properties/>");
        load("public id", "<!DOCTYPE properties PUBLIC \"x\" \"http://java.sun.com/dtd/properties.dtd\"><properties/>");
        load("text after the root", D + "<properties/>junk");
        load("element after the root", D + "<properties/><x/>");
        load("end tag mismatch", D + "<properties></props>");
        load("< in an attribute", D + "<properties><entry key=\"a<\">1</entry></properties>");
        load("bare &", D + "<properties><entry key=\"a\">1 & 2</entry></properties>");
        load("undefined entity in an attribute", D + "<properties><entry key=\"&foo;\">1</entry></properties>");
        load("references in an attribute", D + "<properties><entry key=\"&amp;&lt;&gt;&quot;&apos;&#65;&#x42;\">1</entry></properties>");
        load("instructions and comments", D + "<?pi x?><properties><?pi y?><entry key=\"a\">1<?pi?>2<!--c-->3</entry></properties>");
        load("xml-stylesheet", "<?xml-stylesheet href=\"a\"?>" + D + "<properties/>");
        load("declaration after the doctype", D + "<?xml version=\"1.0\"?><properties/>");
        load("version 1.1", "<?xml version=\"1.1\"?>" + D + "<properties/>");
        load("no version", "<?xml encoding=\"UTF-8\"?>" + D + "<properties/>");
        load("repeated attribute", D + "<properties><entry key=\"a\" key=\"b\">v</entry></properties>");
        load("character zero", D + "<properties><entry key=\"a\">&#0;</entry></properties>");
        load("]]> in text", D + "<properties><entry key=\"a\">]]></entry></properties>");
        load("unquoted attribute", D + "<properties><entry key=a>1</entry></properties>");
        load("spaces in tags", D + "<properties ><entry  key = \"a\" >1</entry ></properties >");
        load("malformed utf8", new byte[] {'<', '!', (byte) 0xff});
        outcome("loadFromXML null", false, () -> new Properties().loadFromXML(null));

        System.out.println("== deep nesting: the JVM reads 12,000 nested entries, more than overflowed the recursive reader");
        int depth = 12_000;
        load("nested entries", D + "<properties>" + "<entry key=\"k\">".repeat(depth) + "x"
            + "</entry>".repeat(depth) + "</properties>");
        load("nested entries left open", D + "<properties>" + "<entry key=\"k\">".repeat(depth));
        load("nested entries, a wrong end tag", D + "<properties>" + "<entry key=\"k\">".repeat(depth)
            + "</entry>".repeat(depth - 1) + "</comment></properties>");
        load("nested entries, then an undeclared element", D + "<properties>" + "<entry key=\"k\">".repeat(depth)
            + "<x/>" + "</entry>".repeat(depth) + "</properties>");

        System.out.println("== round trips");
        Properties source = sample();
        source.put("amp&lt<gt>quot\"apos'", "amp&lt<gt>quot\"apos'\t\n");
        for (String enc : new String[] {"UTF-8", "UTF-16", "ISO-8859-1", "US-ASCII"}) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            source.storeToXML(bo, "comment", enc);
            Properties back = new Properties();
            back.loadFromXML(new ByteArrayInputStream(bo.toByteArray()));
            System.out.println(enc + " " + back.equals(source));
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        source.store(bo, "comment");
        Properties back = new Properties();
        back.load(new ByteArrayInputStream(bo.toByteArray()));
        System.out.println("store " + back.equals(source));
        StringWriter sw = new StringWriter();
        source.store(sw, "comment");
        back = new Properties();
        back.load(new StringReader(sw.toString()));
        System.out.println("store(Writer) " + back.equals(source));
    }

    /** The JVM's storeToXML output for the one entry "a\r\rb" = "x\r\r\ny", as the probe gives it. */
    static final String JVM_CRS = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + D + "\n<properties>\n"
        + "<entry key=\"a\r\rb\">x\r\r\ny</entry>\n</properties>\n";

    /** The JVM's storeToXML text for "k" = "v\u20ac" and comment "c" in a charset without a byte order mark. */
    static String jvmUtf16(String charset) {
        return "<?xml version=\"1.0\" encoding=\"" + charset + "\"?>\n" + D + "\n<properties>\n<comment>c</comment>\n"
            + "<entry key=\"k\">v\u20ac</entry>\n</properties>\n";
    }

    /** Line ends, encodings, setter dispatch, comments, listing and character references. */
    static void review() throws Exception {
        System.out.println("== carriage returns");
        load("two carriage returns, JVM-written", JVM_CRS);
        props = new Properties();
        props.put("a\r\rb", "x\r\r\ny");
        LogOut o = new LogOut();
        props.storeToXML(o, null);
        System.out.println("written as the JVM writes it: " + Arrays.equals(o.bytes.toByteArray(), JVM_CRS.getBytes(StandardCharsets.UTF_8)));
        load("two carriage returns, written here", o.bytes.toByteArray());
        load("CDATA keeps line ends", D + "<properties><entry key=\"a\"><![CDATA[a\rb\r\nc\r\rd]]]]]></entry></properties>");
        load("line ends in text", D + "<properties><entry key=\"a\">a\r\rb\r\n\rc</entry></properties>");
        load("carriage return before CDATA", D + "<properties><entry key=\"a\">a\r<![CDATA[\nb]]></entry></properties>");

        System.out.println("== UTF-16 without a byte order mark");
        for (String cs : new String[] {"UTF-16BE", "UTF-16LE", "UTF-16"}) {
            props = new Properties();
            props.put("k", "v\u20ac");
            o = new LogOut();
            props.storeToXML(o, "c", cs);
            byte[] b = o.bytes.toByteArray();
            System.out.println(cs + " starts " + String.format("%02x %02x %02x %02x", b[0], b[1], b[2], b[3]));
            load(cs + ", written here", b);
            if (!cs.equals("UTF-16")) {
                byte[] jvm = jvmUtf16(cs).getBytes(Charset.forName(cs));
                System.out.println("written as the JVM writes it: " + Arrays.equals(b, jvm));
                load(cs + ", JVM-written", jvm);
            }
        }
        String le = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + D + "<properties><entry key=\"a\">1</entry></properties>";
        load("UTF-16LE declared UTF-16", le.getBytes(StandardCharsets.UTF_16LE));
        load("UTF-16LE declared UTF-8", le.replace("UTF-16", "UTF-8").getBytes(StandardCharsets.UTF_16LE));
        load("UTF-16BE without a declaration", (D + "<properties/>").getBytes(StandardCharsets.UTF_16BE));

        System.out.println("== loadFromXML calls setProperty");
        List<String> calls = new ArrayList<>();
        Properties sub = new Properties() {
            @Override public synchronized Object setProperty(String k, String v) {
                calls.add("set " + k + " " + (Thread.holdsLock(this) ? "H" : "-"));
                return super.setProperty(k, v);
            }
            @Override public synchronized Object put(Object k, Object v) {
                calls.add("put " + k + " " + (Thread.holdsLock(this) ? "H" : "-"));
                return super.put(k, v);
            }
        };
        sub.loadFromXML(new ByteArrayInputStream((D + "<properties><entry key=\"a\">1</entry><entry key=\"b\">2</entry></properties>")
            .getBytes(StandardCharsets.UTF_8)));
        System.out.println(calls);

        System.out.println("== comments");
        load("-- in a comment", D + "<properties><!-- a--b --><entry key=\"a\">1</entry></properties>");
        load("---> ends a comment", D + "<properties><!-- a ---><entry key=\"a\">1</entry></properties>");
        load("-- in a comment before the doctype", "<!-- a--b -->" + D + "<properties/>");
        load("single hyphens in a comment", D + "<properties><!-- a-b - --><entry key=\"a\">1</entry></properties>");
        load("empty comment", D + "<properties><!----><entry key=\"a\">1</entry></properties>");

        System.out.println("== list while println changes the table");
        Properties lp = new Properties();
        lp.put("a", "1");
        lp.put("b", "2");
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw) {
            int n;
            @Override public void println(String s) { super.println(s); if (++n == 2) lp.clear(); }
        };
        outcome("list(PrintWriter)", false, () -> lp.list(pw));
        pw.flush();
        String[] lines = sw.toString().split("\n");
        Arrays.sort(lines);
        System.out.println(String.join("|", lines));
        lp.put("a", "1");
        lp.put("b", "2");
        ByteArrayOutputStream lb = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(lb) {
            int n;
            @Override public void println(String s) { super.println(s); if (++n == 2) lp.clear(); }
        };
        outcome("list(PrintStream)", false, () -> lp.list(ps));
        lines = lb.toString().split("\n");
        Arrays.sort(lines);
        System.out.println(String.join("|", lines));

        System.out.println("== character references past the last code point");
        // Not copied: the JVM refuses a literal supplementary character in UTF-8 with
        // UnsupportedEncodingException ("UTF-32 (or UCS-4) encoding not supported."), which
        // XML allows; brolga reads it, so no case here.
        load("&#x110000; in text", new LogIn((D + "<properties><entry key=\"a\">&#x110000;</entry></properties>")
            .getBytes(StandardCharsets.UTF_8)), true);
        load("&#x110000; in an attribute", new LogIn((D + "<properties><entry key=\"&#x110000;\">1</entry></properties>")
            .getBytes(StandardCharsets.UTF_8)), true);
        load("&#2147483647;", new LogIn((D + "<properties><entry key=\"a\">&#2147483647;</entry></properties>")
            .getBytes(StandardCharsets.UTF_8)), true);
        load("&#2147483648;", D + "<properties><entry key=\"a\">&#2147483648;</entry></properties>");
        load("&#x0010FFFF;", D + "<properties><entry key=\"a\">&#x0010FFFF;</entry></properties>");
        load("&#X41;", D + "<properties><entry key=\"a\">&#X41;</entry></properties>");
        props = null;
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] part : parts) o.writeBytes(part);
        return o.toByteArray();
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Entries a and c around entry b, whose value is the given bytes. */
    static byte[] around(byte... value) {
        return concat(utf8(D + "<properties><entry key=\"a\">1</entry><entry key=\"b\">"), value,
            utf8("</entry><entry key=\"c\">3</entry></properties>"));
    }

    /** Deep nesting, documents the JVM refuses, and what a failed load keeps. */
    static void review2() throws Exception {
        System.out.println("== nested entries, a loop and no depth limit (see the deep nesting cases)");
        System.out.println("== documents the JVM refuses");
        load("<!-- a -- b -->", D + "<properties><entry key=\"a\">1</entry><!-- a -- b --></properties>");
        load("<!-- a --->", D + "<properties><entry key=\"a\">1</entry><!-- a ---></properties>");
        load("U+FFFF in UTF-8 text", around(utf8("\uffff")));
        load("U+FFFF in UTF-16 text", (D + "<properties><entry key=\"a\">1</entry><entry key=\"b\">\uffff</entry></properties>")
            .getBytes(StandardCharsets.UTF_16));
        load("U+FFFF in an attribute", D + "<properties><entry key=\"a\">1</entry><entry key=\"\uffff\">2</entry></properties>");
        load("U+FFFF in a comment", D + "<properties><entry key=\"a\">1</entry><!--\uffff--></properties>");
        load("U+FFFF in CDATA", D + "<properties><entry key=\"a\">1</entry><entry key=\"b\"><![CDATA[\uffff]]></entry></properties>");
        load("U+FFFF before the doctype", "<!--\uffff-->" + D + "<properties/>");
        load("U+FFFE, U+FDD0 and controls are read", around(utf8("\ufffe\ufdd0\u0001\u0000\u007f")));
        load("&#xffff; is read", D + "<properties><entry key=\"a\">&#xffff;</entry></properties>");
        System.out.println("== exception types, and what a failed load keeps");
        load("&#x110000; after an entry", new LogIn(utf8(D + "<properties><entry key=\"a\">1</entry><entry key=\"b\">&#x110000;</entry></properties>")), true);
        props = null;
    }

    /** Throws a checked exception from a method that does not declare it. */
    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable t) throws T {
        throw (T) t;
    }

    /** A setter that throws, a close that throws, and callbacks that change the table. */
    static void review3() throws Exception {
        System.out.println("== a setProperty that throws on the second entry");
        List<String> calls = new ArrayList<>();
        Properties throwing = new Properties() {
            @Override public synchronized Object setProperty(String k, String v) {
                calls.add("set " + k);
                if (k.equals("b")) throw new IllegalStateException("no b");
                return super.setProperty(k, v);
            }
        };
        outcome("load", true, () -> throwing.loadFromXML(new ByteArrayInputStream(utf8(D
            + "<properties><entry key=\"a\">1</entry><entry key=\"b\">2</entry><entry key=\"c\">3</entry></properties>"))));
        System.out.println(calls + " " + new TreeMap<>(throwing));

        // The read fails inside the doctype in the first case, and at the first byte in the
        // second, where the JVM does not close the stream at all. When an IllegalStateException
        // from close follows a read that failed later, the JVM lets it escape and brolga keeps
        // the read's failure: PropertiesXmlDifferences.
        System.out.println("== a close that throws after a read that failed");
        for (int form = 0; form < 2; form++) {
            int f = form;
            IOException readFailure = new IOException("read");
            Properties target = new Properties();
            InputStream failing = new InputStream() {
                int at;
                final byte[] doc = utf8(D);
                @Override public int read() throws IOException {
                    if (at < (f == 0 ? 10 : 0)) return doc[at++] & 0xff;
                    throw readFailure;
                }
                @Override public void close() {
                    if (f == 0) sneak(readFailure);
                    throw new IllegalStateException("close");
                }
            };
            String r;
            try {
                target.loadFromXML(failing);
                r = "ok";
            } catch (Throwable e) {
                r = e.getClass().getName() + ": " + e.getMessage() + (e == readFailure ? " (the read's)" : "");
            }
            System.out.println((f == 0 ? "close throws the read's exception: " : "close throws IllegalStateException: ") + r
                + " " + new TreeMap<>(target));
        }

        System.out.println("== list with a subclass whose get clears the table");
        Properties base = new Properties();
        base.put("base", "0");
        base.put("a", "default");
        Properties clearing = new Properties(base) {
            @Override public synchronized Object get(Object k) {
                Object v = super.get(k);
                clear();
                return v;
            }
        };
        for (int form = 0; form < 2; form++) {
            clearing.put("a", "1");
            clearing.put("b", "2");
            StringWriter sw = new StringWriter();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            int f = form;
            outcome(f == 0 ? "list(PrintWriter)" : "list(PrintStream)", false, () -> {
                if (f == 0) clearing.list(new PrintWriter(sw, true));
                else clearing.list(new PrintStream(bo, true));
            });
            String[] lines = (f == 0 ? sw.toString() : bo.toString()).split("\n");
            Arrays.sort(lines);
            System.out.println(String.join("|", lines));
        }

        System.out.println("== a stream that puts into the table during its first write");
        for (int form = 0; form < 3; form++) {
            // Large enough that the JVM's buffer reaches the stream while it reads the table.
            Properties table = new Properties();
            for (int i = 0; i < 3000; i++) table.put("key" + i, "value" + i);
            boolean[] first = {true};
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            OutputStream inserting = new OutputStream() {
                void insert() {
                    if (first[0]) {
                        first[0] = false;
                        table.put("inserted", "x");
                    }
                }
                @Override public void write(int b) { insert(); bytes.write(b); }
                @Override public void write(byte[] b, int o, int l) { insert(); bytes.write(b, o, l); }
            };
            int f = form;
            String label = f == 0 ? "store(OutputStream)" : f == 1 ? "store(Writer)" : "storeToXML";
            outcome(label, true, () -> {
                if (f == 0) table.store(inserting, null);
                else if (f == 1) table.store(new OutputStreamWriter(inserting, StandardCharsets.UTF_8), null);
                else table.storeToXML(inserting, null);
            });
            // Whether the JVM's output has the inserted entry depends on where its iteration is.
            String text = bytes.toString(StandardCharsets.UTF_8);
            System.out.println("  key0 and key2999 written: " + (text.contains("key0") && text.contains("key2999"))
                + ", table size " + table.size());
        }
    }

    public static void main(String[] args) throws Exception {
        store();
        storeErrors();
        storeToXml();
        list();
        loadFromXml();
        review();
        review2();
        review3();
    }
}
