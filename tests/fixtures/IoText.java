import java.io.*;
import java.util.concurrent.Callable;
import java.nio.charset.*;
import java.util.Arrays;
import java.util.Formatter;
import java.util.UnknownFormatConversionException;

/** PrintStream, PrintWriter, OutputStreamWriter and BufferedWriter as seen by recording streams. */
public class IoText {
    public static void main(String[] args) throws Exception {
        P7.main(args);
        P8.main(args);
        P9.main(args);
        P10.main(args);
        P11.main(args);
        P12.main(args);
        Lines.main(args);
        PrintWhileClosing.main(args);
        NullTexts.main(args);
        FormatCalls.main(args);
    }

    /** Which prints made during a PrintStream's close throw, and which only set the error flag. */
    static class PrintWhileClosing {
        static final StringBuilder log = new StringBuilder();
        static PrintStream stream;
        static String at;
        static Runnable action;

        static void hook(String here) {
            if (here.equals(at)) {
                at = "";
                log.append(" {");
                action.run();
                log.append(" }");
            }
        }

        static class Target extends OutputStream {
            public void write(int b) { log.append(" w(" + b + ")"); }
            public void write(byte[] b, int off, int len) { log.append(" wa" + len); hook("write"); }
            public void flush() { log.append(" F"); hook("flush"); }
            public void close() { log.append(" C"); hook("close"); }
        }

        static class Overriding extends PrintStream {
            int closes;
            Overriding() { super(new Target()); }
            @Override public void close() {
                if (++closes == 2) hook("second close");
                super.close();
            }
        }

        static void attempt(String label, Runnable run) {
            String result = "ok";
            try {
                run.run();
            } catch (IllegalStateException e) {
                result = e.getMessage();
            }
            System.out.println(label + " " + result + ":" + log);
            log.setLength(0);
        }

        public static void main(String[] args) {
            for (String where : new String[] {"write", "flush", "second close", "close"}) {
                for (String what : new String[] {"print", "println", "empty", "byte"}) {
                    stream = new Overriding();
                    // The close writes the replacement for the lone surrogate.
                    stream.print("a\ud800");
                    log.setLength(0);
                    action = switch (what) {
                        case "print" -> () -> stream.print("y");
                        case "println" -> () -> stream.println("");
                        case "empty" -> () -> stream.print("");
                        default -> () -> stream.write('y');
                    };
                    at = where;
                    attempt(where + " " + what, stream::close);
                    at = "";
                    System.out.println("  checkError " + stream.checkError());
                    log.setLength(0);
                    attempt("  print after", () -> stream.print("z"));
                    attempt("  close again", stream::close);
                }
            }
        }
    }

    /** lines() reads as the stream is consumed, and LineNumberReader counts an unterminated last line. */
    static class Lines {
        static BufferedReader abc() {
            return new BufferedReader(new StringReader("a\nb\nc\n"));
        }

        static void lines() throws IOException {
            BufferedReader r = abc();
            var s = r.lines();
            System.out.println("read before consuming: " + r.readLine() + " " + s.findFirst().orElse(null) + " " + r.readLine());
            r = abc();
            var it = r.lines().iterator();
            System.out.println("interleaved: " + it.next() + " " + r.readLine() + " " + it.next() + " " + it.hasNext());
            r = abc();
            System.out.println("limit: " + r.lines().limit(1).toList() + " " + r.readLine());
            r = abc();
            System.out.println("limit 0: " + r.lines().limit(0).toList() + " " + r.readLine());
            r = abc();
            System.out.println("anyMatch: " + r.lines().anyMatch("b"::equals) + " " + r.readLine());
            r = abc();
            System.out.println("count twice: " + r.lines().count() + " " + r.lines().count());
            r = abc();
            var closed = r.lines();
            r.close();
            try {
                closed.toList();
            } catch (UncheckedIOException e) {
                System.out.println("closed: " + e.getMessage());
            }
        }

