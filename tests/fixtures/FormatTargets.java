import java.io.*;
import java.util.*;

/**
 * What format and printf of PrintStream and PrintWriter ask of their target: which methods of a
 * subclass and of the stream or writer below they call, under which lock, what a closed, closing
 * or failing target does, what a format that throws leaves behind, and what a Formattable sees.
 */
public class FormatTargets {
    /** Shows which locale applied: it upper-cases i with a dot, and needs no number data. */
    static final Locale TURKISH = Locale.of("tr", "TR");

    static final StringBuilder log = new StringBuilder();
    static Object monitor;

    static void note(String what) {
        log.append(' ').append(what);
        if (monitor != null && !Thread.holdsLock(monitor)) log.append("(unlocked)");
    }

    static void show(String label) {
        System.out.println(label + ":" + log);
        log.setLength(0);
    }

    static void attempt(String label, Runnable run) {
        String result = "ok";
        try {
            run.run();
        } catch (Throwable t) {
            result = t.getClass().getSimpleName();
        }
        log.append(" -> ").append(result);
        show(label);
    }

    static <T extends Throwable> void sneaky(Throwable t) throws T {
        @SuppressWarnings("unchecked")
        T thrown = (T) t;
        throw thrown;
    }

    static Object text(String value) {
        return new Object() {
            @Override
            public String toString() {
                note("toString");
                return value;
            }
        };
    }

    static Object throwing(Throwable t) {
        return new Object() {
            @Override
            public String toString() {
                note("toString");
                FormatTargets.<RuntimeException>sneaky(t);
                return "";
            }
        };
    }

    static Object running(Runnable action) {
        return new Object() {
            @Override
            public String toString() {
                action.run();
                return "r";
            }
        };
    }

    static class Bytes extends OutputStream {
        Throwable onWrite, onFlush, onClose;
        Runnable duringClose;

        public void write(int b) {
            note("w1");
            fail(onWrite);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            note("w[" + new String(b, off, len).replace("\n", "\\n") + "]");
            fail(onWrite);
        }

        @Override
        public void flush() {
            note("F");
            fail(onFlush);
        }

        @Override
        public void close() {
            note("C");
            if (duringClose != null) duringClose.run();
            fail(onClose);
        }
    }

    static class Chars extends Writer {
        Throwable onWrite, onFlush, onClose;

        public void write(char[] b, int off, int len) {
            note("w[" + new String(b, off, len).replace("\n", "\\n") + "]");
            fail(onWrite);
        }

        @Override
        public void write(String s, int off, int len) {
            note("ws[" + s.substring(off, off + len).replace("\n", "\\n") + "]");
            fail(onWrite);
        }

        public void flush() {
            note("F");
            fail(onFlush);
        }

        public void close() {
            note("C");
            fail(onClose);
        }
    }

    static void fail(Throwable t) {
        if (t != null) FormatTargets.<RuntimeException>sneaky(t);
    }

    static class Stream extends PrintStream {
        Stream(Bytes bytes, boolean flush) {
            super(bytes, flush);
        }

        @Override public PrintStream append(CharSequence s) { note("append[" + s + "]"); return super.append(s); }
        @Override public PrintStream append(CharSequence s, int a, int b) { note("append " + a + " " + b); return super.append(s, a, b); }
        @Override public PrintStream append(char c) { note("appendChar"); return super.append(c); }
        @Override public void print(String s) { note("print"); super.print(s); }
        @Override public void write(byte[] b, int off, int len) { note("write" + len); super.write(b, off, len); }
        @Override public void write(int b) { note("write1"); super.write(b); }
        @Override public void flush() { note("flush"); super.flush(); }
        @Override public boolean checkError() { note("checkError"); return super.checkError(); }
        @Override protected void setError() { note("setError"); super.setError(); }
        boolean failed() { return super.checkError(); }
    }

    static class Writing extends PrintWriter {
        Writing(Writer out, boolean flush) {
            super(out, flush);
        }

