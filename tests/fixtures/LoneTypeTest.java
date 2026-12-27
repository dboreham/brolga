import java.lang.reflect.Type;

/** Asks an object about {@code Type} and names no reflection interface anywhere else. */
public class LoneTypeTest {
    public static void main(String[] args) {
        Object value = args.length == 0 ? String.class : "x";
        System.out.println(value instanceof Type);
    }
}