        /** Each op is r, bN (bulk read), sN (skip), l, m or x, printed with the line number after it. */
        static void count(String input, String ops) throws IOException {
            LineNumberReader r = new LineNumberReader(new StringReader(input));
            StringBuilder out = new StringBuilder(input.replace("\n", "N").replace("\r", "R") + " " + ops + ":");
            for (String op : ops.split(",")) {
                int n = op.length() > 1 ? Integer.parseInt(op.substring(1)) : 0;
                Object result = switch (op.charAt(0)) {
                    case 'r' -> r.read();
                    case 'b' -> r.read(new char[n], 0, n);
                    case 's' -> r.skip(n);
                    case 'l' -> r.readLine();
                    case 'm' -> {
                        r.mark(100);
                        yield "m";
                    }
                    default -> {
                        r.reset();
                        yield "x";
                    }
                };
                out.append(' ').append(result).append('/').append(r.getLineNumber());
            }
            System.out.println(out);
        }

        /** ready() drops the '\n' of a "\r\n" pair once, and the next '\n' still ends its own line. */
        static void readyAfterReturn() throws IOException {
            for (String text : new String[] {"\r\n", "\r\n\n", "a\r\n\nb", "\r\n\r", "\r\n\n\n", "\ra", "\r\r\n\n"}) {
                for (int size : new int[] {1, 2, 64}) {
                    BufferedReader[] readers = {
                        new BufferedReader(new StringReader(text), size), new LineNumberReader(new StringReader(text), size)
                    };
                    for (BufferedReader r : readers) {
                        String first = r.readLine();
                        boolean ready = r.ready();
                        boolean again = r.ready();
                        int c = r.read();
                        String second = r.readLine();
                        String third = r.readLine();
                        String line = size + " " + text + " ready: " + first + " " + ready + " " + again + " " + c + " " + second
                                + " " + third;
                        if (r instanceof LineNumberReader numbered) {
                            line += " @" + numbered.getLineNumber();
                        }
                        System.out.println(line.replace("\n", "N").replace("\r", "R"));
                    }
                }
            }
        }

        /** When the end of input ends a line, around a mark at the last char of the text or past it. */
        static void endsAfterMarks() throws IOException {
            String[][] cases = {
                {"ab", "r,r,m,r,x,r"}, {"ab", "b2,m,r,x,r"}, {"ab", "b2,m,b1,x,b1,r"}, {"ab", "b2,m,l,x,l"},
                {"ab", "b2,r,m,r,x,r"}, {"ab", "b2,m,x,r"}, {"ab", "r,m,r,r,x,r,r"}, {"ab", "m,l,x,l,l"},
                {"ab", "b2,m,s9,x,r"}, {"ab\n", "b3,m,r,x,r"}, {"ab\r", "b3,m,l,x,l"}, {"a\r\n", "b3,m,r,x,r"},
                {"", "m,r,x,r"},
            };
            for (String[] c : cases) {
                count(c[0], c[1]);
            }
        }

        /** Gives the parts in turn. A null part is an end that isn't the last one, or an exception. */
        static Reader pausing(boolean throwing, String... parts) {
            return new Reader() {
                int next;

                @Override
                public int read(char[] b, int off, int len) throws IOException {
                    if (next == parts.length) {
                        return -1;
                    }
                    String s = parts[next];
                    if (s == null) {
                        next++;
                        if (throwing) {
                            throw new IOException("paused");
                        }
                        return -1;
                    }
                    int n = Math.min(len, s.length());
                    s.getChars(0, n, b, off);
                    if (n < s.length()) {
                        parts[next] = s.substring(n);
                    } else {
                        next++;
                    }
                    return n;
                }

                @Override
                public void close() {
                }
            };
        }

