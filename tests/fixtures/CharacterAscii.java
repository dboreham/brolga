/** The methods of Character that answer some characters in Java, over every code point. */
public class CharacterAscii {
    public static void main(String[] args) {
        long digit = 0, charDigit = 0, predicates = 0, charPredicates = 0;
        for (int c = -2; c <= Character.MAX_CODE_POINT + 2; c++) {
            for (int radix = 0; radix <= 40; radix++) {
                digit = digit * 31 + Character.digit(c, radix);
                if (c >= 0 && c <= 0xFFFF) {
                    charDigit = charDigit * 31 + Character.digit((char) c, radix);
                }
            }
            int bits = (Character.isDigit(c) ? 1 : 0) | (Character.isLetter(c) ? 2 : 0)
                    | (Character.isLetterOrDigit(c) ? 4 : 0) | (Character.isWhitespace(c) ? 8 : 0)
                    | (Character.isUpperCase(c) ? 16 : 0) | (Character.isLowerCase(c) ? 32 : 0);
            predicates = predicates * 67 + bits;
            if (c >= 0 && c <= 0xFFFF) {
                char ch = (char) c;
                int charBits = (Character.isDigit(ch) ? 1 : 0) | (Character.isLetter(ch) ? 2 : 0)
                        | (Character.isLetterOrDigit(ch) ? 4 : 0) | (Character.isWhitespace(ch) ? 8 : 0)
                        | (Character.isUpperCase(ch) ? 16 : 0) | (Character.isLowerCase(ch) ? 32 : 0);
                charPredicates = charPredicates * 67 + charBits;
            }
            // Every ASCII answer, readable when the sums differ.
            if (c >= -2 && c < 130) {
                System.out.println(c + " " + bits + " " + Character.digit(c, 36) + " " + Character.digit(c, 10));
            }
        }
        for (int c : new int[] {Integer.MIN_VALUE, Integer.MIN_VALUE + 48, Integer.MAX_VALUE, -48}) {
            for (int radix : new int[] {Integer.MIN_VALUE, -1, 2, 10, 36, 37, Integer.MAX_VALUE}) {
                System.out.print(Character.digit(c, radix) + " ");
            }
            System.out.println(Character.isDigit(c) + " " + Character.isLetterOrDigit(c) + " "
                    + Character.isWhitespace(c) + " " + Character.isUpperCase(c) + " " + Character.isLowerCase(c));
        }
        System.out.println(digit + " " + charDigit + " " + predicates + " " + charPredicates);
    }
}