        @Override public PrintWriter append(CharSequence s) { note("append[" + s + "]"); return super.append(s); }
        @Override public PrintWriter append(CharSequence s, int a, int b) { note("append " + a + " " + b); return super.append(s, a, b); }
        @Override public PrintWriter append(char c) { note("appendChar"); return super.append(c); }
        @Override public void write(String s) { note("writeS"); super.write(s); }
        @Override public void write(String s, int off, int len) { note("writeSOL"); super.write(s, off, len); }
        @Override public void write(int c) { note("write1"); super.write(c); }
        @Override public void flush() { note("flush"); super.flush(); }
        @Override public void println() { note("println"); super.println(); }
        @Override protected void setError() { note("setError"); super.setError(); }
        void reopenError() { clearError(); }
    }

    static final String[] FORMATS = {
        "", "lit", "a%sb%n", "%%", "%n", "%s\n", "%c%c", "x%dy", "ab%q", "ab%s%s%s", "%2$s%1$s", "%s%<s", null
    };

    static void formats() {
        for (boolean flush : new boolean[] {false, true}) {
            for (String format : FORMATS) {
                Bytes bytes = new Bytes();
                Stream stream = new Stream(bytes, flush);
                monitor = null;
                attempt("stream " + flush + " " + escape(format), () -> log.append(" same=" + (stream.format(format, "q", "r") == stream)));
                System.out.println("  error " + stream.failed());
                log.setLength(0);
                Chars chars = new Chars();
                Writing writer = new Writing(chars, flush);
                attempt("writer " + flush + " " + escape(format), () -> log.append(" same=" + (writer.format(format, "q", "r") == writer)));
                System.out.println("  error " + writer.checkError());
                log.setLength(0);
            }
        }
    }

    static String escape(String s) {
        return s == null ? "null" : "[" + s.replace("\n", "\\n") + "]";
    }

    /** format and printf, with and without a locale, over each kind of argument. */
    static void arguments() {
        String all = "%s|%S|%b|%h|%c|%d|%o|%x|%.2f|%,.3f|%e|%g|%a|%10s|%-6d|%05d|%+,d|%(d|%.1s";
        Object[] values = {"é", "up", null, "h", 'c', 1234567, 8, 255, 1.5, 1234567.25, 2.5, 3.5, 1.0, "right", 7, 42, 1234567, -5, "cut"};
        for (Locale locale : new Locale[] {null, Locale.ROOT, Locale.US}) {
            StringWriter text = new StringWriter();
            PrintWriter writer = new PrintWriter(text);
            writer.format(locale, all, values);
            writer.printf(locale, "|%,d %.1f %s %S", 1234567, 0.5, null, "i");
            System.out.println("writer " + locale + " " + text);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            PrintStream stream = new PrintStream(bytes);
            stream.format(locale, all, values);
            stream.printf(locale, "|%,d %.1f %s %S", 1234567, 0.5, null, "i");
            System.out.println("stream " + locale + " " + bytes);
        }
        for (Locale locale : new Locale[] {null, TURKISH}) {
            StringWriter text = new StringWriter();
            new PrintWriter(text).format(locale, "%S %s", "i", "i").printf(locale, " %S", "i");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            new PrintStream(bytes).format(locale, "%S %s", "i", "i").printf(locale, " %S", "i");
            System.out.println("case " + locale + " " + text + " " + bytes);
        }
        Object[][] arrays = {null, {}, {null}, {null, null}, {"a", "b", "extra"}};
        for (String format : new String[] {"none", "%s", "%d|%s", "%s %s", "%b%c%h"}) {
            for (Object[] array : arrays) {
                StringWriter text = new StringWriter();
                attempt("writer " + format + " " + Arrays.toString(array), () -> new PrintWriter(text).format(format, array));
                System.out.println("  " + text);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                attempt("stream " + format + " " + Arrays.toString(array), () -> new PrintStream(bytes).printf(format, array));
                System.out.println("  " + bytes);
            }
        }
        Locale.setDefault(Locale.Category.FORMAT, TURKISH);
        Locale.setDefault(Locale.Category.DISPLAY, Locale.US);
        StringWriter text = new StringWriter();
        new PrintWriter(text).format("%S", "i").printf(" %S", "i");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new PrintStream(bytes).format("%S", "i").printf(" %S", "i");
        System.out.println("defaults " + text + " " + bytes);
        Locale.setDefault(Locale.US);
    }

