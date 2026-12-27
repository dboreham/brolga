// Ends with an uncaught exception. The error captures a deep trace while the filler is held;
// clearing the filler on unwind lets the handler materialize and print that captured trace.
public class FullHeapTrace {
    static byte[][] held = new byte[40000][];
    static int sink;

    static void deep(int depth) {
        if (depth != 0) {
            deep(depth - 1);
            sink += depth;
            return;
        }
        try {
            for (int i = 0; i < held.length; i++) {
                held[i] = new byte[1024];
            }
        } catch (OutOfMemoryError error) {
            held = null;
            throw error;
        }
    }

    public static void main(String[] args) {
        deep(Integer.parseInt(args[0]));
    }
}
