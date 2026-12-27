import java.lang.reflect.AnnotatedElement;

/** Asks an object about {@code AnnotatedElement} and names no reflection interface anywhere else. */
public class LoneAnnotatedElementTest {
    public static void main(String[] args) {
        Object value = args.length == 0 ? String.class : "x";
        System.out.println(value instanceof AnnotatedElement);
    }
}
