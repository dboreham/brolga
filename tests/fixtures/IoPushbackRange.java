import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PushbackInputStream;
import java.io.PushbackReader;
import java.io.StringReader;

/** PushbackReader.unread of an array: which refusal comes, and what the buffer holds after it. */
public class IoPushbackRange {
    static final class Loud extends PushbackReader {
        Loud() {
            super(new StringReader("XYZ"), 8);
        }

        @Override
        public void unread(int c) throws IOException {
            System.out.println("unread(int)");
            super.unread(c);
        }

        @Override
        public void unread(char[] b) throws IOException {
            System.out.println("unread(char[])");
            super.unread(b);
        }

        @Override
        public void unread(char[] b, int off, int len) throws IOException {
            System.out.println("unread(char[], " + off + ", " + len + ")");
            super.unread(b, off, len);
        }
    }

    static String rest(PushbackReader reader) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int c = reader.read(); c >= 0; c = reader.read()) {
            text.append((char) c);
        }
        return text.toString();
    }

    interface Unread {
        void run() throws IOException;
    }

    static void attempt(String name, Unread call) {
        try {
            call.run();
            System.out.println(name + ": ok");
        } catch (IOException e) {
            System.out.println(name + ": " + e.getMessage());
        } catch (NullPointerException e) {
            System.out.println(name + ": NPE");
        }
    }

    static void unread(int size, int held, char[] chars, int off, int len, boolean closed) throws IOException {
        PushbackReader reader = new PushbackReader(new StringReader("XYZ"), size);
        for (int i = 0; i < held; i++) {
            reader.unread('p');
        }
        if (closed) {
            reader.close();
        }
        String result = "ok";
        try {
            reader.unread(chars, off, len);
        } catch (IOException e) {
            result = e.getMessage();
        } catch (NullPointerException e) {
            result = "NPE";
        } catch (IndexOutOfBoundsException e) {
            result = e.toString();
        }
        // A negative length is left unread: the JVM then holds a position past its buffer.
        String left = closed || len < 0 ? "" : " " + rest(reader).replace('\0', '0');
        System.out.println(off + " " + len + ": " + result + left);
    }

    public static void main(String[] args) throws IOException {
        char[] one = {'o'};
        int[][] ranges = {{0, 9}, {-1, 1}, {0, -1}, {3, 0}, {1, 1}, {-1, 20}, {5, 1}, {0, 0}, {0, 1},
            {0, Integer.MIN_VALUE}, {Integer.MAX_VALUE, 1}, {0, 2}, {2, 0}, {-1, 0}, {-1, -1}, {3, -1},
            {0, -5}, {1, -1}};
        for (int[] range : ranges) {
            unread(2, 0, one, range[0], range[1], false);
            unread(2, 1, one, range[0], range[1], false);
            unread(2, 0, one, range[0], range[1], true);
        }
        unread(4, 2, "abcdef".toCharArray(), 0, 6, false);
        unread(4, 0, "abcdef".toCharArray(), 1, 4, false);
        unread(2, 0, null, 0, 0, false);
        unread(2, 0, null, 0, 9, false);
        unread(2, 0, null, 0, 0, true);

        // The other two forms, and the byte stream's three, with room, without it and closed.
        for (int size : new int[] {1, 4}) {
            PushbackReader reader = new PushbackReader(new StringReader("XYZ"), size);
            PushbackInputStream in = new PushbackInputStream(new ByteArrayInputStream(new byte[] {'X'}), size);
            attempt("char", () -> reader.unread('p'));
            attempt("chars", () -> reader.unread(new char[] {'q', 'r'}));
            attempt("no chars", () -> reader.unread(new char[0]));
            attempt("null chars", () -> reader.unread((char[]) null));
            attempt("byte", () -> in.unread('p'));
            attempt("bytes", () -> in.unread(new byte[] {'q', 'r'}));
            attempt("no bytes", () -> in.unread(new byte[0]));
            attempt("null bytes", () -> in.unread((byte[]) null));
            attempt("range of bytes", () -> in.unread(new byte[] {'s', 't'}, 1, 1));
            attempt("null range", () -> in.unread((byte[]) null, 0, 0));
            System.out.println(rest(reader) + " " + new String(in.readAllBytes()));
            reader.close();
            in.close();
            attempt("closed char", () -> reader.unread('p'));
            attempt("closed chars", () -> reader.unread(new char[1]));
            attempt("closed byte", () -> in.unread('p'));
            attempt("closed bytes", () -> in.unread(new byte[1]));
            attempt("closed range", () -> in.unread(new byte[1], 0, 1));
        }

        Loud loud = new Loud();
        loud.unread("ab".toCharArray());
        System.out.println(rest(loud));
    }
}
