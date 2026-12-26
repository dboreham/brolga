/** A null argument that fails inside the class library. */
public class LibraryNullMessage {
    public static void main(String[] args) {
        try {
            "a".compareTo(null);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }
}
