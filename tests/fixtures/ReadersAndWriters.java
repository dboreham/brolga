import java.util.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
/** Readers, writers and the file and sequence streams, at their ends, closed and misused. */
public class ReadersAndWriters {
    static Reader chunky(String s) { return new Reader() { int p; public int read(char[] c, int o, int l) { if (p >= s.length()) return -1; int n = Math.min(3, Math.min(l, s.length()-p)); s.getChars(p, p+n, c, o); p += n; return n; } public void close() {} }; }
    public static void main(String[] args) throws Exception {
        String text = "line one\r\nline two\n\rlast";
        for (Supplier s : new Supplier[]{ () -> new StringReader(text), () -> new CharArrayReader(text.toCharArray()), () -> Reader.of(text), () -> chunky(text), () -> new BufferedReader(chunky(text), 2), () -> new InputStreamReader(new ByteArrayInputStream(text.getBytes())), () -> new LineNumberReader(chunky(text), 4), () -> new PushbackReader(chunky(text), 3), () -> new FilterReader(chunky(text)){} }) {
            Reader n = s.get(); String k = n.getClass().getName().replaceAll("ReadersAndWriters\\$.*", "anon");
            if (k.equals("java.io.Reader$1") || k.contains("Reader$")) k = "Reader.of/anon";
            final String kk = k;
            t(kk + " all", () -> s.get().readAllAsString().length());
            t(kk + " lines", () -> s.get().readAllLines());
            t(kk + " transfer", () -> { var w = new StringWriter(); Reader r = s.get(); return r.transferTo(w) + " " + w.toString().length() + " " + r.transferTo(w) + " " + r.read() + r.readAllAsString().length(); });
            t(kk + " transfer null", () -> s.get().transferTo(null));
            t(kk + " skip", () -> { Reader r = s.get(); return r.skip(0) + " " + r.skip(5) + " " + (char)r.read() + " " + r.skip(1000) + " " + r.skip(1) + " " + r.read(); });
            t(kk + " skip neg", () -> s.get().skip(-2));
            t(kk + " mark", () -> { Reader r = s.get(); var x = "" + r.markSupported(); r.read(); r.mark(10); r.read(); r.read(); r.reset(); return x + (char) r.read(); });
            t(kk + " reset nomark", () -> { Reader r = s.get(); r.read(); r.reset(); return r.read(); });
            t(kk + " mark neg", () -> { s.get().mark(-1); return 1; });
            t(kk + " ready", () -> s.get().ready());
            t(kk + " cb", () -> { var b = CharBuffer.allocate(5); Reader r = s.get(); return r.read(b) + " " + b.flip(); });
            t(kk + " cb ro", () -> s.get().read(CharBuffer.wrap("abc")));
            t(kk + " cb full", () -> s.get().read(CharBuffer.allocate(0)));
            if (!kk.equals("java.io.InputStreamReader")) t(kk + " bad", () -> s.get().read(new char[2], 1, 2));
            t(kk + " read0", () -> s.get().read(new char[0]));
            t(kk + " closed", () -> { Reader r = s.get(); r.close(); r.close(); var sb = new StringBuilder(); for (Op op : new Op[]{ () -> r.read(), () -> r.ready(), () -> r.skip(1), () -> { r.mark(1); return 1; }, () -> { r.reset(); return 1; }, () -> r.readAllAsString(), () -> r.transferTo(new StringWriter()), () -> r.readAllLines(), () -> r.read(new char[0]) }) { try { sb.append(op.go()).append(';'); } catch (Exception e) { sb.append(e.getClass().getSimpleName() + ":" + e.getMessage()).append(';'); } } return sb; });
        }
        for (Sup w : new Sup[]{ () -> new StringWriter(), () -> new CharArrayWriter(), () -> new BufferedWriter(new StringWriter(), 3), () -> new OutputStreamWriter(new ByteArrayOutputStream()), () -> new PrintWriter(new StringWriter()), () -> Writer.nullWriter() }) {
            Writer x = w.get(); String k = x.getClass().getName().replaceAll("[$].*", "-anon");
            t(k + " append", () -> { x.append('a').append("bc").append(null).append("defg", 1, 3).append(null, 0, 2); x.write("xyz", 1, 1); x.write(65); x.write(new char[]{'q','r'}); x.flush(); return x instanceof StringWriter || x instanceof CharArrayWriter ? x.toString() : "-"; });
            t(k + " bad append", () -> x.append("ab", 1, 3));
            t(k + " null write", () -> { x.write((String)null); return 1; });
            t(k + " closed", () -> { x.close(); x.close(); var sb = new StringBuilder(); for (Op op : new Op[]{ () -> x.append('a'), () -> x.append("b"), () -> { x.write(""); return 1; }, () -> { x.flush(); return 1; } }) { try { op.go(); sb.append("ok;"); } catch (Exception e) { sb.append(e.getClass().getSimpleName() + ":" + e.getMessage()).append(';'); } } return sb; });
        }
        var seq = new SequenceInputStream(Collections.enumeration(List.of(new ByteArrayInputStream("ab".getBytes()), new ByteArrayInputStream(new byte[0]), new ByteArrayInputStream("cde".getBytes()))));
        t("seq", () -> seq.available() + " " + seq.read() + " " + seq.available() + " " + seq.read(new byte[10]) + " " + seq.read(new byte[10]) + " " + seq.read(new byte[10]) + " " + seq.read() + " " + seq.available());
        t("seq close", () -> { seq.close(); return seq.read() + " " + seq.available(); });
        t("seq null elem", () -> new SequenceInputStream(Collections.enumeration(Arrays.asList((InputStream)null))).read());
        t("seq null second", () -> { var s = new SequenceInputStream(Collections.enumeration(Arrays.asList(new ByteArrayInputStream(new byte[]{1}), null))); return s.read() + " " + s.read(); });
        t("seq transfer", () -> { var o = new ByteArrayOutputStream(); return new SequenceInputStream(new ByteArrayInputStream("12".getBytes()), new ByteArrayInputStream("34".getBytes())).transferTo(o) + o.toString(); });
        var ins = new InputStream() { int n = 5; public int read() { return n > 0 ? n-- : -1; } };
        t("base is", () -> ins.available() + " " + ins.read(new byte[2]) + " " + ins.skip(1) + " " + ins.markSupported() + Arrays.toString(ins.readNBytes(10)) + ins.read(new byte[0]));
        t("base is reset", () -> { ins.reset(); return 1; });
        t("base is close", () -> { ins.close(); ins.close(); return ins.read(); });
        t("null stream", () -> { var s = InputStream.nullInputStream(); var r = s.available() + " " + s.read(); s.close(); return r + s.available(); });
        File f = File.createTempFile("ppp", "q");
        var fo = new FileOutputStream(f);
        t("fos", () -> { fo.write(65); fo.write("bcd".getBytes()); fo.write("efg".getBytes(), 1, 1); fo.write(new byte[0]); return f.length(); });
        t("fos bad", () -> { fo.write(new byte[2], 1, 2); return 1; });
        t("fos null", () -> { fo.write(null, 0, 0); return 1; });
        t("fos closed", () -> { fo.close(); fo.write(1); return 1; });
        t("fos closed arr", () -> { fo.write(new byte[1]); return 1; });
        t("fos closed empty", () -> { fo.write(new byte[0]); return 1; });
        var fi = new FileInputStream(f);
        t("fis", () -> fi.available() + " " + fi.read() + " " + fi.skip(100) + " " + fi.available() + " " + fi.skip(-100) + " " + fi.read());
        t("fis closed", () -> { fi.close(); return fi.available(); });
        f.delete();
        t("console", () -> { var c = System.console(); if (c == null) return "null"; return c.reader().getClass() != null; });
    }
    interface Supplier { Reader get() throws Exception; }
    interface Sup { Writer get() throws Exception; }
    interface Op { Object go() throws Exception; }
    interface C { Object run() throws Throwable; }
    static void t(String l, C c) {
        try { System.out.println(l + " = " + c.run()); }
        catch (Throwable e) {
            String m = e instanceof NullPointerException ? "" : ": " + e.getMessage();
            System.out.println(l + " ! " + e.getClass().getName() + m);
        }
    }
}
