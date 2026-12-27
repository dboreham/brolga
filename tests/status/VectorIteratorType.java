import java.util.ListIterator;
import java.util.Vector;

/** Differs: Vector.iterator() hands out a list cursor. */
public class VectorIteratorType {
    public static void main(String[] args) {
        System.out.println(new Vector<String>().iterator() instanceof ListIterator);
    }
}