    static void closedAndClosing() {
        for (String format : new String[] {"a%sb", "", "ab%q", "%d", null}) {
            for (boolean flush : new boolean[] {false, true}) {
                Stream stream = new Stream(new Bytes(), flush);
                stream.close();
                log.setLength(0);
                attempt("closed stream " + flush + " " + format, () -> stream.format(format, text("t")));
                System.out.println("  error " + stream.failed());
                log.setLength(0);
                Writing writer = new Writing(new Chars(), flush);
                writer.close();
                log.setLength(0);
                attempt("closed writer " + flush + " " + format, () -> writer.format(format, text("t")));
                System.out.println("  error " + writer.checkError());
                log.setLength(0);
            }
        }
        for (String format : new String[] {"a%sb", "", "%n"}) {
            Bytes bytes = new Bytes();
            Stream stream = new Stream(bytes, true);
            bytes.duringClose = () -> attempt(" during close " + escape(format), () -> stream.format(format, text("t")));
            attempt("close", stream::close);
            System.out.println("  error " + stream.failed());
            log.setLength(0);
            Bytes broken = new Bytes();
            broken.onClose = new IllegalStateException();
            Stream left = new Stream(broken, true);
            attempt("close throws", left::close);
            attempt("after failed close " + escape(format), () -> left.format(format, text("t")));
            System.out.println("  error " + left.failed());
            log.setLength(0);
        }
        Stream stream = new Stream(new Bytes(), true);
        attempt("stream closed by toString", () -> stream.format("a%sb%sc", running(stream::close), text("t")));
        System.out.println("  error " + stream.failed());
        log.setLength(0);
        Writing writer = new Writing(new Chars(), true);
        attempt("writer closed by toString", () -> writer.format("a%sb%sc", running(writer::close), text("t")));
        System.out.println("  error " + writer.checkError());
        log.setLength(0);
    }

    /** What the target below throws, and what a toString throws in the middle of a format. */
    static void failures() {
        Throwable[] thrown = {new IOException(), new InterruptedIOException(), new IllegalStateException(), new AssertionError()};
        for (Throwable t : thrown) {
            String name = t.getClass().getSimpleName();
            for (int where = 0; where < 3; where++) {
                Bytes bytes = new Bytes();
                Chars chars = new Chars();
                if (where == 0) { bytes.onWrite = t; chars.onWrite = t; }
                if (where == 1) { bytes.onFlush = t; chars.onFlush = t; }
                Object middle = where == 2 ? throwing(t) : text("m");
                String at = new String[] {"write", "flush", "toString"}[where];
                // Not compared: a toString that throws an IOException ends the format here, and
                // PrintStream's own writes record an InterruptedIOException as an error.
                if (where == 2 && t instanceof IOException) continue;
                if (!(t instanceof InterruptedIOException)) {
                    Stream stream = new Stream(bytes, true);
                    attempt("stream " + at + " " + name, () -> stream.format("a%sb%sc", "1", middle));
                    bytes.onWrite = bytes.onFlush = null;
                    System.out.println("  interrupted " + Thread.interrupted() + " error " + stream.failed());
                    log.setLength(0);
                }
                Writing writer = new Writing(chars, true);
                attempt("writer " + at + " " + name, () -> writer.format("a%sb%sc", "1", middle));
                chars.onWrite = chars.onFlush = null;
                System.out.println("  interrupted " + Thread.interrupted() + " error " + writer.checkError());
                log.setLength(0);
            }
        }
    }

