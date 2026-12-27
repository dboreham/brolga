import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Writes through handles of array elements and of a buffer view, with reads of the same array on
 * both sides: a handle in a {@code static final} field is the access itself, which changes what
 * the array holds.
 */
public class IndexedHandleFacts {
    private static final VarHandle INTS = MethodHandles.arrayElementVarHandle(int[].class);
    private static final VarHandle WORDS = MethodHandles.arrayElementVarHandle(String[].class);
    private static final VarHandle VIEW =
            MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);

    interface Shape {
    }

    record Square(int side) implements Shape {
    }

    enum Color {
        RED, GREEN
    }

    private static final VarHandle SHAPES = MethodHandles.arrayElementVarHandle(Shape[].class);
    private static final VarHandle SQUARES = MethodHandles.arrayElementVarHandle(Square[].class);
    private static final VarHandle COLORS = MethodHandles.arrayElementVarHandle(Color[].class);

    /** Element types of the program's own. */
    static void own() {
        var shapes = new Shape[1];
        System.out.println(SHAPES.compareAndSet(shapes, 0, (Shape) null, (Shape) new Square(2)));
        System.out.println((Shape) SHAPES.getAndSet(shapes, 0, (Shape) new Square(3)));
        System.out.println(shapes[0]);
        var squares = new Square[] {new Square(4)};
        System.out.println((Square) SQUARES.get(squares, 0));
        try {
            SHAPES.set((Shape[]) squares, 0, (Object) "no shape");
        } catch (ClassCastException e) {
            System.out.println(e.getMessage());
        }
        try {
            SHAPES.getAndSet((Shape[]) squares, 0, (Shape) new Shape() {
            });
        } catch (ArrayStoreException e) {
            System.out.println(e.getMessage());
        }
        var colors = new Color[1];
        SQUARES.setVolatile(squares, 0, new Square(5));
        COLORS.set(colors, 0, Color.GREEN);
        System.out.println(colors[0] + " " + squares[0] + " " + COLORS.accessModeType(VarHandle.AccessMode.SET));
    }

    static int intWrite(int[] a) {
        int before = a[0];
        INTS.set(a, 0, before + 1);
        return before * 100 + a[0];
    }

    static String wordWrite(String[] a) {
        String before = a[0];
        WORDS.set(a, 0, before + "!");
        return before + a[0];
    }

    static int viewWrite(ByteBuffer b) {
        int before = b.array()[3];
        VIEW.set(b, 0, before + 1);
        return before * 100 + b.array()[3];
    }

    static int viewRead(ByteBuffer b, int index) {
        return (int) VIEW.get(b, index);
    }

    static int loop(int[] a) {
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            INTS.set(a, i, i);
            sum += (int) INTS.get(a, i);
        }
        return sum;
    }

    /** A buffer whose offset, limit and array the optimizer can know. */
    static int fresh() {
        var b = ByteBuffer.allocate(8);
        VIEW.set(b, 0, 7);
        VIEW.set(b, 4, 8);
        return (int) VIEW.get(b, 0) * 10 + (int) VIEW.get(b, 4);
    }

    public static void main(String[] args) {
        var ints = new int[] {1, 2, 3};
        var words = new String[] {"w"};
        var bytes = ByteBuffer.wrap(new byte[8], 0, 8);
        for (int round = 0; round < 3; round++) {
            System.out.println(intWrite(ints));
            System.out.println(wordWrite(words));
            System.out.println(viewWrite(bytes));
            System.out.println(viewRead(bytes, round));
            System.out.println(viewRead(bytes.slice(round, 4), 0));
            System.out.println(loop(ints));
            System.out.println(fresh());
        }
        own();
        try {
            viewRead(bytes, 5);
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
    }
}
