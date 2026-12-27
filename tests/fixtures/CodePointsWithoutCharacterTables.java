/**
 * Checks code points and reads escapes, with the messages of the failures, in a program that
 * maps no case and asks no property of a character.
 */
public class CodePointsWithoutCharacterTables {
    public static void main(String[] args) {
        for (int codePoint : new int[] {'A' + args.length, 0x10FFFF, 0x110000, -1}) {
            try {
                String text = new StringBuilder().appendCodePoint(codePoint).repeat(codePoint, 2).toString()
                        + new StringBuffer().appendCodePoint(codePoint).repeat(codePoint, 2)
                        + Character.toString(codePoint)
                        + new String(Character.toChars(codePoint))
                        + Character.toChars(codePoint, new char[2], 0)
                        + new String(new int[] {codePoint}, 0, 1);
                System.out.println(text.length() + " " + text.codePointCount(0, text.length()));
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
        for (String escaped : new String[] {"a\\tb" + args.length, "\\q"}) {
            try {
                System.out.println(escaped.translateEscapes());
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
