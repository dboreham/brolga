/*
 *  Copyright 2014 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TCharacter to java.lang.Character,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.Constable;
import java.util.Objects;

public final class Character extends Object implements java.io.Serializable, Comparable<Character>, Constable {
    public static final int MIN_RADIX = 2;
    public static final int MAX_RADIX = 36;
    public static final char MIN_VALUE = '\0';
    public static final char MAX_VALUE = '\uFFFF';
    public static final Class<Character> TYPE = char.class;
    public static final byte UNASSIGNED = 0;
    public static final byte UPPERCASE_LETTER = 1;
    public static final byte LOWERCASE_LETTER = 2;
    public static final byte TITLECASE_LETTER = 3;
    public static final byte MODIFIER_LETTER = 4;
    public static final byte OTHER_LETTER = 5;
    public static final byte NON_SPACING_MARK = 6;
    public static final byte ENCLOSING_MARK = 7;
    public static final byte COMBINING_SPACING_MARK = 8;
    public static final byte DECIMAL_DIGIT_NUMBER = 9;
    public static final byte LETTER_NUMBER = 10;
    public static final byte OTHER_NUMBER = 11;
    public static final byte SPACE_SEPARATOR = 12;
    public static final byte LINE_SEPARATOR = 13;
    public static final byte PARAGRAPH_SEPARATOR = 14;
    public static final byte CONTROL = 15;
    public static final byte FORMAT = 16;
    public static final byte PRIVATE_USE = 18;
    public static final byte SURROGATE = 19;
    public static final byte DASH_PUNCTUATION = 20;
    public static final byte START_PUNCTUATION = 21;
    public static final byte END_PUNCTUATION = 22;
    public static final byte CONNECTOR_PUNCTUATION = 23;
    public static final byte OTHER_PUNCTUATION = 24;
    public static final byte MATH_SYMBOL = 25;
    public static final byte CURRENCY_SYMBOL = 26;
    public static final byte MODIFIER_SYMBOL = 27;
    public static final byte OTHER_SYMBOL = 28;
    public static final byte INITIAL_QUOTE_PUNCTUATION = 29;
    public static final byte FINAL_QUOTE_PUNCTUATION = 30;
    public static final byte DIRECTIONALITY_UNDEFINED = -1;
    public static final byte DIRECTIONALITY_LEFT_TO_RIGHT = 0;
    public static final byte DIRECTIONALITY_RIGHT_TO_LEFT = 1;
    public static final byte DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC = 2;
    public static final byte DIRECTIONALITY_EUROPEAN_NUMBER = 3;
    public static final byte DIRECTIONALITY_EUROPEAN_NUMBER_SEPARATOR = 4;
    public static final byte DIRECTIONALITY_EUROPEAN_NUMBER_TERMINATOR = 5;
    public static final byte DIRECTIONALITY_ARABIC_NUMBER = 6;
    public static final byte DIRECTIONALITY_COMMON_NUMBER_SEPARATOR = 7;
    public static final byte DIRECTIONALITY_NONSPACING_MARK = 8;
    public static final byte DIRECTIONALITY_BOUNDARY_NEUTRAL = 9;
    public static final byte DIRECTIONALITY_PARAGRAPH_SEPARATOR = 10;
    public static final byte DIRECTIONALITY_SEGMENT_SEPARATOR = 11;
    public static final byte DIRECTIONALITY_WHITESPACE = 12;
    public static final byte DIRECTIONALITY_OTHER_NEUTRALS = 13;
    public static final byte DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING = 14;
    public static final byte DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE = 15;
    public static final byte DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING = 16;
    public static final byte DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE = 17;
    public static final byte DIRECTIONALITY_POP_DIRECTIONAL_FORMAT = 18;

    public static final byte DIRECTIONALITY_LEFT_TO_RIGHT_ISOLATE = 19;

    public static final byte DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE = 20;

    public static final byte DIRECTIONALITY_FIRST_STRONG_ISOLATE = 21;

    public static final byte DIRECTIONALITY_POP_DIRECTIONAL_ISOLATE = 22;
    public static final char MIN_HIGH_SURROGATE = '\uD800';
    public static final char MAX_HIGH_SURROGATE = '\uDBFF';
    public static final char MIN_LOW_SURROGATE  = '\uDC00';
    public static final char MAX_LOW_SURROGATE  = '\uDFFF';
    public static final char MIN_SURROGATE = MIN_HIGH_SURROGATE;
    public static final char MAX_SURROGATE = MAX_LOW_SURROGATE;
    public static final int MIN_SUPPLEMENTARY_CODE_POINT = 0x010000;
    public static final int MIN_CODE_POINT = 0x000000;
    public static final int MAX_CODE_POINT = 0X10FFFF;
    public static final int SIZE = 16;
    public static final int BYTES = SIZE / Byte.SIZE;
    private final char value;
    private static Character[] characterCache = new Character[128];
    private static final int SURROGATE_NEUTRAL_BIT_MASK = 0xF800;
    private static final int SURROGATE_BITS = 0xD800;
    private static final int SURROGATE_BIT_MASK = 0xFC00;
    private static final int SURROGATE_BIT_INV_MASK = 0x03FF;
    private static final int HIGH_SURROGATE_BITS = 0xD800;
    private static final int LOW_SURROGATE_BITS = 0xDC00;
    private static final int MEANINGFUL_SURROGATE_BITS = 10;

    public Character(char value) {
        this.value = value;
    }

    public char charValue() {
        return value;
    }

    public static Character valueOf(char value) {
        if (value < characterCache.length) {
            Character result = characterCache[value];
            if (result == null) {
                result = new Character(value);
                characterCache[value] = result;
            }
            return result;
        }
        return new Character(value);
    }

    @Override
    public String toString() {
        return toString(value);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof Character && ((Character) other).value == value;
    }

    @Override
    public int hashCode() {
        return hashCode(value);
    }

    public static int hashCode(char value) {
        return value;
    }

    public static String toString(char c) {
        return new String(new char[] { c });
    }

    public static String toString(int codePoint) {
        return new String(toChars(codePoint));
    }

    public static boolean isValidCodePoint(int codePoint) {
        return codePoint >= 0 && codePoint <= MAX_CODE_POINT;
    }

    public static boolean isBmpCodePoint(int codePoint) {
        return codePoint >>> 16 == 0;
    }

    public static boolean isSupplementaryCodePoint(int codePoint) {
        return codePoint >= MIN_SUPPLEMENTARY_CODE_POINT && codePoint <= MAX_CODE_POINT;
    }

    public static boolean isHighSurrogate(char ch) {
        return (ch & SURROGATE_BIT_MASK) == HIGH_SURROGATE_BITS;
    }

    public static boolean isLowSurrogate(char ch) {
        return (ch & SURROGATE_BIT_MASK) == LOW_SURROGATE_BITS;
    }

    public static boolean isSurrogate(char ch) {
        return isHighSurrogate(ch) || isLowSurrogate(ch);
    }

    public static boolean isSurrogatePair(char high, char low) {
        return isHighSurrogate(high) && isLowSurrogate(low);
    }

    public static int charCount(int codePoint) {
        return codePoint >= MIN_SUPPLEMENTARY_CODE_POINT ? 2 : 1;
    }

    public static int toCodePoint(char high, char low) {
        // Each half carries 10 bits above its base. Nothing is checked.
        return MIN_SUPPLEMENTARY_CODE_POINT + ((high - MIN_HIGH_SURROGATE) << 10) + (low - MIN_LOW_SURROGATE);
    }

    public static int codePointAt(CharSequence seq, int index) {
        if (index >= seq.length() - 1 || !isHighSurrogate(seq.charAt(index))
                || !isLowSurrogate(seq.charAt(index + 1))) {
            return seq.charAt(index);
        } else {
            return toCodePoint(seq.charAt(index), seq.charAt(index + 1));
        }
    }

    public static int codePointAt(char[] a, int index) {
        char high = a[index];
        if (isHighSurrogate(high) && index + 1 < a.length && isLowSurrogate(a[index + 1])) {
            return toCodePoint(high, a[index + 1]);
        }
        return high;
    }

    public static int codePointAt(char[] a, int index, int limit) {
        if (index >= limit || limit < 0 || limit > a.length) {
            throw new IndexOutOfBoundsException();
        }
        if (index >= limit - 1 || !isHighSurrogate(a[index]) || !isLowSurrogate(a[index + 1])) {
            return a[index];
        } else {
            return toCodePoint(a[index], a[index + 1]);
        }
    }

    public static int codePointBefore(CharSequence seq, int index) {
        if (index == 1 || !isLowSurrogate(seq.charAt(index - 1)) || !isHighSurrogate(seq.charAt(index - 2))) {
            return seq.charAt(index - 1);
        }
        return toCodePoint(seq.charAt(index - 2), seq.charAt(index - 1));
    }

    public static int codePointBefore(char[] a, int index) {
        char low = a[index - 1];
        if (isLowSurrogate(low) && index > 1 && isHighSurrogate(a[index - 2])) {
            return toCodePoint(a[index - 2], low);
        }
        return low;
    }

    public static int codePointBefore(char[] a, int index, int start) {
        if (index <= start || index > a.length || start < 0 || start >= a.length) {
            throw new IndexOutOfBoundsException();
        }
        if (index <= start + 1 || !isLowSurrogate(a[index - 1]) || !isHighSurrogate(a[index - 2])) {
            return a[index - 1];
        } else {
            return toCodePoint(a[index - 2], a[index - 1]);
        }
    }

    public static char highSurrogate(int codePoint) {
        return (char) (MIN_HIGH_SURROGATE + ((codePoint - MIN_SUPPLEMENTARY_CODE_POINT) >> 10));
    }

    public static char lowSurrogate(int codePoint) {
        return (char) ((codePoint & 0x3FF) + MIN_LOW_SURROGATE);
    }

    public static char toLowerCase(char ch) {
        return (char) toLowerCase((int) ch);
    }

    /** The simple lowercase mapping from the Unicode Character Database. */
    public static native int toLowerCase(int codePoint);

    public static char toUpperCase(char ch) {
        return (char) toUpperCase((int) ch);
    }

    /** The simple uppercase mapping from the Unicode Character Database. */
    public static native int toUpperCase(int codePoint);

    /** The simple titlecase mapping, which is the uppercase mapping where Unicode gives none. */
    public static native int toTitleCase(int codePoint);

    public static char toTitleCase(char c) {
        return (char) toTitleCase((int) c);
    }

    public static int digit(char ch, int radix) {
        return digit((int) ch, radix);
    }

    public static int digit(int codePoint, int radix) {
        // Negative when the radix is out of range; one branch keeps this small.
        if ((radix - MIN_RADIX | MAX_RADIX - radix) < 0) {
            return -1;
        }
        int d = codePoint - '0';
        if ((d | 9 - d) < 0) {
            d = valueOfNonDecimal(codePoint);
        }
        return d < radix ? d : -1;
    }

    /** The value as a digit of a character other than 0-9, or -1. */
    private static int valueOfNonDecimal(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return isAsciiLetter(codePoint) ? (codePoint | 0x20) - 'a' + 10 : -1;
        }
        return getType(codePoint) == DECIMAL_DIGIT_NUMBER || isLatinLetter(codePoint)
                ? getNumericValue(codePoint) : -1;
    }

    /** Whether an ASCII character, and only an ASCII one, is A-Z or a-z. */
    private static boolean isAsciiLetter(int c) {
        int lower = c | 0x20;
        return lower >= 'a' && lower <= 'z';
    }

    /** A-Z and a-z in ASCII and fullwidth forms, which count 10 through 35 as digits. */
    private static boolean isLatinLetter(int codePoint) {
        int c = codePoint >= 0xFF21 ? codePoint - 0xFF21 + 'A' : codePoint;
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    public static int getNumericValue(char ch) {
        return getNumericValue((int) ch);
    }

    /** The Unicode numeric value, -2 if it is not a nonnegative int, or 10-35 for Latin letters. */
    public static native int getNumericValue(int codePoint);

    public static char forDigit(int digit, int radix) {
        if (radix < MIN_RADIX || radix > MAX_RADIX || digit < 0 || digit >= radix) {
            return '\0';
        }
        return digit < 10 ? (char) ('0' + digit) : (char) ('a' + digit - 10);
    }

    public static boolean isDigit(char ch) {
        return isDigit((int) ch);
    }

    public static boolean isDigit(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return codePoint >= '0' && codePoint <= '9';
        }
        return getType(codePoint) == DECIMAL_DIGIT_NUMBER;
    }

    public static int toChars(int codePoint, char[] dst, int dstIndex) {
        checkCodePoint(codePoint);
        if (codePoint >= MIN_SUPPLEMENTARY_CODE_POINT) {
            // The second char is stored first, which the exception and a partial write show
            // (fixture CodePointMessages).
            dst[dstIndex + 1] = lowSurrogate(codePoint);
            dst[dstIndex] = highSurrogate(codePoint);
            return 2;
        } else {
            dst[dstIndex] = (char) codePoint;
            return 1;
        }
    }

    public static char[] toChars(int codePoint) {
        checkCodePoint(codePoint);
        if (codePoint >= MIN_SUPPLEMENTARY_CODE_POINT) {
            return new char[] { highSurrogate(codePoint), lowSurrogate(codePoint) };
        } else {
            return new char[] { (char) codePoint };
        }
    }

    static void checkCodePoint(int codePoint) {
        if (!isValidCodePoint(codePoint)) {
            throw new IllegalArgumentException("Not a valid Unicode code point: 0x"
                    + capitalHex(codePoint));
        }
    }

    /**
     * {@link Integer#toHexString} with the digits above 9 in capitals. Unlike
     * {@code String.toUpperCase}, it links no character tables.
     */
    static String capitalHex(int value) {
        char[] digits = Integer.toHexString(value).toCharArray();
        for (int i = 0; i < digits.length; i++) {
            if (digits[i] >= 'a') {
                digits[i] -= 'a' - 'A';
            }
        }
        return new String(digits);
    }

    public static int codePointCount(CharSequence seq, int beginIndex, int endIndex) {
        Objects.checkFromToIndex(beginIndex, endIndex, seq.length());
        int count = endIndex - beginIndex;
        --endIndex;
        for (int i = beginIndex; i < endIndex; ++i) {
            if (isHighSurrogate(seq.charAt(i)) && isLowSurrogate(seq.charAt(i + 1))) {
                --count;
                ++i;
            }
        }
        return count;
    }

    public static int codePointCount(char[] a, int offset, int count) {
        Objects.checkFromIndexSize(offset, count, a.length);
        int r = count;
        --count;
        for (int i = 0; i < count; ++i) {
            if (isHighSurrogate(a[offset + i]) && isLowSurrogate(a[offset + i + 1])) {
                --r;
                ++i;
            }
        }
        return r;
    }

    public static int offsetByCodePoints(CharSequence seq, int index, int codePointOffset) {
        if (index < 0 || index > seq.length()) {
            throw new IndexOutOfBoundsException();
        }
        if (codePointOffset >= 0) {
            int i;
            for (i = 0; i < codePointOffset && index < seq.length(); ++i) {
                if (index < seq.length() - 1 && isHighSurrogate(seq.charAt(index))
                        && isLowSurrogate(seq.charAt(index + 1))) {
                    index += 2;
                } else {
                    index++;
                }
            }
            if (i < codePointOffset) {
                throw new IndexOutOfBoundsException();
            }
        } else {
            int i;
            for (i = codePointOffset; i < 0 && index > 0; ++i) {
                if (index > 1 && isLowSurrogate(seq.charAt(index - 1))
                        && isHighSurrogate(seq.charAt(index - 2))) {
                    index -= 2;
                } else {
                    index--;
                }
            }
            if (i < 0) {
                throw new IndexOutOfBoundsException();
            }
        }
        return index;
    }

    public static int offsetByCodePoints(char[] a, int start, int count, int index, int codePointOffset) {
        if (count > a.length - start || start < 0 || count < 0
                || index < start || index > start + count) {
            throw new IndexOutOfBoundsException();
        }
        if (codePointOffset >= 0) {
            int i;
            for (i = 0; i < codePointOffset && index < start + count; ++i) {
                if (index < start + count - 1 && isHighSurrogate(a[index])
                        && isLowSurrogate(a[index + 1])) {
                    index += 2;
                } else {
                    index++;
                }
            }
            if (i < codePointOffset) {
                throw new IndexOutOfBoundsException();
            }
        } else {
            int i;
            for (i = codePointOffset; i < 0 && index > start; ++i) {
                if (index > start + 1 && isLowSurrogate(a[index - 1])
                        && isHighSurrogate(a[index - 2])) {
                    index -= 2;
                } else {
                    index--;
                }
            }
            if (i < 0) {
                throw new IndexOutOfBoundsException();
            }
        }
        return index;
    }

    public static boolean isISOControl(char ch) {
        return isISOControl((int) ch);
    }

    public static boolean isISOControl(int codePoint) {
        return codePoint >= 0 && codePoint <= 0x1F || codePoint >= 0x7F && codePoint <= 0x9F;
    }

    public static int getType(char c) {
        return getType((int) c);
    }

    /** The general category, as one of the category constants above. */
    public static native int getType(int codePoint);

    public static boolean isLowerCase(char ch) {
        return isLowerCase((int) ch);
    }

    /** Category Ll, or the Other_Lowercase property. */
    public static boolean isLowerCase(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return codePoint >= 'a' && codePoint <= 'z';
        }
        return isUnicodeLowerCase(codePoint);
    }

    private static native boolean isUnicodeLowerCase(int codePoint);

    public static boolean isUpperCase(char ch) {
        return isUpperCase((int) ch);
    }

    /** Category Lu, or the Other_Uppercase property. */
    public static boolean isUpperCase(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return codePoint >= 'A' && codePoint <= 'Z';
        }
        return isUnicodeUpperCase(codePoint);
    }

    private static native boolean isUnicodeUpperCase(int codePoint);

    public static boolean isTitleCase(char ch) {
        return isTitleCase((int) ch);
    }

    public static boolean isTitleCase(int codePoint) {
        return getType(codePoint) == TITLECASE_LETTER;
    }

    public static boolean isDefined(char ch) {
        return isDefined((int) ch);
    }

    public static boolean isDefined(int codePoint) {
        return getType(codePoint) != UNASSIGNED;
    }

    public static boolean isLetter(char ch) {
        return isLetter((int) ch);
    }

    public static boolean isLetter(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return isAsciiLetter(codePoint);
        }
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
                return true;
            default:
                return false;
        }
    }

    public static boolean isLetterOrDigit(char ch) {
        return isLetterOrDigit((int) ch);
    }

    public static boolean isLetterOrDigit(int codePoint) {
        if (codePoint >>> 7 == 0) {
            return codePoint >= '0' && codePoint <= '9' || isAsciiLetter(codePoint);
        }
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
            case DECIMAL_DIGIT_NUMBER:
                return true;
            default:
                return false;
        }
    }

    @Deprecated
    public static boolean isJavaLetter(char ch) {
        return isJavaIdentifierStart(ch);
    }

    public static boolean isJavaIdentifierStart(char ch) {
        return isJavaIdentifierStart((int) ch);
    }

    public static boolean isJavaIdentifierStart(int codePoint) {
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
            case LETTER_NUMBER:
            case CONNECTOR_PUNCTUATION:
            case CURRENCY_SYMBOL:
                return true;
            default:
                return false;
        }
    }

    @Deprecated
    public static boolean isJavaLetterOrDigit(char ch) {
        return isJavaIdentifierPart(ch);
    }

    public static boolean isJavaIdentifierPart(char ch) {
        return isJavaIdentifierPart((int) ch);
    }

    public static boolean isJavaIdentifierPart(int codePoint) {
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
            case LETTER_NUMBER:
            case DECIMAL_DIGIT_NUMBER:
            case COMBINING_SPACING_MARK:
            case NON_SPACING_MARK:
            case CONNECTOR_PUNCTUATION:
            case CURRENCY_SYMBOL:
                return true;
            default:
                return isIdentifierIgnorable(codePoint);
        }
    }

    /** The Alphabetic property. */
    public static native boolean isAlphabetic(int codePoint);

    /** The Ideographic property. */
    public static native boolean isIdeographic(int codePoint);

    public static boolean isUnicodeIdentifierStart(char ch) {
        return isUnicodeIdentifierStart((int) ch);
    }

    public static boolean isUnicodeIdentifierStart(int codePoint) {
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
            case LETTER_NUMBER:
                return true;
            default:
                return isOtherIdStart(codePoint);
        }
    }

    private static native boolean isOtherIdStart(int codePoint);

    private static native boolean isOtherIdContinue(int codePoint);

    public static boolean isUnicodeIdentifierPart(char ch) {
        return isUnicodeIdentifierPart((int) ch);
    }

    public static boolean isUnicodeIdentifierPart(int codePoint) {
        switch (getType(codePoint)) {
            case UPPERCASE_LETTER:
            case LOWERCASE_LETTER:
            case TITLECASE_LETTER:
            case MODIFIER_LETTER:
            case OTHER_LETTER:
            case LETTER_NUMBER:
            case CONNECTOR_PUNCTUATION:
            case DECIMAL_DIGIT_NUMBER:
            case COMBINING_SPACING_MARK:
            case NON_SPACING_MARK:
                return true;
            default:
                return isIdentifierIgnorable(codePoint) || isOtherIdStart(codePoint)
                        || isOtherIdContinue(codePoint);
        }
    }

    public static boolean isIdentifierIgnorable(char ch) {
        return isIdentifierIgnorable((int) ch);
    }

    public static boolean isIdentifierIgnorable(int codePoint) {
        if (codePoint >= 0x00 && codePoint <= 0x08 || codePoint >= 0x0E && codePoint <= 0x1B
                || codePoint >= 0x7F && codePoint <= 0x9F) {
            return true;
        }
        return getType(codePoint) == FORMAT;
    }

    @Deprecated
    public static boolean isSpace(char ch) {
        switch (ch) {
            case '\t':
            case '\n':
            case '\f':
            case '\r':
            case ' ':
                return true;
            default:
                return false;
        }
    }

    public static boolean isSpaceChar(char ch) {
        return isSpaceChar((int) ch);
    }

    public static boolean isSpaceChar(int codePoint) {
        switch (getType(codePoint)) {
            case SPACE_SEPARATOR:
            case LINE_SEPARATOR:
            case PARAGRAPH_SEPARATOR:
                return true;
            default:
                return false;
        }
    }

    public static boolean isWhitespace(char ch) {
        return isWhitespace((int) ch);
    }

    public static boolean isWhitespace(int codePoint) {
        // In ASCII the space is the only space character; the controls are those listed below.
        if (codePoint >>> 7 == 0) {
            return codePoint == ' ' || codePoint >= '\t' && codePoint <= '\r'
                    || codePoint >= 0x1C && codePoint <= 0x1F;
        }
        switch (codePoint) {
            case 0xA0:
            case 0x2007:
            case 0x202F:
                return false;
            default:
                return isSpaceChar(codePoint);
        }
    }

    public static byte getDirectionality(char ch) {
        return getDirectionality((int) ch);
    }

    /** The bidirectional class, or DIRECTIONALITY_UNDEFINED for an unassigned code point. */
    public static native byte getDirectionality(int codePoint);

    public static boolean isMirrored(char ch) {
        return isMirrored((int) ch);
    }

    /** The Bidi_Mirrored property. */
    public static native boolean isMirrored(int codePoint);

    public static native boolean isEmoji(int codePoint);

    public static native boolean isEmojiPresentation(int codePoint);

    public static native boolean isEmojiModifier(int codePoint);

    public static native boolean isEmojiModifierBase(int codePoint);

    public static native boolean isEmojiComponent(int codePoint);

    public static native boolean isExtendedPictographic(int codePoint);

    @Override
    public int compareTo(Character anotherCharacter) {
        return compare(value, anotherCharacter.value);
    }

    public static int compare(char x, char y) {
        return x - y;
    }

    public static char reverseBytes(char ch) {
        return (char) (((ch & 0xFF00) >> 8) | (ch << 8));
    }

    public static class Subset {
        private final String name;

        protected Subset(String name) {
            if (name == null) {
                throw new NullPointerException("name");
            }
            this.name = name;
        }

        @Override
        public final boolean equals(Object obj) {
            return this == obj;
        }

        @Override
        public final int hashCode() {
            return super.hashCode();
        }

        @Override
        public final String toString() {
            return name;
        }
    }

    public static final class UnicodeBlock extends Subset {
        // Indices 0..337 match BLOCK_RANGES in crates/brolga-rt/src/unicode_tables.rs.
        private static final UnicodeBlock[] BY_ID = new UnicodeBlock[338];

        private UnicodeBlock(int id, String name) {
            super(name);
            BY_ID[id] = this;
        }

        private UnicodeBlock(String name) {
            super(name);
        }

        public static final UnicodeBlock BASIC_LATIN = new UnicodeBlock(0, "BASIC_LATIN");
        public static final UnicodeBlock LATIN_1_SUPPLEMENT = new UnicodeBlock(1, "LATIN_1_SUPPLEMENT");
        public static final UnicodeBlock LATIN_EXTENDED_A = new UnicodeBlock(2, "LATIN_EXTENDED_A");
        public static final UnicodeBlock LATIN_EXTENDED_B = new UnicodeBlock(3, "LATIN_EXTENDED_B");
        public static final UnicodeBlock IPA_EXTENSIONS = new UnicodeBlock(4, "IPA_EXTENSIONS");
        public static final UnicodeBlock SPACING_MODIFIER_LETTERS = new UnicodeBlock(5, "SPACING_MODIFIER_LETTERS");
        public static final UnicodeBlock COMBINING_DIACRITICAL_MARKS = new UnicodeBlock(6, "COMBINING_DIACRITICAL_MARKS");
        public static final UnicodeBlock GREEK = new UnicodeBlock(7, "GREEK");
        public static final UnicodeBlock CYRILLIC = new UnicodeBlock(8, "CYRILLIC");
        public static final UnicodeBlock CYRILLIC_SUPPLEMENTARY = new UnicodeBlock(9, "CYRILLIC_SUPPLEMENTARY");
        public static final UnicodeBlock ARMENIAN = new UnicodeBlock(10, "ARMENIAN");
        public static final UnicodeBlock HEBREW = new UnicodeBlock(11, "HEBREW");
        public static final UnicodeBlock ARABIC = new UnicodeBlock(12, "ARABIC");
        public static final UnicodeBlock SYRIAC = new UnicodeBlock(13, "SYRIAC");
        public static final UnicodeBlock ARABIC_SUPPLEMENT = new UnicodeBlock(14, "ARABIC_SUPPLEMENT");
        public static final UnicodeBlock THAANA = new UnicodeBlock(15, "THAANA");
        public static final UnicodeBlock NKO = new UnicodeBlock(16, "NKO");
        public static final UnicodeBlock SAMARITAN = new UnicodeBlock(17, "SAMARITAN");
        public static final UnicodeBlock MANDAIC = new UnicodeBlock(18, "MANDAIC");
        public static final UnicodeBlock SYRIAC_SUPPLEMENT = new UnicodeBlock(19, "SYRIAC_SUPPLEMENT");
        public static final UnicodeBlock ARABIC_EXTENDED_B = new UnicodeBlock(20, "ARABIC_EXTENDED_B");
        public static final UnicodeBlock ARABIC_EXTENDED_A = new UnicodeBlock(21, "ARABIC_EXTENDED_A");
        public static final UnicodeBlock DEVANAGARI = new UnicodeBlock(22, "DEVANAGARI");
        public static final UnicodeBlock BENGALI = new UnicodeBlock(23, "BENGALI");
        public static final UnicodeBlock GURMUKHI = new UnicodeBlock(24, "GURMUKHI");
        public static final UnicodeBlock GUJARATI = new UnicodeBlock(25, "GUJARATI");
        public static final UnicodeBlock ORIYA = new UnicodeBlock(26, "ORIYA");
        public static final UnicodeBlock TAMIL = new UnicodeBlock(27, "TAMIL");
        public static final UnicodeBlock TELUGU = new UnicodeBlock(28, "TELUGU");
        public static final UnicodeBlock KANNADA = new UnicodeBlock(29, "KANNADA");
        public static final UnicodeBlock MALAYALAM = new UnicodeBlock(30, "MALAYALAM");
        public static final UnicodeBlock SINHALA = new UnicodeBlock(31, "SINHALA");
        public static final UnicodeBlock THAI = new UnicodeBlock(32, "THAI");
        public static final UnicodeBlock LAO = new UnicodeBlock(33, "LAO");
        public static final UnicodeBlock TIBETAN = new UnicodeBlock(34, "TIBETAN");
        public static final UnicodeBlock MYANMAR = new UnicodeBlock(35, "MYANMAR");
        public static final UnicodeBlock GEORGIAN = new UnicodeBlock(36, "GEORGIAN");
        public static final UnicodeBlock HANGUL_JAMO = new UnicodeBlock(37, "HANGUL_JAMO");
        public static final UnicodeBlock ETHIOPIC = new UnicodeBlock(38, "ETHIOPIC");
        public static final UnicodeBlock ETHIOPIC_SUPPLEMENT = new UnicodeBlock(39, "ETHIOPIC_SUPPLEMENT");
        public static final UnicodeBlock CHEROKEE = new UnicodeBlock(40, "CHEROKEE");
        public static final UnicodeBlock UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS = new UnicodeBlock(41, "UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS");
        public static final UnicodeBlock OGHAM = new UnicodeBlock(42, "OGHAM");
        public static final UnicodeBlock RUNIC = new UnicodeBlock(43, "RUNIC");
        public static final UnicodeBlock TAGALOG = new UnicodeBlock(44, "TAGALOG");
        public static final UnicodeBlock HANUNOO = new UnicodeBlock(45, "HANUNOO");
        public static final UnicodeBlock BUHID = new UnicodeBlock(46, "BUHID");
        public static final UnicodeBlock TAGBANWA = new UnicodeBlock(47, "TAGBANWA");
        public static final UnicodeBlock KHMER = new UnicodeBlock(48, "KHMER");
        public static final UnicodeBlock MONGOLIAN = new UnicodeBlock(49, "MONGOLIAN");
        public static final UnicodeBlock UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS_EXTENDED = new UnicodeBlock(50, "UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS_EXTENDED");
        public static final UnicodeBlock LIMBU = new UnicodeBlock(51, "LIMBU");
        public static final UnicodeBlock TAI_LE = new UnicodeBlock(52, "TAI_LE");
        public static final UnicodeBlock NEW_TAI_LUE = new UnicodeBlock(53, "NEW_TAI_LUE");
        public static final UnicodeBlock KHMER_SYMBOLS = new UnicodeBlock(54, "KHMER_SYMBOLS");
        public static final UnicodeBlock BUGINESE = new UnicodeBlock(55, "BUGINESE");
        public static final UnicodeBlock TAI_THAM = new UnicodeBlock(56, "TAI_THAM");
        public static final UnicodeBlock COMBINING_DIACRITICAL_MARKS_EXTENDED = new UnicodeBlock(57, "COMBINING_DIACRITICAL_MARKS_EXTENDED");
        public static final UnicodeBlock BALINESE = new UnicodeBlock(58, "BALINESE");
        public static final UnicodeBlock SUNDANESE = new UnicodeBlock(59, "SUNDANESE");
        public static final UnicodeBlock BATAK = new UnicodeBlock(60, "BATAK");
        public static final UnicodeBlock LEPCHA = new UnicodeBlock(61, "LEPCHA");
        public static final UnicodeBlock OL_CHIKI = new UnicodeBlock(62, "OL_CHIKI");
        public static final UnicodeBlock CYRILLIC_EXTENDED_C = new UnicodeBlock(63, "CYRILLIC_EXTENDED_C");
        public static final UnicodeBlock GEORGIAN_EXTENDED = new UnicodeBlock(64, "GEORGIAN_EXTENDED");
        public static final UnicodeBlock SUNDANESE_SUPPLEMENT = new UnicodeBlock(65, "SUNDANESE_SUPPLEMENT");
        public static final UnicodeBlock VEDIC_EXTENSIONS = new UnicodeBlock(66, "VEDIC_EXTENSIONS");
        public static final UnicodeBlock PHONETIC_EXTENSIONS = new UnicodeBlock(67, "PHONETIC_EXTENSIONS");
        public static final UnicodeBlock PHONETIC_EXTENSIONS_SUPPLEMENT = new UnicodeBlock(68, "PHONETIC_EXTENSIONS_SUPPLEMENT");
        public static final UnicodeBlock COMBINING_DIACRITICAL_MARKS_SUPPLEMENT = new UnicodeBlock(69, "COMBINING_DIACRITICAL_MARKS_SUPPLEMENT");
        public static final UnicodeBlock LATIN_EXTENDED_ADDITIONAL = new UnicodeBlock(70, "LATIN_EXTENDED_ADDITIONAL");
        public static final UnicodeBlock GREEK_EXTENDED = new UnicodeBlock(71, "GREEK_EXTENDED");
        public static final UnicodeBlock GENERAL_PUNCTUATION = new UnicodeBlock(72, "GENERAL_PUNCTUATION");
        public static final UnicodeBlock SUPERSCRIPTS_AND_SUBSCRIPTS = new UnicodeBlock(73, "SUPERSCRIPTS_AND_SUBSCRIPTS");
        public static final UnicodeBlock CURRENCY_SYMBOLS = new UnicodeBlock(74, "CURRENCY_SYMBOLS");
        public static final UnicodeBlock COMBINING_MARKS_FOR_SYMBOLS = new UnicodeBlock(75, "COMBINING_MARKS_FOR_SYMBOLS");
        public static final UnicodeBlock LETTERLIKE_SYMBOLS = new UnicodeBlock(76, "LETTERLIKE_SYMBOLS");
        public static final UnicodeBlock NUMBER_FORMS = new UnicodeBlock(77, "NUMBER_FORMS");
        public static final UnicodeBlock ARROWS = new UnicodeBlock(78, "ARROWS");
        public static final UnicodeBlock MATHEMATICAL_OPERATORS = new UnicodeBlock(79, "MATHEMATICAL_OPERATORS");
        public static final UnicodeBlock MISCELLANEOUS_TECHNICAL = new UnicodeBlock(80, "MISCELLANEOUS_TECHNICAL");
        public static final UnicodeBlock CONTROL_PICTURES = new UnicodeBlock(81, "CONTROL_PICTURES");
        public static final UnicodeBlock OPTICAL_CHARACTER_RECOGNITION = new UnicodeBlock(82, "OPTICAL_CHARACTER_RECOGNITION");
        public static final UnicodeBlock ENCLOSED_ALPHANUMERICS = new UnicodeBlock(83, "ENCLOSED_ALPHANUMERICS");
        public static final UnicodeBlock BOX_DRAWING = new UnicodeBlock(84, "BOX_DRAWING");
        public static final UnicodeBlock BLOCK_ELEMENTS = new UnicodeBlock(85, "BLOCK_ELEMENTS");
        public static final UnicodeBlock GEOMETRIC_SHAPES = new UnicodeBlock(86, "GEOMETRIC_SHAPES");
        public static final UnicodeBlock MISCELLANEOUS_SYMBOLS = new UnicodeBlock(87, "MISCELLANEOUS_SYMBOLS");
        public static final UnicodeBlock DINGBATS = new UnicodeBlock(88, "DINGBATS");
        public static final UnicodeBlock MISCELLANEOUS_MATHEMATICAL_SYMBOLS_A = new UnicodeBlock(89, "MISCELLANEOUS_MATHEMATICAL_SYMBOLS_A");
        public static final UnicodeBlock SUPPLEMENTAL_ARROWS_A = new UnicodeBlock(90, "SUPPLEMENTAL_ARROWS_A");
        public static final UnicodeBlock BRAILLE_PATTERNS = new UnicodeBlock(91, "BRAILLE_PATTERNS");
        public static final UnicodeBlock SUPPLEMENTAL_ARROWS_B = new UnicodeBlock(92, "SUPPLEMENTAL_ARROWS_B");
        public static final UnicodeBlock MISCELLANEOUS_MATHEMATICAL_SYMBOLS_B = new UnicodeBlock(93, "MISCELLANEOUS_MATHEMATICAL_SYMBOLS_B");
        public static final UnicodeBlock SUPPLEMENTAL_MATHEMATICAL_OPERATORS = new UnicodeBlock(94, "SUPPLEMENTAL_MATHEMATICAL_OPERATORS");
        public static final UnicodeBlock MISCELLANEOUS_SYMBOLS_AND_ARROWS = new UnicodeBlock(95, "MISCELLANEOUS_SYMBOLS_AND_ARROWS");
        public static final UnicodeBlock GLAGOLITIC = new UnicodeBlock(96, "GLAGOLITIC");
        public static final UnicodeBlock LATIN_EXTENDED_C = new UnicodeBlock(97, "LATIN_EXTENDED_C");
        public static final UnicodeBlock COPTIC = new UnicodeBlock(98, "COPTIC");
        public static final UnicodeBlock GEORGIAN_SUPPLEMENT = new UnicodeBlock(99, "GEORGIAN_SUPPLEMENT");
        public static final UnicodeBlock TIFINAGH = new UnicodeBlock(100, "TIFINAGH");
        public static final UnicodeBlock ETHIOPIC_EXTENDED = new UnicodeBlock(101, "ETHIOPIC_EXTENDED");
        public static final UnicodeBlock CYRILLIC_EXTENDED_A = new UnicodeBlock(102, "CYRILLIC_EXTENDED_A");
        public static final UnicodeBlock SUPPLEMENTAL_PUNCTUATION = new UnicodeBlock(103, "SUPPLEMENTAL_PUNCTUATION");
        public static final UnicodeBlock CJK_RADICALS_SUPPLEMENT = new UnicodeBlock(104, "CJK_RADICALS_SUPPLEMENT");
        public static final UnicodeBlock KANGXI_RADICALS = new UnicodeBlock(105, "KANGXI_RADICALS");
        public static final UnicodeBlock IDEOGRAPHIC_DESCRIPTION_CHARACTERS = new UnicodeBlock(106, "IDEOGRAPHIC_DESCRIPTION_CHARACTERS");
        public static final UnicodeBlock CJK_SYMBOLS_AND_PUNCTUATION = new UnicodeBlock(107, "CJK_SYMBOLS_AND_PUNCTUATION");
        public static final UnicodeBlock HIRAGANA = new UnicodeBlock(108, "HIRAGANA");
        public static final UnicodeBlock KATAKANA = new UnicodeBlock(109, "KATAKANA");
        public static final UnicodeBlock BOPOMOFO = new UnicodeBlock(110, "BOPOMOFO");
        public static final UnicodeBlock HANGUL_COMPATIBILITY_JAMO = new UnicodeBlock(111, "HANGUL_COMPATIBILITY_JAMO");
        public static final UnicodeBlock KANBUN = new UnicodeBlock(112, "KANBUN");
        public static final UnicodeBlock BOPOMOFO_EXTENDED = new UnicodeBlock(113, "BOPOMOFO_EXTENDED");
        public static final UnicodeBlock CJK_STROKES = new UnicodeBlock(114, "CJK_STROKES");
        public static final UnicodeBlock KATAKANA_PHONETIC_EXTENSIONS = new UnicodeBlock(115, "KATAKANA_PHONETIC_EXTENSIONS");
        public static final UnicodeBlock ENCLOSED_CJK_LETTERS_AND_MONTHS = new UnicodeBlock(116, "ENCLOSED_CJK_LETTERS_AND_MONTHS");
        public static final UnicodeBlock CJK_COMPATIBILITY = new UnicodeBlock(117, "CJK_COMPATIBILITY");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A = new UnicodeBlock(118, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A");
        public static final UnicodeBlock YIJING_HEXAGRAM_SYMBOLS = new UnicodeBlock(119, "YIJING_HEXAGRAM_SYMBOLS");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS = new UnicodeBlock(120, "CJK_UNIFIED_IDEOGRAPHS");
        public static final UnicodeBlock YI_SYLLABLES = new UnicodeBlock(121, "YI_SYLLABLES");
        public static final UnicodeBlock YI_RADICALS = new UnicodeBlock(122, "YI_RADICALS");
        public static final UnicodeBlock LISU = new UnicodeBlock(123, "LISU");
        public static final UnicodeBlock VAI = new UnicodeBlock(124, "VAI");
        public static final UnicodeBlock CYRILLIC_EXTENDED_B = new UnicodeBlock(125, "CYRILLIC_EXTENDED_B");
        public static final UnicodeBlock BAMUM = new UnicodeBlock(126, "BAMUM");
        public static final UnicodeBlock MODIFIER_TONE_LETTERS = new UnicodeBlock(127, "MODIFIER_TONE_LETTERS");
        public static final UnicodeBlock LATIN_EXTENDED_D = new UnicodeBlock(128, "LATIN_EXTENDED_D");
        public static final UnicodeBlock SYLOTI_NAGRI = new UnicodeBlock(129, "SYLOTI_NAGRI");
        public static final UnicodeBlock COMMON_INDIC_NUMBER_FORMS = new UnicodeBlock(130, "COMMON_INDIC_NUMBER_FORMS");
        public static final UnicodeBlock PHAGS_PA = new UnicodeBlock(131, "PHAGS_PA");
        public static final UnicodeBlock SAURASHTRA = new UnicodeBlock(132, "SAURASHTRA");
        public static final UnicodeBlock DEVANAGARI_EXTENDED = new UnicodeBlock(133, "DEVANAGARI_EXTENDED");
        public static final UnicodeBlock KAYAH_LI = new UnicodeBlock(134, "KAYAH_LI");
        public static final UnicodeBlock REJANG = new UnicodeBlock(135, "REJANG");
        public static final UnicodeBlock HANGUL_JAMO_EXTENDED_A = new UnicodeBlock(136, "HANGUL_JAMO_EXTENDED_A");
        public static final UnicodeBlock JAVANESE = new UnicodeBlock(137, "JAVANESE");
        public static final UnicodeBlock MYANMAR_EXTENDED_B = new UnicodeBlock(138, "MYANMAR_EXTENDED_B");
        public static final UnicodeBlock CHAM = new UnicodeBlock(139, "CHAM");
        public static final UnicodeBlock MYANMAR_EXTENDED_A = new UnicodeBlock(140, "MYANMAR_EXTENDED_A");
        public static final UnicodeBlock TAI_VIET = new UnicodeBlock(141, "TAI_VIET");
        public static final UnicodeBlock MEETEI_MAYEK_EXTENSIONS = new UnicodeBlock(142, "MEETEI_MAYEK_EXTENSIONS");
        public static final UnicodeBlock ETHIOPIC_EXTENDED_A = new UnicodeBlock(143, "ETHIOPIC_EXTENDED_A");
        public static final UnicodeBlock LATIN_EXTENDED_E = new UnicodeBlock(144, "LATIN_EXTENDED_E");
        public static final UnicodeBlock CHEROKEE_SUPPLEMENT = new UnicodeBlock(145, "CHEROKEE_SUPPLEMENT");
        public static final UnicodeBlock MEETEI_MAYEK = new UnicodeBlock(146, "MEETEI_MAYEK");
        public static final UnicodeBlock HANGUL_SYLLABLES = new UnicodeBlock(147, "HANGUL_SYLLABLES");
        public static final UnicodeBlock HANGUL_JAMO_EXTENDED_B = new UnicodeBlock(148, "HANGUL_JAMO_EXTENDED_B");
        public static final UnicodeBlock HIGH_SURROGATES = new UnicodeBlock(149, "HIGH_SURROGATES");
        public static final UnicodeBlock HIGH_PRIVATE_USE_SURROGATES = new UnicodeBlock(150, "HIGH_PRIVATE_USE_SURROGATES");
        public static final UnicodeBlock LOW_SURROGATES = new UnicodeBlock(151, "LOW_SURROGATES");
        public static final UnicodeBlock PRIVATE_USE_AREA = new UnicodeBlock(152, "PRIVATE_USE_AREA");
        public static final UnicodeBlock CJK_COMPATIBILITY_IDEOGRAPHS = new UnicodeBlock(153, "CJK_COMPATIBILITY_IDEOGRAPHS");
        public static final UnicodeBlock ALPHABETIC_PRESENTATION_FORMS = new UnicodeBlock(154, "ALPHABETIC_PRESENTATION_FORMS");
        public static final UnicodeBlock ARABIC_PRESENTATION_FORMS_A = new UnicodeBlock(155, "ARABIC_PRESENTATION_FORMS_A");
        public static final UnicodeBlock VARIATION_SELECTORS = new UnicodeBlock(156, "VARIATION_SELECTORS");
        public static final UnicodeBlock VERTICAL_FORMS = new UnicodeBlock(157, "VERTICAL_FORMS");
        public static final UnicodeBlock COMBINING_HALF_MARKS = new UnicodeBlock(158, "COMBINING_HALF_MARKS");
        public static final UnicodeBlock CJK_COMPATIBILITY_FORMS = new UnicodeBlock(159, "CJK_COMPATIBILITY_FORMS");
        public static final UnicodeBlock SMALL_FORM_VARIANTS = new UnicodeBlock(160, "SMALL_FORM_VARIANTS");
        public static final UnicodeBlock ARABIC_PRESENTATION_FORMS_B = new UnicodeBlock(161, "ARABIC_PRESENTATION_FORMS_B");
        public static final UnicodeBlock HALFWIDTH_AND_FULLWIDTH_FORMS = new UnicodeBlock(162, "HALFWIDTH_AND_FULLWIDTH_FORMS");
        public static final UnicodeBlock SPECIALS = new UnicodeBlock(163, "SPECIALS");
        public static final UnicodeBlock LINEAR_B_SYLLABARY = new UnicodeBlock(164, "LINEAR_B_SYLLABARY");
        public static final UnicodeBlock LINEAR_B_IDEOGRAMS = new UnicodeBlock(165, "LINEAR_B_IDEOGRAMS");
        public static final UnicodeBlock AEGEAN_NUMBERS = new UnicodeBlock(166, "AEGEAN_NUMBERS");
        public static final UnicodeBlock ANCIENT_GREEK_NUMBERS = new UnicodeBlock(167, "ANCIENT_GREEK_NUMBERS");
        public static final UnicodeBlock ANCIENT_SYMBOLS = new UnicodeBlock(168, "ANCIENT_SYMBOLS");
        public static final UnicodeBlock PHAISTOS_DISC = new UnicodeBlock(169, "PHAISTOS_DISC");
        public static final UnicodeBlock LYCIAN = new UnicodeBlock(170, "LYCIAN");
        public static final UnicodeBlock CARIAN = new UnicodeBlock(171, "CARIAN");
        public static final UnicodeBlock COPTIC_EPACT_NUMBERS = new UnicodeBlock(172, "COPTIC_EPACT_NUMBERS");
        public static final UnicodeBlock OLD_ITALIC = new UnicodeBlock(173, "OLD_ITALIC");
        public static final UnicodeBlock GOTHIC = new UnicodeBlock(174, "GOTHIC");
        public static final UnicodeBlock OLD_PERMIC = new UnicodeBlock(175, "OLD_PERMIC");
        public static final UnicodeBlock UGARITIC = new UnicodeBlock(176, "UGARITIC");
        public static final UnicodeBlock OLD_PERSIAN = new UnicodeBlock(177, "OLD_PERSIAN");
        public static final UnicodeBlock DESERET = new UnicodeBlock(178, "DESERET");
        public static final UnicodeBlock SHAVIAN = new UnicodeBlock(179, "SHAVIAN");
        public static final UnicodeBlock OSMANYA = new UnicodeBlock(180, "OSMANYA");
        public static final UnicodeBlock OSAGE = new UnicodeBlock(181, "OSAGE");
        public static final UnicodeBlock ELBASAN = new UnicodeBlock(182, "ELBASAN");
        public static final UnicodeBlock CAUCASIAN_ALBANIAN = new UnicodeBlock(183, "CAUCASIAN_ALBANIAN");
        public static final UnicodeBlock VITHKUQI = new UnicodeBlock(184, "VITHKUQI");
        public static final UnicodeBlock TODHRI = new UnicodeBlock(185, "TODHRI");
        public static final UnicodeBlock LINEAR_A = new UnicodeBlock(186, "LINEAR_A");
        public static final UnicodeBlock LATIN_EXTENDED_F = new UnicodeBlock(187, "LATIN_EXTENDED_F");
        public static final UnicodeBlock CYPRIOT_SYLLABARY = new UnicodeBlock(188, "CYPRIOT_SYLLABARY");
        public static final UnicodeBlock IMPERIAL_ARAMAIC = new UnicodeBlock(189, "IMPERIAL_ARAMAIC");
        public static final UnicodeBlock PALMYRENE = new UnicodeBlock(190, "PALMYRENE");
        public static final UnicodeBlock NABATAEAN = new UnicodeBlock(191, "NABATAEAN");
        public static final UnicodeBlock HATRAN = new UnicodeBlock(192, "HATRAN");
        public static final UnicodeBlock PHOENICIAN = new UnicodeBlock(193, "PHOENICIAN");
        public static final UnicodeBlock LYDIAN = new UnicodeBlock(194, "LYDIAN");
        public static final UnicodeBlock MEROITIC_HIEROGLYPHS = new UnicodeBlock(195, "MEROITIC_HIEROGLYPHS");
        public static final UnicodeBlock MEROITIC_CURSIVE = new UnicodeBlock(196, "MEROITIC_CURSIVE");
        public static final UnicodeBlock KHAROSHTHI = new UnicodeBlock(197, "KHAROSHTHI");
        public static final UnicodeBlock OLD_SOUTH_ARABIAN = new UnicodeBlock(198, "OLD_SOUTH_ARABIAN");
        public static final UnicodeBlock OLD_NORTH_ARABIAN = new UnicodeBlock(199, "OLD_NORTH_ARABIAN");
        public static final UnicodeBlock MANICHAEAN = new UnicodeBlock(200, "MANICHAEAN");
        public static final UnicodeBlock AVESTAN = new UnicodeBlock(201, "AVESTAN");
        public static final UnicodeBlock INSCRIPTIONAL_PARTHIAN = new UnicodeBlock(202, "INSCRIPTIONAL_PARTHIAN");
        public static final UnicodeBlock INSCRIPTIONAL_PAHLAVI = new UnicodeBlock(203, "INSCRIPTIONAL_PAHLAVI");
        public static final UnicodeBlock PSALTER_PAHLAVI = new UnicodeBlock(204, "PSALTER_PAHLAVI");
        public static final UnicodeBlock OLD_TURKIC = new UnicodeBlock(205, "OLD_TURKIC");
        public static final UnicodeBlock OLD_HUNGARIAN = new UnicodeBlock(206, "OLD_HUNGARIAN");
        public static final UnicodeBlock HANIFI_ROHINGYA = new UnicodeBlock(207, "HANIFI_ROHINGYA");
        public static final UnicodeBlock GARAY = new UnicodeBlock(208, "GARAY");
        public static final UnicodeBlock RUMI_NUMERAL_SYMBOLS = new UnicodeBlock(209, "RUMI_NUMERAL_SYMBOLS");
        public static final UnicodeBlock YEZIDI = new UnicodeBlock(210, "YEZIDI");
        public static final UnicodeBlock ARABIC_EXTENDED_C = new UnicodeBlock(211, "ARABIC_EXTENDED_C");
        public static final UnicodeBlock OLD_SOGDIAN = new UnicodeBlock(212, "OLD_SOGDIAN");
        public static final UnicodeBlock SOGDIAN = new UnicodeBlock(213, "SOGDIAN");
        public static final UnicodeBlock OLD_UYGHUR = new UnicodeBlock(214, "OLD_UYGHUR");
        public static final UnicodeBlock CHORASMIAN = new UnicodeBlock(215, "CHORASMIAN");
        public static final UnicodeBlock ELYMAIC = new UnicodeBlock(216, "ELYMAIC");
        public static final UnicodeBlock BRAHMI = new UnicodeBlock(217, "BRAHMI");
        public static final UnicodeBlock KAITHI = new UnicodeBlock(218, "KAITHI");
        public static final UnicodeBlock SORA_SOMPENG = new UnicodeBlock(219, "SORA_SOMPENG");
        public static final UnicodeBlock CHAKMA = new UnicodeBlock(220, "CHAKMA");
        public static final UnicodeBlock MAHAJANI = new UnicodeBlock(221, "MAHAJANI");
        public static final UnicodeBlock SHARADA = new UnicodeBlock(222, "SHARADA");
        public static final UnicodeBlock SINHALA_ARCHAIC_NUMBERS = new UnicodeBlock(223, "SINHALA_ARCHAIC_NUMBERS");
        public static final UnicodeBlock KHOJKI = new UnicodeBlock(224, "KHOJKI");
        public static final UnicodeBlock MULTANI = new UnicodeBlock(225, "MULTANI");
        public static final UnicodeBlock KHUDAWADI = new UnicodeBlock(226, "KHUDAWADI");
        public static final UnicodeBlock GRANTHA = new UnicodeBlock(227, "GRANTHA");
        public static final UnicodeBlock TULU_TIGALARI = new UnicodeBlock(228, "TULU_TIGALARI");
        public static final UnicodeBlock NEWA = new UnicodeBlock(229, "NEWA");
        public static final UnicodeBlock TIRHUTA = new UnicodeBlock(230, "TIRHUTA");
        public static final UnicodeBlock SIDDHAM = new UnicodeBlock(231, "SIDDHAM");
        public static final UnicodeBlock MODI = new UnicodeBlock(232, "MODI");
        public static final UnicodeBlock MONGOLIAN_SUPPLEMENT = new UnicodeBlock(233, "MONGOLIAN_SUPPLEMENT");
        public static final UnicodeBlock TAKRI = new UnicodeBlock(234, "TAKRI");
        public static final UnicodeBlock MYANMAR_EXTENDED_C = new UnicodeBlock(235, "MYANMAR_EXTENDED_C");
        public static final UnicodeBlock AHOM = new UnicodeBlock(236, "AHOM");
        public static final UnicodeBlock DOGRA = new UnicodeBlock(237, "DOGRA");
        public static final UnicodeBlock WARANG_CITI = new UnicodeBlock(238, "WARANG_CITI");
        public static final UnicodeBlock DIVES_AKURU = new UnicodeBlock(239, "DIVES_AKURU");
        public static final UnicodeBlock NANDINAGARI = new UnicodeBlock(240, "NANDINAGARI");
        public static final UnicodeBlock ZANABAZAR_SQUARE = new UnicodeBlock(241, "ZANABAZAR_SQUARE");
        public static final UnicodeBlock SOYOMBO = new UnicodeBlock(242, "SOYOMBO");
        public static final UnicodeBlock UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS_EXTENDED_A = new UnicodeBlock(243, "UNIFIED_CANADIAN_ABORIGINAL_SYLLABICS_EXTENDED_A");
        public static final UnicodeBlock PAU_CIN_HAU = new UnicodeBlock(244, "PAU_CIN_HAU");
        public static final UnicodeBlock DEVANAGARI_EXTENDED_A = new UnicodeBlock(245, "DEVANAGARI_EXTENDED_A");
        public static final UnicodeBlock SUNUWAR = new UnicodeBlock(246, "SUNUWAR");
        public static final UnicodeBlock BHAIKSUKI = new UnicodeBlock(247, "BHAIKSUKI");
        public static final UnicodeBlock MARCHEN = new UnicodeBlock(248, "MARCHEN");
        public static final UnicodeBlock MASARAM_GONDI = new UnicodeBlock(249, "MASARAM_GONDI");
        public static final UnicodeBlock GUNJALA_GONDI = new UnicodeBlock(250, "GUNJALA_GONDI");
        public static final UnicodeBlock MAKASAR = new UnicodeBlock(251, "MAKASAR");
        public static final UnicodeBlock KAWI = new UnicodeBlock(252, "KAWI");
        public static final UnicodeBlock LISU_SUPPLEMENT = new UnicodeBlock(253, "LISU_SUPPLEMENT");
        public static final UnicodeBlock TAMIL_SUPPLEMENT = new UnicodeBlock(254, "TAMIL_SUPPLEMENT");
        public static final UnicodeBlock CUNEIFORM = new UnicodeBlock(255, "CUNEIFORM");
        public static final UnicodeBlock CUNEIFORM_NUMBERS_AND_PUNCTUATION = new UnicodeBlock(256, "CUNEIFORM_NUMBERS_AND_PUNCTUATION");
        public static final UnicodeBlock EARLY_DYNASTIC_CUNEIFORM = new UnicodeBlock(257, "EARLY_DYNASTIC_CUNEIFORM");
        public static final UnicodeBlock CYPRO_MINOAN = new UnicodeBlock(258, "CYPRO_MINOAN");
        public static final UnicodeBlock EGYPTIAN_HIEROGLYPHS = new UnicodeBlock(259, "EGYPTIAN_HIEROGLYPHS");
        public static final UnicodeBlock EGYPTIAN_HIEROGLYPH_FORMAT_CONTROLS = new UnicodeBlock(260, "EGYPTIAN_HIEROGLYPH_FORMAT_CONTROLS");
        public static final UnicodeBlock EGYPTIAN_HIEROGLYPHS_EXTENDED_A = new UnicodeBlock(261, "EGYPTIAN_HIEROGLYPHS_EXTENDED_A");
        public static final UnicodeBlock ANATOLIAN_HIEROGLYPHS = new UnicodeBlock(262, "ANATOLIAN_HIEROGLYPHS");
        public static final UnicodeBlock GURUNG_KHEMA = new UnicodeBlock(263, "GURUNG_KHEMA");
        public static final UnicodeBlock BAMUM_SUPPLEMENT = new UnicodeBlock(264, "BAMUM_SUPPLEMENT");
        public static final UnicodeBlock MRO = new UnicodeBlock(265, "MRO");
        public static final UnicodeBlock TANGSA = new UnicodeBlock(266, "TANGSA");
        public static final UnicodeBlock BASSA_VAH = new UnicodeBlock(267, "BASSA_VAH");
        public static final UnicodeBlock PAHAWH_HMONG = new UnicodeBlock(268, "PAHAWH_HMONG");
        public static final UnicodeBlock KIRAT_RAI = new UnicodeBlock(269, "KIRAT_RAI");
        public static final UnicodeBlock MEDEFAIDRIN = new UnicodeBlock(270, "MEDEFAIDRIN");
        public static final UnicodeBlock MIAO = new UnicodeBlock(271, "MIAO");
        public static final UnicodeBlock IDEOGRAPHIC_SYMBOLS_AND_PUNCTUATION = new UnicodeBlock(272, "IDEOGRAPHIC_SYMBOLS_AND_PUNCTUATION");
        public static final UnicodeBlock TANGUT = new UnicodeBlock(273, "TANGUT");
        public static final UnicodeBlock TANGUT_COMPONENTS = new UnicodeBlock(274, "TANGUT_COMPONENTS");
        public static final UnicodeBlock KHITAN_SMALL_SCRIPT = new UnicodeBlock(275, "KHITAN_SMALL_SCRIPT");
        public static final UnicodeBlock TANGUT_SUPPLEMENT = new UnicodeBlock(276, "TANGUT_SUPPLEMENT");
        public static final UnicodeBlock KANA_EXTENDED_B = new UnicodeBlock(277, "KANA_EXTENDED_B");
        public static final UnicodeBlock KANA_SUPPLEMENT = new UnicodeBlock(278, "KANA_SUPPLEMENT");
        public static final UnicodeBlock KANA_EXTENDED_A = new UnicodeBlock(279, "KANA_EXTENDED_A");
        public static final UnicodeBlock SMALL_KANA_EXTENSION = new UnicodeBlock(280, "SMALL_KANA_EXTENSION");
        public static final UnicodeBlock NUSHU = new UnicodeBlock(281, "NUSHU");
        public static final UnicodeBlock DUPLOYAN = new UnicodeBlock(282, "DUPLOYAN");
        public static final UnicodeBlock SHORTHAND_FORMAT_CONTROLS = new UnicodeBlock(283, "SHORTHAND_FORMAT_CONTROLS");
        public static final UnicodeBlock SYMBOLS_FOR_LEGACY_COMPUTING_SUPPLEMENT = new UnicodeBlock(284, "SYMBOLS_FOR_LEGACY_COMPUTING_SUPPLEMENT");
        public static final UnicodeBlock ZNAMENNY_MUSICAL_NOTATION = new UnicodeBlock(285, "ZNAMENNY_MUSICAL_NOTATION");
        public static final UnicodeBlock BYZANTINE_MUSICAL_SYMBOLS = new UnicodeBlock(286, "BYZANTINE_MUSICAL_SYMBOLS");
        public static final UnicodeBlock MUSICAL_SYMBOLS = new UnicodeBlock(287, "MUSICAL_SYMBOLS");
        public static final UnicodeBlock ANCIENT_GREEK_MUSICAL_NOTATION = new UnicodeBlock(288, "ANCIENT_GREEK_MUSICAL_NOTATION");
        public static final UnicodeBlock KAKTOVIK_NUMERALS = new UnicodeBlock(289, "KAKTOVIK_NUMERALS");
        public static final UnicodeBlock MAYAN_NUMERALS = new UnicodeBlock(290, "MAYAN_NUMERALS");
        public static final UnicodeBlock TAI_XUAN_JING_SYMBOLS = new UnicodeBlock(291, "TAI_XUAN_JING_SYMBOLS");
        public static final UnicodeBlock COUNTING_ROD_NUMERALS = new UnicodeBlock(292, "COUNTING_ROD_NUMERALS");
        public static final UnicodeBlock MATHEMATICAL_ALPHANUMERIC_SYMBOLS = new UnicodeBlock(293, "MATHEMATICAL_ALPHANUMERIC_SYMBOLS");
        public static final UnicodeBlock SUTTON_SIGNWRITING = new UnicodeBlock(294, "SUTTON_SIGNWRITING");
        public static final UnicodeBlock LATIN_EXTENDED_G = new UnicodeBlock(295, "LATIN_EXTENDED_G");
        public static final UnicodeBlock GLAGOLITIC_SUPPLEMENT = new UnicodeBlock(296, "GLAGOLITIC_SUPPLEMENT");
        public static final UnicodeBlock CYRILLIC_EXTENDED_D = new UnicodeBlock(297, "CYRILLIC_EXTENDED_D");
        public static final UnicodeBlock NYIAKENG_PUACHUE_HMONG = new UnicodeBlock(298, "NYIAKENG_PUACHUE_HMONG");
        public static final UnicodeBlock TOTO = new UnicodeBlock(299, "TOTO");
        public static final UnicodeBlock WANCHO = new UnicodeBlock(300, "WANCHO");
        public static final UnicodeBlock NAG_MUNDARI = new UnicodeBlock(301, "NAG_MUNDARI");
        public static final UnicodeBlock OL_ONAL = new UnicodeBlock(302, "OL_ONAL");
        public static final UnicodeBlock ETHIOPIC_EXTENDED_B = new UnicodeBlock(303, "ETHIOPIC_EXTENDED_B");
        public static final UnicodeBlock MENDE_KIKAKUI = new UnicodeBlock(304, "MENDE_KIKAKUI");
        public static final UnicodeBlock ADLAM = new UnicodeBlock(305, "ADLAM");
        public static final UnicodeBlock INDIC_SIYAQ_NUMBERS = new UnicodeBlock(306, "INDIC_SIYAQ_NUMBERS");
        public static final UnicodeBlock OTTOMAN_SIYAQ_NUMBERS = new UnicodeBlock(307, "OTTOMAN_SIYAQ_NUMBERS");
        public static final UnicodeBlock ARABIC_MATHEMATICAL_ALPHABETIC_SYMBOLS = new UnicodeBlock(308, "ARABIC_MATHEMATICAL_ALPHABETIC_SYMBOLS");
        public static final UnicodeBlock MAHJONG_TILES = new UnicodeBlock(309, "MAHJONG_TILES");
        public static final UnicodeBlock DOMINO_TILES = new UnicodeBlock(310, "DOMINO_TILES");
        public static final UnicodeBlock PLAYING_CARDS = new UnicodeBlock(311, "PLAYING_CARDS");
        public static final UnicodeBlock ENCLOSED_ALPHANUMERIC_SUPPLEMENT = new UnicodeBlock(312, "ENCLOSED_ALPHANUMERIC_SUPPLEMENT");
        public static final UnicodeBlock ENCLOSED_IDEOGRAPHIC_SUPPLEMENT = new UnicodeBlock(313, "ENCLOSED_IDEOGRAPHIC_SUPPLEMENT");
        public static final UnicodeBlock MISCELLANEOUS_SYMBOLS_AND_PICTOGRAPHS = new UnicodeBlock(314, "MISCELLANEOUS_SYMBOLS_AND_PICTOGRAPHS");
        public static final UnicodeBlock EMOTICONS = new UnicodeBlock(315, "EMOTICONS");
        public static final UnicodeBlock ORNAMENTAL_DINGBATS = new UnicodeBlock(316, "ORNAMENTAL_DINGBATS");
        public static final UnicodeBlock TRANSPORT_AND_MAP_SYMBOLS = new UnicodeBlock(317, "TRANSPORT_AND_MAP_SYMBOLS");
        public static final UnicodeBlock ALCHEMICAL_SYMBOLS = new UnicodeBlock(318, "ALCHEMICAL_SYMBOLS");
        public static final UnicodeBlock GEOMETRIC_SHAPES_EXTENDED = new UnicodeBlock(319, "GEOMETRIC_SHAPES_EXTENDED");
        public static final UnicodeBlock SUPPLEMENTAL_ARROWS_C = new UnicodeBlock(320, "SUPPLEMENTAL_ARROWS_C");
        public static final UnicodeBlock SUPPLEMENTAL_SYMBOLS_AND_PICTOGRAPHS = new UnicodeBlock(321, "SUPPLEMENTAL_SYMBOLS_AND_PICTOGRAPHS");
        public static final UnicodeBlock CHESS_SYMBOLS = new UnicodeBlock(322, "CHESS_SYMBOLS");
        public static final UnicodeBlock SYMBOLS_AND_PICTOGRAPHS_EXTENDED_A = new UnicodeBlock(323, "SYMBOLS_AND_PICTOGRAPHS_EXTENDED_A");
        public static final UnicodeBlock SYMBOLS_FOR_LEGACY_COMPUTING = new UnicodeBlock(324, "SYMBOLS_FOR_LEGACY_COMPUTING");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B = new UnicodeBlock(325, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C = new UnicodeBlock(326, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D = new UnicodeBlock(327, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_E = new UnicodeBlock(328, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_E");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_F = new UnicodeBlock(329, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_F");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_I = new UnicodeBlock(330, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_I");
        public static final UnicodeBlock CJK_COMPATIBILITY_IDEOGRAPHS_SUPPLEMENT = new UnicodeBlock(331, "CJK_COMPATIBILITY_IDEOGRAPHS_SUPPLEMENT");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_G = new UnicodeBlock(332, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_G");
        public static final UnicodeBlock CJK_UNIFIED_IDEOGRAPHS_EXTENSION_H = new UnicodeBlock(333, "CJK_UNIFIED_IDEOGRAPHS_EXTENSION_H");
        public static final UnicodeBlock TAGS = new UnicodeBlock(334, "TAGS");
        public static final UnicodeBlock VARIATION_SELECTORS_SUPPLEMENT = new UnicodeBlock(335, "VARIATION_SELECTORS_SUPPLEMENT");
        public static final UnicodeBlock SUPPLEMENTARY_PRIVATE_USE_AREA_A = new UnicodeBlock(336, "SUPPLEMENTARY_PRIVATE_USE_AREA_A");
        public static final UnicodeBlock SUPPLEMENTARY_PRIVATE_USE_AREA_B = new UnicodeBlock(337, "SUPPLEMENTARY_PRIVATE_USE_AREA_B");

        @Deprecated(since = "1.5")
        public static final UnicodeBlock SURROGATES_AREA = new UnicodeBlock("SURROGATES_AREA");

        public static final UnicodeBlock of(char c) {
            return of((int) c);
        }

        public static final UnicodeBlock of(int codePoint) {
            checkCodePoint(codePoint);
            int id = blockOf(codePoint);
            return id < 0 ? null : BY_ID[id];
        }

        public static final UnicodeBlock forName(String blockName) {
            String upper = blockName.toUpperCase(java.util.Locale.ROOT);
            if ("SURROGATES_AREA".equals(upper)) {
                return SURROGATES_AREA;
            }
            int id = blockNamed(upper);
            if (id < 0) {
                throw new IllegalArgumentException("Not a valid block name: " + blockName);
            }
            return BY_ID[id];
        }

        private static native int blockOf(int codePoint);

        private static native int blockNamed(String upperName);
    }
}