        /** One of r (read), a (array read), s (skip 1) or l (readLine), with what it gave. */
        static String step(BufferedReader in, char op) {
            char[] b = new char[9];
            String out;
            try {
                out = switch (op) {
                    case 'r' -> String.valueOf(in.read());
                    case 'a' -> {
                        int n = in.read(b, 0, 9);
                        yield n < 0 ? "-1" : "[" + new String(b, 0, n) + "]";
                    }
                    case 's' -> String.valueOf(in.skip(1));
                    default -> String.valueOf(in.readLine());
                };
            } catch (IOException e) {
                out = e.getMessage();
            }
            String line = " " + op + " " + out.replace("\n", "N").replace("\r", "R");
            return in instanceof LineNumberReader numbered ? line + " @" + numbered.getLineNumber() : line;
        }

        /**
         * A '\n' that arrives after an end or an exception that followed its '\r': which read
         * consumed the '\r' and which met the interruption both matter to a LineNumberReader.
         */
        static void returnAcrossAnEnd() {
            String[][] texts = {{"x\r"}, {"x\r\n"}, {"x\r", "ab"}};
            for (boolean throwing : new boolean[] {false, true}) {
                for (boolean numbered : new boolean[] {false, true}) {
                    for (String[] text : texts) {
                        String[] parts = Arrays.copyOf(text, text.length + 2);
                        parts[text.length + 1] = "\nz\n";
                        for (String first : new String[] {"rr", "l", "a", "ss"}) {
                            for (String middle : new String[] {"", "r", "a", "s", "l", "rr", "lr", "al"}) {
                                for (char last : "rasl".toCharArray()) {
                                    Reader source = pausing(throwing, parts.clone());
                                    BufferedReader in = numbered ? new LineNumberReader(source) : new BufferedReader(source);
                                    StringBuilder out = new StringBuilder(numbered ? "numbered:" : "buffered:");
                                    for (char op : first.toCharArray()) {
                                        out.append(step(in, op));
                                    }
                                    out.append(" |");
                                    for (char op : middle.toCharArray()) {
                                        out.append(step(in, op));
                                    }
                                    out.append(" |").append(step(in, last)).append(step(in, 'l')).append(step(in, 'l'));
                                    System.out.println(out);
                                }
                            }
                        }
                    }
                }
            }
        }

        public static void main(String[] args) throws IOException {
            lines();
            readyAfterReturn();
            endsAfterMarks();
            returnAcrossAnEnd();
            try {
                new BufferedReader(new StringReader("ab")).read(null, 0, 0);
            } catch (NullPointerException e) {
                System.out.println("read into no array refused");
            }
            String[][] cases = {
                {"abc", "r,r,r,l,r"}, {"abc", "r,l,r"}, {"ab", "b2,l"}, {"ab", "b2,b2,l"}, {"a\r", "r,r,l"}, {"", "r,l"},
                {"abc", "r,s2,r"}, {"abc", "r,s2,l"}, {"abc", "s2,s1,s1,r"}, {"abc", "b2,s1,r"}, {"abc", "b3,s1,r"},
                {"abc", "r,r,r,s1,r"}, {"abc", "r,r,r,s0,r"}, {"abc", "s1,s5"}, {"abc", "s3,s1"}, {"abc", "s3,b1"},
                {"abc", "s3,l"}, {"abc", "r,b2,s1"}, {"a\nbc", "r,s2,r,r"}, {"a\nbc", "s2,s2,r"}, {"abc\n", "s4,r"},
                {"a\r\nb", "s2,l,l"}, {"abc", "r,m,s2,x,s5"}, {"abc", "r,m,r,r,l,x,l"},
            };
            for (String[] c : cases) {
                count(c[0], c[1]);
            }
        }
    }