    /** The lock each call holds, seen by the argument, the subclass and the target below. */
    static void locks() {
        Stream stream = new Stream(new Bytes(), true);
        monitor = stream;
        attempt("stream lock", () -> stream.format("a%sb%n", text("t")));
        Object replaced = new Object();
        Chars chars = new Chars();
        class Locked extends PrintWriter {
            Locked() {
                super(chars, true);
                this.lock = replaced;
            }
        }
        monitor = replaced;
        attempt("writer replaced lock", () -> new Locked().format("a%sb%n", text("t")));
        Chars plain = new Chars();
        monitor = plain;
        attempt("writer lock", () -> new Writing(plain, true).format("a%sb%n", text("t")));
        monitor = null;
    }

    static void threads() throws InterruptedException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        StringWriter chars = new StringWriter();
        PrintStream stream = new PrintStream(bytes);
        PrintWriter writer = new PrintWriter(chars);
        Thread[] other = new Thread[1];
        Object slow = running(() -> {
            other[0] = new Thread(() -> {
                stream.format("[%s]", "other");
                writer.format("[%s]", "other");
            });
            other[0].start();
            try {
                other[0].join(200);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        stream.format("one %s two", slow);
        other[0].join();
        System.out.println("stream threads " + bytes);
        chars.getBuffer().setLength(0);
        writer.format("one %s two", slow);
        other[0].join();
        System.out.println("writer threads " + chars);
    }

    /** What a Formattable is given: its locale, its Appendable and whether calls share it. */
    static void formattables() {
        for (Locale locale : new Locale[] {null, TURKISH}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            PrintStream stream = new PrintStream(bytes);
            StringWriter chars = new StringWriter();
            PrintWriter writer = new PrintWriter(chars);
            Object[] target = new Object[1];
            Formattable f = (formatter, flags, width, precision) -> {
                log.append(" locale=" + formatter.locale() + " target=" + (formatter.out() == target[0]));
                formatter.format("%S%s", "i", flags + width);
            };
            target[0] = stream;
            stream.format(locale, "%s;", f).format(locale, "%-9s;", f);
            target[0] = writer;
            writer.format(locale, "%s;", f).format(locale, "%#S;", f);
            show("formattable " + locale);
            System.out.println("  " + bytes + " " + chars);
        }
    }

    /** Constant formats, which the compiler sends past the date conversions, and ones with dates. */
    static void constants(int number) {
        for (boolean flush : new boolean[] {false, true}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ByteArrayOutputStream chars = new ByteArrayOutputStream();
            PrintStream stream = new PrintStream(bytes, flush);
            PrintWriter writer = new PrintWriter(chars, flush);
            stream.format("%d;", number).printf("%x;", number).format(Locale.US, "%,d;", number * 1000);
            stream.printf((Locale) null, "%,d;", number * 1000);
            writer.format("%d;", number).printf("%x;", number).format(Locale.US, "%,d;", number * 1000);
            writer.printf((Locale) null, "%,d;", number * 1000);
            System.out.println("constants " + flush + " " + bytes + " [" + chars + "]");
            Date date = new Date(number * 1_000_000_000L);
            stream.format("%tY;", date).printf(Locale.ROOT, "%tB;", date);
            writer.format("%tY;", date).printf(Locale.ROOT, "%tB;", date);
            System.out.println("dates " + flush + " " + bytes + " [" + chars + "]");
        }
    }

    /** A writer closed by an argument's toString, with and without automatic flushing. */
    static void closedMidway() {
        for (boolean flush : new boolean[] {false, true}) {
            StringWriter chars = new StringWriter();
            PrintWriter writer = new PrintWriter(chars, flush);
            attempt("closed midway " + flush, () -> writer.format("a%sb", running(writer::close)));
            System.out.println("  [" + chars + "] error " + writer.checkError());
        }
    }

    public static void main(String[] args) throws InterruptedException {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        constants(args.length + 42);
        closedMidway();
        Locale.setDefault(Locale.US);
        formats();
        arguments();
        closedAndClosing();
        failures();
        locks();
        threads();
        formattables();
    }
}
