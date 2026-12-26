/** Native methods of `String` and `Object`, reached only through `Object`'s table. */
public class NativeThroughObject {
    static final class Plain {}

    static void show(Object value, Object other) {
        System.out.println(value.equals(other) + " " + value.equals(value));
        System.out.println(value.hashCode() == other.hashCode());
    }

    public static void main(String[] args) {
        show("table", "table");
        show("table", "other");
        System.out.println(((Object) "text").toString() + " " + ((Object) "text").hashCode());
        Plain plain = new Plain();
        show(plain, new Plain());
        System.out.println(((Object) plain).toString().startsWith("NativeThroughObject$Plain@"));

        // An array selects from `Object`'s table whatever its static type.
        int[] ints = {1, 2};
        System.out.println(ints.equals(ints) + " " + ints.equals(new int[] {1, 2}));
        System.out.println(ints.hashCode() == ((Object) ints).hashCode());
        System.out.println(ints.toString().startsWith("[I@"));
        String[] strings = {"a"};
        System.out.println(strings.equals(strings) + " " + strings.toString().startsWith("[L"));
    }
}
