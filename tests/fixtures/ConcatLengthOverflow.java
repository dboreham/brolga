// A total beyond the string limit, using one valid source string repeatedly.
public class ConcatLengthOverflow {
    public static void main(String[] args) {
        String piece = "x".repeat(1 << 26);
        try {
            String result = piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece + piece;
            System.out.println(result.length());
        } catch (OutOfMemoryError error) {
            System.out.println(error.getMessage());
        }
        System.out.println(piece.length());
    }
}
