import java.io.*;

/** What each writer throws for a range that does not fit. */
public class WriterRanges {
    interface Make {
        Writer make() throws IOException;
    }

    interface Call {
        void on(Writer writer) throws IOException;
    }

    static void run(String name, Make make, Call call) {
        try {
            call.on(make.make());
            System.out.println(name + ": written");
        } catch (NullPointerException e) {
            System.out.println(name + ": NullPointerException");
        } catch (IOException | RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        String[] names = {"CharArrayWriter", "OutputStreamWriter", "closed OutputStreamWriter", "StringWriter",
            "BufferedWriter", "PrintWriter", "Writer"};
        Make[] makers = {
            CharArrayWriter::new,
            () -> new OutputStreamWriter(new ByteArrayOutputStream()),
            () -> {
                Writer w = new OutputStreamWriter(new ByteArrayOutputStream());
                w.close();
                return w;
            },
            StringWriter::new,
            () -> new BufferedWriter(new StringWriter()),
            () -> new PrintWriter(new StringWriter()),
            () -> new Writer() {
                @Override
                public void write(char[] c, int off, int len) {
                    System.out.println("  chars " + off + " " + len);
                }

                @Override
                public void flush() {}

                @Override
                public void close() {}
            },
        };
        int[][] ranges = {{-1, 1}, {0, -1}, {2, 5}, {4, 0}, {3, 1}, {3, 0}, {1, Integer.MAX_VALUE}, {-1, -1}};
        for (int i = 0; i < makers.length; i++) {
            for (int[] r : ranges) {
                // On this length the JVM runs out of memory in some writers, and others check nothing.
                if (r[1] == Integer.MAX_VALUE && !names[i].equals("StringWriter") && !names[i].equals("PrintWriter")) {
                    continue;
                }
                run(names[i] + " string " + r[0] + "," + r[1], makers[i], w -> w.write("abc", r[0], r[1]));
            }
            run(names[i] + " null string", makers[i], w -> w.write((String) null, 0, 0));
        }
        for (int i = 1; i <= 2; i++) {
            for (int[] r : ranges) {
                run(names[i] + " array " + r[0] + "," + r[1], makers[i], w -> w.write("abc".toCharArray(), r[0], r[1]));
            }
        }
    }
}
