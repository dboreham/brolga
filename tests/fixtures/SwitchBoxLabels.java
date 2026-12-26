/** Constant labels of a pattern switch on a boxed number or character (JLS 14.11.1, 15.28.2). */
public class SwitchBoxLabels {
    static String character(Character c) {
        return switch (c) {
            case 'a' -> "a";
            case '\uffff' -> "last";
            case Character x when x > 'm' -> "late";
            case Character x -> "other";
        };
    }

    static String bytes(Byte b) {
        return switch (b) {
            case 1 -> "one";
            case -128 -> "least";
            case Byte x -> "byte " + x;
        };
    }

    static String shorts(Short s) {
        return switch (s) {
            case 1 -> "one";
            case -32768 -> "least";
            case Short x -> "short " + x;
        };
    }

    static String integers(Integer i) {
        return switch (i) {
            case 97 -> "97";
            case Integer.MIN_VALUE -> "least";
            case Integer x -> "int " + x;
        };
    }

    static String nulls(Character c) {
        return switch (c) {
            case null -> "null";
            case 'a', 'b' -> "a or b";
            default -> "default";
        };
    }

    static String statement(Byte b) {
        String out = "";
        switch (b) {
            case 7:
                out += "seven ";
            case Byte.MAX_VALUE:
                out += "or most";
                break;
            case null, default:
                out += "none";
        }
        return out;
    }

    // The value is known where the switch is, so the optimizer can decide it.
    static String known() {
        Character c = 'a';
        return switch (c) {
            case 'a' -> "known a";
            case Character x -> "missed " + x;
        };
    }

    // A guard that fails restarts the search behind its label.
    static String guarded(Character c, boolean open) {
        return switch (c) {
            case Character x when open -> "open " + x;
            case 'a' -> "a";
            case Character x -> "rest " + x;
        };
    }

    public static void main(String[] args) {
        for (char c : new char[] {'a', 'b', 'z', '\uffff', 0}) System.out.println(character(c) + " " + nulls(c));
        System.out.println(nulls(null));
        for (int i : new int[] {1, -128, 127, 7, 97, 0}) {
            System.out.println(bytes((byte) i) + ", " + shorts((short) i) + ", " + integers(i) + ", " + statement((byte) i));
        }
        System.out.println(shorts(Short.MIN_VALUE) + " " + integers(Integer.MIN_VALUE) + " " + statement(null));
        System.out.println(known() + ", " + guarded('a', false) + ", " + guarded('a', true) + ", " + guarded('b', false));
        try {
            System.out.println(character(null));
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
    }
}
