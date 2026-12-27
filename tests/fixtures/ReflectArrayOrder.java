import java.lang.reflect.Array;

/** Which refusal of {@code Array.newInstance} wins when several arguments are wrong. */
public class ReflectArrayOrder {
    interface Action {
        Object run();
    }

    static void attempt(String label, Action action) {
        try {
            System.out.println(label + ": " + action.run().getClass().getName().length());
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        int[] tooMany = new int[256];
        tooMany[255] = -1;
        attempt("256 dimensions, one negative", () -> Array.newInstance(String.class, tooMany));
        attempt("256 dimensions of void", () -> Array.newInstance(void.class, tooMany));
        attempt("256 dimensions of null", () -> Array.newInstance(null, tooMany));
        attempt("256 zeros", () -> Array.newInstance(int.class, new int[256]));
        int[] most = new int[255];
        most[254] = -1;
        attempt("255 dimensions, one negative", () -> Array.newInstance(String.class, most));
        attempt("255 dimensions of an array, one negative",
                () -> Array.newInstance(String[].class, most));
        attempt("255 dimensions of void, one negative", () -> Array.newInstance(void.class, most));
        attempt("null, no lengths", () -> Array.newInstance(null, (int[]) null));
        attempt("void, no lengths", () -> Array.newInstance(void.class, (int[]) null));

        Class<?> rank = String.class;
        for (int i = 0; i < 255; i++) {
            rank = Array.newInstance(rank, 0).getClass();
        }
        Class<?> deepest = rank;
        attempt("one past the deepest, negative", () -> Array.newInstance(deepest, new int[] {-1}));
        attempt("one past the deepest, zero", () -> Array.newInstance(deepest, new int[] {0}));
        attempt("one past the deepest, negative length", () -> Array.newInstance(deepest, -1));
        System.out.println(deepest.getName().length());
    }
}
