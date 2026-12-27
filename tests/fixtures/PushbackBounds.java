import java.io.IOException;
import java.io.PushbackReader;
import java.io.StringReader;

/** unread on a PushbackReader: closed, without room, and with a bad range. */
public class PushbackBounds {
    interface Action {
        void run(PushbackReader reader) throws IOException;
    }

    static void show(String label, PushbackReader reader, Action action) {
        try {
            action.run(reader);
            System.out.println(label + ": ok");
        } catch (IOException e) {
            System.out.println(label + ": IOException " + e.getMessage());
        } catch (IndexOutOfBoundsException e) {
            System.out.println(label + ": IndexOutOfBoundsException");
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException");
        }
    }

    public static void main(String[] args) throws IOException {
        Action[] actions = {
            r -> r.unread('x'),
            r -> r.unread(new char[] {'x'}),
            r -> r.unread(new char[] {'x'}, 0, 1),
            r -> r.unread(new char[] {'x'}, 2, 5),
            r -> r.unread(new char[0]),
            r -> r.unread((char[]) null),
        };
        for (int i = 0; i < actions.length; i++) {
            PushbackReader closed = new PushbackReader(new StringReader("ab"));
            closed.close();
            show("closed " + i, closed, actions[i]);
        }
        for (int size : new int[] {1, 3}) {
            PushbackReader full = new PushbackReader(new StringReader("abc"), size);
            for (int k = 0; k <= size; k++) {
                show("fill " + size + " " + k, full, r -> r.unread('q'));
            }
            // Ranges that fit the room; those that are also bad are refused either way.
            for (int[] range : new int[][] {{0, 0}, {0, 1}, {0, 2}, {1, 3}, {0, 4}, {3, 2}, {-1, 9}}) {
                PushbackReader reader = new PushbackReader(new StringReader("abc"), size);
                show("range " + size + " " + range[0] + " " + range[1], reader,
                        r -> r.unread("wxyz".toCharArray(), range[0], range[1]));
            }
        }
    }
}
