import java.io.*;
import java.util.*;

/**
 * What Properties.store does with the writer or stream it is given: the text, the flush and no
 * close. The writes between two other calls are joined, as their number and size differ from the
 * JVM's. The date is replaced.
 */
public class PropertiesStoreCalls {
    static final StringBuilder calls = new StringBuilder();
    static final StringBuilder pending = new StringBuilder();

    static String visible(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n").replaceAll("#\\w{3} \\w{3} .*?\\d{4}", "#<date>");
    }

    static void call(String name) {
        if (!pending.isEmpty()) {
            calls.append(" text[").append(visible(pending.toString())).append(']');
            pending.setLength(0);
        }
        calls.append(name);
    }

    static final class Buffered extends BufferedWriter {
        Buffered() {
            super(new StringWriter());
        }

        @Override
        public void write(String s, int off, int len) throws IOException {
            pending.append(s, off, off + len);
            super.write(s, off, len);
        }

        @Override
        public void flush() throws IOException {
            call(" flush");
            super.flush();
        }

        @Override
        public void close() throws IOException {
            call(" close");
            super.close();
        }
    }

    static final class Plain extends Writer {
        String fail = "";

        @Override
        public void write(char[] c, int off, int len) throws IOException {
            pending.append(c, off, len);
            if (fail.equals("write")) {
                throw new IOException("write refused");
            }
        }

        @Override
        public void flush() throws IOException {
            call(" flush");
            if (fail.equals("flush")) {
                throw new IOException("flush refused");
            }
        }

        @Override
        public void close() {
            call(" close");
        }
    }

    static final class Bytes extends OutputStream {
        String fail = "";

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            for (int i = off; i < off + len; i++) {
                pending.append((char) (b[i] & 0xff));
            }
            if (fail.equals("write")) {
                throw new IOException("write refused");
            }
        }

        @Override
        public void flush() throws IOException {
            call(" flush");
            if (fail.equals("flush")) {
                throw new IOException("flush refused");
            }
        }

        @Override
        public void close() {
            call(" close");
        }
    }

    /** Leaves out the date line and the line end after it. */
    static final class Undated extends BufferedWriter {
        private boolean dropped;

        Undated(Writer out) {
            super(out);
        }

        @Override
        public void write(String s) throws IOException {
            if (s.matches("#\\w{3} \\w{3} .*\\d{4}")) {
                dropped = true;
            } else {
                super.write(s);
            }
        }

        @Override
        public void newLine() throws IOException {
            if (dropped) {
                dropped = false;
            } else {
                super.newLine();
            }
        }
    }

    interface Step {
        void run() throws Exception;
    }

    static void show(String label, Step step) {
        calls.setLength(0);
        pending.setLength(0);
        String outcome = "ok";
        try {
            step.run();
        } catch (IOException e) {
            outcome = e.getMessage();
        } catch (Exception e) {
            outcome = e.getClass().getName();
        }
        call("");
        System.out.println(label + ": " + outcome + ";" + calls);
    }

    public static void main(String[] args) {
        Properties one = new Properties();
        one.put("k e:y=#!", "  v a:l\t\u00e9\u20ac\u0001 ");
        String[] comments = {null, "", "c", "x\ny", "x\r\ny\rz", "x\n", "x\r\n", "\n\n", "x\n#y\n!z", "\u20ac\u00e9\nq\u0100"};
        for (String comment : comments) {
            String label = comment == null ? "null" : visible(comment).replace("\u20ac", "<20ac>").replace("\u0100", "<0100>");
            show("BufferedWriter " + label, () -> one.store(new Buffered(), comment));
            show("Writer " + label, () -> one.store(new Plain(), comment));
            show("OutputStream " + label, () -> one.store(new Bytes(), comment));
        }
        show("empty table", () -> new Properties().store(new Plain(), null));
        show("StringWriter", () -> {
            StringWriter w = new StringWriter();
            one.store(w, "c");
            pending.append(w.getBuffer());
        });

        for (String comment : new String[] {null, "c", "x\ny"}) {
            StringWriter undated = new StringWriter();
            show("undated", () -> one.store(new Undated(undated), comment));
            System.out.println(visible(undated.toString()));
        }

        // More text than a buffer holds.
        Properties many = new Properties();
        for (int i = 0; i < 2000; i++) {
            many.put("key" + i, "value" + i);
        }
        for (String kind : new String[] {"Writer", "OutputStream"}) {
            show("many " + kind, () -> {
                if (kind.equals("Writer")) {
                    many.store(new Plain(), "x".repeat(20000));
                } else {
                    many.store(new Bytes(), "x".repeat(20000));
                }
                String text = visible(pending.toString());
                pending.setLength(0);
                calls.append(" text ").append(text.length()).append(' ').append(text.hashCode());
            });
        }

        for (String fail : new String[] {"write", "flush"}) {
            show("Writer fails " + fail, () -> {
                Plain w = new Plain();
                w.fail = fail;
                one.store(w, "c");
            });
            show("OutputStream fails " + fail, () -> {
                Bytes out = new Bytes();
                out.fail = fail;
                one.store(out, "c");
            });
        }

        // With a BufferedWriter the JVM has written the earlier lines by the time it throws, so only
        // the others are shown.
        Properties bad = new Properties();
        bad.put("a", "b");
        bad.put("b", 1);
        show("bad value Writer", () -> bad.store(new Plain(), "c"));
        show("bad value OutputStream", () -> bad.store(new Bytes(), "c"));
        show("null Writer", () -> bad.store((Writer) null, "c"));
        show("null OutputStream", () -> bad.store((OutputStream) null, "c"));

        Properties sub = new Properties() {
            @Override
            public void store(Writer writer, String comments) throws IOException {
                call(" store(Writer)");
                super.store(writer, comments);
            }

            @Override
            public Set<Map.Entry<Object, Object>> entrySet() {
                Set<Map.Entry<Object, Object>> entries = new LinkedHashSet<>();
                for (String key : new String[] {"z", "a", "m"}) {
                    entries.add(Map.entry(key, "of " + key));
                }
                return entries;
            }
        };
        show("subclass Writer", () -> sub.store(new Plain(), null));
        show("subclass OutputStream", () -> sub.store(new Bytes(), null));
    }
}