    static class P7 {
        static StringBuilder log = new StringBuilder();
        static class Rec extends OutputStream {
            public void write(int b) { log.append(" w(" + (char) b + ")"); }
            public void write(byte[] b, int off, int len) { log.append(" wa(" + new String(b, off, len) + ")"); }
            public void flush() { log.append(" F"); }
            public void close() { log.append(" C"); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            for (boolean af : new boolean[] {true, false}) {
                PrintStream p = new PrintStream(new Rec(), af);
                p.print("ab"); show(af + " print(ab)");
                p.print(""); show(af + " print()");
                p.print("a\nb"); show(af + " print(a\\nb)");
                p.println("x"); show(af + " println(x)");
                p.println(); show(af + " println()");
                p.print('c'); show(af + " print(c)");
                p.print('\n'); show(af + " print(nl)");
                p.print(12); show(af + " print(12)");
                p.println(new char[] {'h', 'i'}); show(af + " println(hi)");
                p.write('z'); show(af + " write(z)");
                p.write('\n'); show(af + " write(nl)");
                p.write(new byte[] {'q', 'r'}, 0, 2); show(af + " write(qr)");
                p.write(new byte[] {'s'}); show(af + " write(byte[])");
                p.writeBytes(new byte[] {'t'}); show(af + " writeBytes");
                p.append("ap"); show(af + " append");
                p.print("é"); show(af + " print(é)");
                p.flush(); show(af + " flush");
                System.out.println(af + " checkError " + p.checkError());
                p.close(); show(af + " close");
                p.close(); show(af + " close2");
                p.print("after"); show(af + " print after close");
                System.out.println(af + " checkError " + p.checkError());
            }
            PrintWriter w = new PrintWriter(new Rec(), true);
            w.print("ab"); show("pw print");
            w.println("x"); show("pw println");
            w.write("yy"); show("pw write");
            w.flush(); show("pw flush");
            w.close(); show("pw close");
            w.print("after"); show("pw after");
            System.out.println("pw checkError " + w.checkError());
            PrintWriter w2 = new PrintWriter(new Rec());
            w2.println("x"); show("pw2 println");
            w2.print("y".repeat(9000)); System.out.println("pw2 big:" + log.length()); log.setLength(0);
            w2.flush(); System.out.println("pw2 flush:" + log.length() + log.substring(log.length() - 3)); log.setLength(0);
        }
    }

