// The hook collects while one converted string is live across the next conversion.
public class ConcatSignal {
    static volatile boolean released;
    static volatile boolean done;
    static String result = "before";
    static int conversions;
    static final class Piece {
        final int id;
        Piece(int id) { this.id = id; }
        public String toString() {
            conversions++;
            if (id == 2) {
                System.out.println("ready");
                while (!released) Thread.yield();
            }
            return "value" + id;
        }
    }
    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.gc();
            released = true;
            while (!done) Thread.yield();
            System.out.println(result);
            System.out.println(conversions);
        }));
        result = "p" + new Piece(1) + new Piece(2) + new Piece(3);
        done = true;
    }
}
