/** `String`'s native methods, reached only through the `CharSequence` table. */
public class NativeThroughCharSequence {
    static void show(CharSequence text) {
        System.out.println(text.length() + " " + text.isEmpty() + " " + text.charAt(text.length() / 2));
        // Only a String's hash is its text's: a builder's is its identity.
        int hash = text.hashCode();
        System.out.println(text.toString() + " " + text.equals("native"));
        System.out.println(text instanceof String ? hash : 0);
    }

    static <T extends Comparable<T>> int order(T a, T b) {
        return a.compareTo(b);
    }

    public static void main(String[] args) {
        show("native");
        show(new StringBuilder("builder"));
        System.out.println(order("native", "table"));
    }
}
