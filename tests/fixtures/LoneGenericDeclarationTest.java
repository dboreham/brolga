import java.lang.reflect.GenericDeclaration;

/** Asks an object about {@code GenericDeclaration} and names no reflection interface anywhere else. */
public class LoneGenericDeclarationTest {
    public static void main(String[] args) {
        Object value = args.length == 0 ? String.class : "x";
        System.out.println(value instanceof GenericDeclaration);
    }
}