    static class P8 {
        static StringBuilder log = new StringBuilder();
        static class Rec extends OutputStream {
            public void write(int b) { log.append(" w" + (b & 0xff)); }
            public void write(byte[] b, int off, int len) {
                log.append(" wa[" + len + ":");
                for (int i = 0; i < Math.min(len, 6); i++) log.append(Integer.toHexString(b[off + i] & 0xff)).append(',');
                log.append("]");
            }
            public void flush() { log.append(" F"); }
            public void close() { log.append(" C"); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            PrintStream p = new PrintStream(new Rec(), false, StandardCharsets.UTF_8);
            p.print("y".repeat(20000)); show("ps 20000");
            p.print('\ud83d'); show("ps hi");
            p.print('\ude00'); show("ps lo");
            p.print("a\ud83d"); show("ps a+hi");
            p.print("\ude00b"); show("ps lo+b");
            p.print("\ud83d"); show("ps hi2");
            p.print("c"); show("ps c after hi");
            p.print("\ude00"); show("ps lone lo");
            p.flush(); show("ps flush");
            p.print("\ud83d"); show("ps hi3");
            p.close(); show("ps close with pending hi");
            PrintStream a = new PrintStream(new Rec(), false, StandardCharsets.US_ASCII);
            a.print("é😀\ud800x"); show("ascii");
            PrintStream l = new PrintStream(new Rec(), false, StandardCharsets.ISO_8859_1);
            l.print("é😀\ud800x"); show("latin1");
            PrintStream u = new PrintStream(new Rec(), false, StandardCharsets.UTF_16);
            u.print("ab"); show("utf16 1");
            u.print("c"); show("utf16 2");
            OutputStreamWriter w = new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8);
            w.write("y".repeat(20000)); show("osw 20000");
            w.write("ab"); show("osw ab");
            w.write('\ud83d'); show("osw hi");
            w.flush(); show("osw flush");
            w.write('\ude00'); show("osw lo");
            w.flush(); show("osw flush2");
            w.write("\ud83d"); w.close(); show("osw close with hi");
            w.close(); show("osw close2");
            try { w.write("x"); } catch (IOException e) { System.out.println("osw after close " + e); }
            try { w.flush(); } catch (IOException e) { System.out.println("osw flush after close " + e); }
            System.out.println(new OutputStreamWriter(new Rec()).getEncoding() + " " + new OutputStreamWriter(new Rec(), "latin1").getEncoding() + " " + new OutputStreamWriter(new Rec(), StandardCharsets.UTF_16LE).getEncoding());
            try { new OutputStreamWriter(new Rec(), "nope"); } catch (UnsupportedEncodingException e) { System.out.println(e); }
            BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8), 4);
            bw.write("ab"); show("bw ab");
            bw.write("cde"); show("bw cde");
            bw.write("fghijk"); show("bw fghijk");
            bw.newLine(); show("bw nl");
            bw.flush(); show("bw flush");
        }
    }

    static class P9 {
        static StringBuilder log = new StringBuilder();
        static class Rec extends OutputStream {
            public void write(int b) { log.append(" w" + (b & 0xff)); }
            public void write(byte[] b, int off, int len) { log.append(" wa" + len); }
            public void flush() { log.append(" F"); }
            public void close() { log.append(" C"); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            for (boolean af : new boolean[] {true, false}) {
                PrintStream p = new PrintStream(new Rec(), af, StandardCharsets.UTF_8);
                p.print("y".repeat(20000)); show(af + " 20000");
                p.print("y".repeat(8191) + "\n"); show(af + " 8191+nl");
                p.print('\ud83d'); show(af + " hi");
                p.print("x"); show(af + " x after hi");
                p.print('\ud83d'); show(af + " hi2");
                p.println(); show(af + " println after hi");
                p.print('\ud83d'); show(af + " hi3");
                p.flush(); show(af + " flush with hi");
                p.close(); show(af + " close with hi");
                PrintStream q = new PrintStream(new Rec(), af, StandardCharsets.UTF_8);
                q.print("ab"); q.close(); show(af + " close after ab");
                PrintStream r = new PrintStream(new Rec(), af, StandardCharsets.UTF_16);
                r.close(); show(af + " utf16 close fresh");
                PrintStream t = new PrintStream(new Rec(), af, StandardCharsets.UTF_16);
                t.print(""); show(af + " utf16 empty"); t.print("a"); show(af + " utf16 a"); t.write('x'); show(af + " utf16 write"); t.print("b"); show(af + " utf16 b");
                PrintStream u = new PrintStream(new Rec(), af, StandardCharsets.UTF_8);
                u.println((String) null); show(af + " println null");
                u.print((Object) null); show(af + " print null obj");
                u.println((char[]) new char[0]); show(af + " println empty char[]");
                try { u.print((char[]) null); } catch (NullPointerException e) { show(af + " print null char[] NPE"); }
                try { u.println((char[]) null); } catch (NullPointerException e) { show(af + " println null char[] NPE"); }
                u.append(null); show(af + " append null");
                u.append(null, 1, 3); show(af + " append null range");
                try { u.write(null, 0, 1); } catch (NullPointerException e) { show(af + " write null NPE"); }
                try { u.write(new byte[2], 1, 2); } catch (IndexOutOfBoundsException e) { show(af + " write oob " + e.getClass().getSimpleName() + " " + e.getMessage()); }
                System.out.println(u.charset());
            }
        }
    }

    static class P10 {
        static StringBuilder log = new StringBuilder();
        static class Sub extends PrintStream {
            Sub(boolean af) { super(new ByteArrayOutputStream(), af); }
            public void write(int b) { log.append(" W(" + b + ")"); super.write(b); }
            public void write(byte[] b, int off, int len) { log.append(" WA(" + len + ")"); super.write(b, off, len); }
            public void write(byte[] b) throws IOException { log.append(" WB(" + b.length + ")"); super.write(b); }
            public void writeBytes(byte[] b) { log.append(" WBS(" + b.length + ")"); super.writeBytes(b); }
            public void flush() { log.append(" FL"); super.flush(); }
            public void print(String s) { log.append(" pS"); super.print(s); }
            public void print(Object o) { log.append(" pO"); super.print(o); }
            public void print(char[] c) { log.append(" pC"); super.print(c); }
            public void print(int i) { log.append(" pI"); super.print(i); }
            public void print(char c) { log.append(" pc"); super.print(c); }
            public void println() { log.append(" ln"); super.println(); }
            public PrintStream append(CharSequence s) { log.append(" ap"); return super.append(s); }
            public void close() { log.append(" CL"); super.close(); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            for (boolean af : new boolean[] {true, false}) {
                Sub p = new Sub(af);
                p.print("ab"); show(af + " print(ab)");
                p.println("x"); show(af + " println(x)");
                p.println(5); show(af + " println(5)");
                p.println('c'); show(af + " println(c)");
                p.println(new char[] {'q'}); show(af + " println(char[])");
                p.println((Object) "o"); show(af + " println(Object)");
                p.println(); show(af + " println()");
                p.print(1.5); show(af + " print(1.5)");
                p.print(true); show(af + " print(true)");
                p.append("s"); show(af + " append");
                p.append('z'); show(af + " append(c)");
                p.append("abc", 0, 2); show(af + " append range");
                p.write(new byte[] {1, 2}); show(af + " write(byte[])");
                p.writeBytes(new byte[] {1, 2}); show(af + " writeBytes");
                System.out.println(af + " check " + p.checkError()); show(af + " after checkError");
                p.close(); show(af + " close");
                p.print("after"); show(af + " print after close");
                System.out.println(af + " check " + p.checkError()); show(af + " after checkError");
            }
        }
    }

    static class P11 {
        static StringBuilder log = new StringBuilder();
        static class Rec extends OutputStream {
            public void write(int b) { log.append(" w" + (b & 0xff)); }
            public void write(byte[] b, int off, int len) { log.append(" wa" + len); }
            public void flush() { log.append(" F"); }
            public void close() { log.append(" C"); }
        }
        static class Sub extends PrintStream {
            Sub(boolean af) { super(new Rec(), af, StandardCharsets.UTF_8); }
            public void write(byte[] b, int off, int len) { log.append(" WA(" + len + ")"); super.write(b, off, len); }
            public void flush() { log.append(" FL"); super.flush(); }
            public void close() { log.append(" CL"); super.close(); log.append(" out=" + (out == null ? "null" : "set")); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            for (boolean af : new boolean[] {true, false}) {
                Sub s = new Sub(af); s.close(); show(af + " sub close");
                s = new Sub(af); s.print('\ud83d'); s.close(); show(af + " sub close pending");
                s.close(); show(af + " sub close twice");
                System.out.println(s.checkError()); show(af + " checkError after close");
                PrintStream p = new PrintStream(new Rec(), af, StandardCharsets.UTF_8);
                p.print("€".repeat(3000)); show(af + " euro3000");
                p.print("😀".repeat(3000)); show(af + " emoji3000");
                p.print("a".repeat(8191) + "😀"); show(af + " 8191+emoji");
                PrintStream u = new PrintStream(new Rec(), af, StandardCharsets.UTF_16);
                u.print("\ud800x"); show(af + " utf16 lone");
                PrintStream l = new PrintStream(new Rec(), af, StandardCharsets.ISO_8859_1);
                l.print("€😀"); show(af + " latin1 euro emoji");
            }
            for (int n : new int[] {100, 8191, 8192, 8193, 9000, 20000, 100000}) {
                PrintWriter w = new PrintWriter(new Rec());
                w.print("a".repeat(n)); show("pw " + n);
                w.flush(); show("pw flush " + n);
                OutputStreamWriter o = new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8);
                o.write("a".repeat(n)); show("osw " + n);
                o.flush(); show("osw flush " + n);
                BufferedWriter b = new BufferedWriter(new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8));
                b.write("a".repeat(n)); show("bw " + n);
                b.flush(); show("bw flush " + n);
                OutputStreamWriter o2 = new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8);
                for (int i = 0; i < n; i++) o2.write('a');
                show("osw chars " + n);
            }
            OutputStreamWriter o = new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8);
            o.write("€".repeat(3000)); show("osw euro3000");
            o.write("a".repeat(5000)); show("osw then 5000a");
            for (String cs : new String[] {"UTF-8", "US-ASCII", "ISO-8859-1", "UTF-16", "UTF-16BE", "UTF-16LE", "utf8", "latin1", "ascii"}) {
                System.out.println(cs + " -> " + new OutputStreamWriter(new Rec(), cs).getEncoding() + " / " + new InputStreamReader(new ByteArrayInputStream(new byte[0]), cs).getEncoding() + " / " + Charset.forName(cs).name() + " " + Charset.forName(cs).aliases().size());
            }
            show("enc");
        }
    }

    static class P12 {
        static StringBuilder log = new StringBuilder();
        static int fail = 0;
        static class Rec extends OutputStream {
            public void write(int b) throws IOException { if (fail-- > 0) throw new IOException("x"); log.append(" w" + (b & 0xff)); }
            public void write(byte[] b, int off, int len) throws IOException { if (fail-- > 0) throw new IOException("x"); log.append(" wa" + len); }
            public void flush() { log.append(" F"); }
            public void close() { log.append(" C"); }
        }
        static void show(String label) { System.out.println(label + ":" + log); log.setLength(0); }
        public static void main(String[] args) throws Exception {
            int[][] seqs = {{513}, {600}, {1000}, {1024}, {1025}, {2000}, {4097}, {400, 400}, {400, 200}, {500, 13}, {500, 12}, {511, 1, 1}, {600, 600, 600}, {3000, 3000, 3000}, {5000, 5000}};
            for (int[] seq : seqs) {
                OutputStreamWriter o = new OutputStreamWriter(new Rec(), StandardCharsets.UTF_8);
                StringBuilder lab = new StringBuilder("osw");
                for (int n : seq) { o.write("a".repeat(n)); lab.append(" " + n); }
                for (int i = 0; i < 600; i++) o.write('b');
                show(lab + " then 600 chars");
                PrintStream p = new PrintStream(new Rec(), false, StandardCharsets.UTF_8);
                lab = new StringBuilder("ps");
                for (int n : seq) { p.print("a".repeat(n)); lab.append(" " + n); }
                show(lab.toString());
            }
            PrintStream p = new PrintStream(new Rec(), true, StandardCharsets.UTF_8);
            p.close(); p.flush(); System.out.println(p.checkError()); show("flush after close");
            p = new PrintStream(new Rec(), true, StandardCharsets.UTF_8);
            p.close(); p.write('a'); System.out.println(p.checkError()); show("write after close");
            p = new PrintStream(new Rec(), true, StandardCharsets.UTF_8);
            p.close(); p.append('a'); System.out.println(p.checkError()); show("append after close");
            p = new PrintStream(new Rec(), true, StandardCharsets.UTF_8);
            fail = 1; p.print("ab"); System.out.println(p.checkError()); p.print("cd"); System.out.println(p.checkError()); show("fail once");
            p.close(); show("close after fail");
            PrintStream inner = new PrintStream(new Rec(), false, StandardCharsets.ISO_8859_1);
            System.out.println(new PrintStream(inner).charset() + " " + new PrintStream(new Rec()).charset() + " " + new PrintStream(new Rec(), true, "latin1").charset());
            try { new PrintStream(new Rec(), true, "nope"); } catch (UnsupportedEncodingException e) { System.out.println("UEE " + e.getMessage()); }
            try { new PrintStream((OutputStream) null); } catch (NullPointerException e) { System.out.println("NPE " + e.getMessage()); }
            PrintWriter w = new PrintWriter(new Rec(), true);
            w.print("a"); w.println(); show("pw println()");
            w.close(); show("pw close");
            w.print("x"); System.out.println(w.checkError()); show("pw after close");
            w = new PrintWriter(new Rec(), false); fail = 1; w.print("ab"); w.flush(); System.out.println(w.checkError()); show("pw fail");
            StringWriter sw = new StringWriter(); w = new PrintWriter(sw); w.print(1.5f); w.println(true); w.write("xyz", 1, 1); w.append(null); w.println((Object) null); w.flush(); System.out.println("[" + sw + "]");
            Writer ow = new OutputStreamWriter(new Rec()); ow.close(); try { ow.write("a"); } catch (IOException e) { System.out.println(e); } try { ow.flush(); } catch (IOException e) { System.out.println(e); } ow.close(); show("osw closed");
        }
    }

    /** A null string in StringWriter's ranged write, and a null array given to a buffered reader. */
    static final class NullTexts {
        static void show(String label, Callable<?> action) {
            try {
                System.out.println(label + ": " + action.call());
            } catch (Exception e) {
                System.out.println(label + ": " + e.getClass().getSimpleName()
                        + (e instanceof NullPointerException ? " " + e.getMessage() : ""));
            }
        }

        public static void main(String[] args) {
            StringWriter w = new StringWriter();
            int[][] ranges = {{0, 0}, {0, 1}, {1, 3}, {4, 0}, {-1, 0}, {5, 0}, {0, 5}, {2, -1}};
            for (int[] r : ranges) {
                show("null string " + r[0] + " " + r[1], () -> {
                    w.write((String) null, r[0], r[1]);
                    return w;
                });
            }
            char[] none = null;
            show("buffered read of null", () -> new BufferedReader(new StringReader("a")).read(none, 0, 0));
            show("line number read of null", () -> new LineNumberReader(new StringReader("a")).read(none, 0, 1));
        }
    }

    /** What format asks of its target: literal text comes as a range of the format string. */
    static final class FormatCalls {
        static final class Told implements Appendable {
            public Appendable append(CharSequence text) {
                System.out.println("  append [" + text + "]");
                return this;
            }

            public Appendable append(CharSequence text, int from, int to) {
                System.out.println("  append [" + text + "] " + from + " " + to);
                return this;
            }

            public Appendable append(char c) {
                System.out.println("  append char [" + c + "]");
                return this;
            }
        }

        static final class Stream extends PrintStream {
            Stream() {
                super(new ByteArrayOutputStream());
            }

            @Override
            public PrintStream append(CharSequence text) {
                System.out.println("  append [" + text + "]");
                return super.append(text);
            }

            @Override
            public PrintStream append(CharSequence text, int from, int to) {
                System.out.println("  append " + from + " " + to);
                return super.append(text, from, to);
            }
        }

        public static void main(String[] args) {
            for (String format : new String[] {"ab", "a%sb", "x%%y%nz", "%s|%3s|", "%1$s %<s.", "ab%q"}) {
                System.out.println("format [" + format + "]");
                try {
                    new Formatter((Appendable) new Told()).format(format, "q", "r");
                    new Stream().format(format, "q", "r");
                } catch (UnknownFormatConversionException e) {
                    System.out.println("  unknown conversion");
                }
            }
            Object loud = new Object() {
                @Override
                public String toString() {
                    System.out.println("  toString");
                    return "t";
                }
            };
            Stream closed = new Stream();
            closed.close();
            System.out.println("closed " + closed.checkError());
            closed.format("a%s", loud).printf("%q").format((String) null);
            System.out.println("closed after format " + closed.checkError());
        }
    }
}
