package java.util.regex;

import java.util.Locale;

/**
 * The code point sets behind \d, \s, \w, \h, \v and \p{...}, as the Pattern API documentation
 * defines them, with and without UNICODE_CHARACTER_CLASS.
 */
final class RegexProperties {
    private RegexProperties() {
    }

    // Constant expressions, so the class needs no initializer and its callers no initialization
    // check.
    private static final int LETTERS = 1 << Character.UPPERCASE_LETTER |
            1 << Character.LOWERCASE_LETTER | 1 << Character.TITLECASE_LETTER |
            1 << Character.MODIFIER_LETTER | 1 << Character.OTHER_LETTER;
    private static final int CASED_LETTERS = 1 << Character.UPPERCASE_LETTER |
            1 << Character.LOWERCASE_LETTER | 1 << Character.TITLECASE_LETTER;
    private static final int MARKS = 1 << Character.NON_SPACING_MARK |
            1 << Character.ENCLOSING_MARK | 1 << Character.COMBINING_SPACING_MARK;
    private static final int NUMBERS = 1 << Character.DECIMAL_DIGIT_NUMBER |
            1 << Character.LETTER_NUMBER | 1 << Character.OTHER_NUMBER;
    private static final int SEPARATORS = 1 << Character.SPACE_SEPARATOR |
            1 << Character.LINE_SEPARATOR | 1 << Character.PARAGRAPH_SEPARATOR;
    private static final int OTHERS = 1 << Character.CONTROL | 1 << Character.FORMAT |
            1 << Character.PRIVATE_USE | 1 << Character.SURROGATE | 1 << Character.UNASSIGNED;
    private static final int PUNCTUATION = 1 << Character.DASH_PUNCTUATION |
            1 << Character.START_PUNCTUATION | 1 << Character.END_PUNCTUATION |
            1 << Character.CONNECTOR_PUNCTUATION | 1 << Character.OTHER_PUNCTUATION |
            1 << Character.INITIAL_QUOTE_PUNCTUATION | 1 << Character.FINAL_QUOTE_PUNCTUATION;
    private static final int SYMBOLS = 1 << Character.MATH_SYMBOL | 1 << Character.CURRENCY_SYMBOL |
            1 << Character.MODIFIER_SYMBOL | 1 << Character.OTHER_SYMBOL;

    /**
     * The two-letter category names, each at twice the value of its Character constant. No constant
     * is 17; the name repeated there is found at its first place.
     */
    private static final String CODES = "CnLuLlLtLmLoMnMeMcNdNlNoZsZlZpCcCfCnCoCsPdPsPePcPoSmScSkSoPiPf";

    private static int bits(int... categories) {
        int mask = 0;
        for (int c : categories) {
            mask |= 1 << c;
        }
        return mask;
    }

    /** The general category mask for a category name such as "Lu" or "L", or 0 when there is none. */
    static int categoryMask(String name) {
        return switch (name) {
            case "L" -> LETTERS;
            case "M" -> MARKS;
            case "N" -> NUMBERS;
            case "Z" -> SEPARATORS;
            case "C" -> OTHERS;
            case "P" -> PUNCTUATION;
            case "S" -> SYMBOLS;
            case "LC" -> CASED_LETTERS;
            case "LD" -> LETTERS | 1 << Character.DECIMAL_DIGIT_NUMBER;
            default -> {
                // Two-letter codes stand in the order of the Character constants they name.
                int at = name.length() == 2 ? CODES.indexOf(name) : -1;
                yield at >= 0 && at % 2 == 0 ? 1 << at / 2 : 0;
            }
        };
    }

    /**
     * Whether a known \p{...} name stands for an ASCII or Latin-1 set: the POSIX classes when
     * not Unicode, and ASCII and L1 always.
     */
    static boolean isAsciiClass(String name, boolean unicodeClasses) {
        String bare = name.startsWith("Is") ? name.substring(2) : name;
        if (bare.equals("ASCII") || bare.equals("L1")) {
            return true;
        }
        return !unicodeClasses && !name.startsWith("Is") && asciiPosix(name) != null;
    }

    /** The set a \p{...} name stands for, or null when the name is unknown. */
    static CodePointTest named(String name, boolean unicodeClasses) {
        int equals = name.indexOf('=');
        if (equals >= 0) {
            return keyed(name.substring(0, equals).toLowerCase(Locale.ROOT), name.substring(equals + 1));
        }
        if (name.startsWith("In")) {
            return block(name.substring(2));
        }
        // "Is" asks for the Unicode meaning, whatever the flags, and also reaches the scripts.
        boolean is = name.startsWith("Is");
        String bare = is ? name.substring(2) : name;
        CodePointTest set = is ? binaryProperty(bare) : null;
        if (set == null && (is || unicodeClasses)) {
            set = unicodePosix(bare);
        }
        if (set == null) {
            set = asciiPosix(bare);
        }
        if (set == null) {
            set = otherNamed(bare);
        }
        return set == null && is ? script(bare) : set;
    }

    /** The set a \p{key=value} name stands for, or null when either part is unknown. */
    private static CodePointTest keyed(String key, String value) {
        return switch (key) {
            case "sc", "script" -> script(value);
            case "blk", "block" -> block(value);
            case "gc", "general_category" -> {
                // The POSIX names keep their ASCII meaning here, whatever the flags.
                CodePointTest posix = asciiPosix(value);
                yield posix != null ? posix : otherNamed(value);
            }
            default -> null;
        };
    }

    /** The java names, all, L1 and the general categories. */
    private static CodePointTest otherNamed(String name) {
        if (name.startsWith("java")) {
            return javaMethod(name.substring(4));
        }
        if (name.equals("all")) {
            return CodePointTest.any();
        }
        if (name.equals("L1")) {
            return CodePointTest.between(0, 0xFF);
        }
        int mask = categoryMask(name);
        return mask == 0 ? null : CodePointTest.categories(mask);
    }

    /**
     * Under CASE_INSENSITIVE the case properties accept every cased character: Lu, Ll and Lt
     * the three cased letter categories, the case predicates any character with a case, and the
     * ASCII classes both ASCII cases. Null for other names.
     */
    static CodePointTest withoutCase(String name, boolean unicodeClasses) {
        String category = name;
        int eq = name.indexOf('=');
        if (eq >= 0) {
            String key = name.substring(0, eq).toLowerCase(Locale.ROOT);
            category = key.equals("gc") || key.equals("general_category") ? name.substring(eq + 1) : "";
        } else if (name.startsWith("Is")) {
            category = name.substring(2);
            String key = category.toUpperCase(Locale.ROOT).replace("_", "").replace(" ", "");
            if (key.equals("LOWERCASE") || key.equals("UPPERCASE") || key.equals("TITLECASE")) {
                return RegexProperties::hasCase;
            }
        }
        switch (category) {
            case "Lu", "Ll", "Lt" -> {
                return CodePointTest.categories(CASED_LETTERS);
            }
            case "javaLowerCase", "javaUpperCase", "javaTitleCase" -> {
                return eq < 0 ? RegexProperties::hasCase : null;
            }
            case "Lower", "Upper" -> {
                if (eq >= 0 || name.startsWith("Is")) {
                    return null;
                }
                return unicodeClasses ? RegexProperties::hasCase : CodePointTest::isAsciiLetter;
            }
            default -> {
                return null;
            }
        }
    }

    private static boolean hasCase(int cp) {
        return Character.isLowerCase(cp) || Character.isUpperCase(cp) || Character.isTitleCase(cp);
    }

    /** Code points of the script a name or ISO 15924 code names, compared without case. */
    private static CodePointTest script(String name) {
        int script = scriptNamed(name.toUpperCase(Locale.ROOT));
        return script < 0 ? null : cp -> scriptOf(cp) == script;
    }

    /** Code points of the Unicode block a name names, compared without case. */
    private static CodePointTest block(String name) {
        int block = blockNamed(name.toUpperCase(Locale.ROOT));
        return block < 0 ? null : cp -> blockOf(cp) == block;
    }

    /** The script of a code point, numbered as scriptNamed numbers them. */
    private static native int scriptOf(int cp);

    /** The Unicode block of a code point, numbered as blockNamed numbers them, or -1 for none. */
    private static native int blockOf(int cp);

    /** The script an uppercased name or ISO 15924 code names, or -1. */
    private static native int scriptNamed(String upperName);

    /** The block an uppercased block name names, or -1. */
    private static native int blockNamed(String upperName);

    /** A binary property by its name, without regard to case. */
    private static CodePointTest binaryProperty(String name) {
        return switch (name.toUpperCase(Locale.ROOT)) {
            case "ALPHABETIC" -> Character::isAlphabetic;
            case "IDEOGRAPHIC" -> Character::isIdeographic;
            case "LETTER" -> Character::isLetter;
            case "LOWERCASE" -> Character::isLowerCase;
            case "UPPERCASE" -> Character::isUpperCase;
            case "TITLECASE" -> Character::isTitleCase;
            case "PUNCTUATION" -> CodePointTest.categories(PUNCTUATION);
            case "CONTROL" -> CodePointTest.categories(bits(Character.CONTROL));
            case "WHITE_SPACE", "WHITESPACE" -> RegexProperties::isWhiteSpace;
            case "DIGIT" -> Character::isDigit;
            case "HEX_DIGIT", "HEXDIGIT" -> cp -> Character.digit(cp, 16) >= 0;
            case "JOIN_CONTROL", "JOINCONTROL" -> RegexProperties::isJoinControl;
            case "WORD" -> RegexProperties::isUnicodeWord;
            case "NONCHARACTER_CODE_POINT", "NONCHARACTERCODEPOINT" -> cp -> cp >= 0xFDD0 && cp <= 0xFDEF || (cp & 0xFFFE) == 0xFFFE;
            case "ASSIGNED" -> cp -> Character.getType(cp) != Character.UNASSIGNED;
            case "EMOJI" -> Character::isEmoji;
            case "EMOJI_PRESENTATION" -> Character::isEmojiPresentation;
            case "EMOJI_MODIFIER" -> Character::isEmojiModifier;
            case "EMOJI_MODIFIER_BASE" -> Character::isEmojiModifierBase;
            case "EMOJI_COMPONENT" -> Character::isEmojiComponent;
            case "EXTENDED_PICTOGRAPHIC" -> Character::isExtendedPictographic;
            default -> null;
        };
    }

    private static CodePointTest javaMethod(String name) {
        return switch (name) {
            case "LowerCase" -> Character::isLowerCase;
            case "UpperCase" -> Character::isUpperCase;
            case "Whitespace" -> Character::isWhitespace;
            case "Mirrored" -> Character::isMirrored;
            case "Letter" -> Character::isLetter;
            case "Digit" -> Character::isDigit;
            case "LetterOrDigit" -> Character::isLetterOrDigit;
            case "Alphabetic" -> Character::isAlphabetic;
            case "Ideographic" -> Character::isIdeographic;
            case "TitleCase" -> Character::isTitleCase;
            case "Defined" -> Character::isDefined;
            case "IdentifierIgnorable" -> Character::isIdentifierIgnorable;
            case "ISOControl" -> Character::isISOControl;
            case "JavaIdentifierStart" -> Character::isJavaIdentifierStart;
            case "JavaIdentifierPart" -> Character::isJavaIdentifierPart;
            case "UnicodeIdentifierStart" -> Character::isUnicodeIdentifierStart;
            case "UnicodeIdentifierPart" -> Character::isUnicodeIdentifierPart;
            case "SpaceChar" -> Character::isSpaceChar;
            default -> null;
        };
    }

    /**
     * A POSIX class under its Unicode meaning, by its name without regard to case. ASCII has no
     * other meaning, so it is not among these.
     */
    private static CodePointTest unicodePosix(String name) {
        return switch (name.toUpperCase(Locale.ROOT)) {
            case "LOWER" -> Character::isLowerCase;
            case "UPPER" -> Character::isUpperCase;
            case "ALPHA" -> Character::isAlphabetic;
            case "DIGIT" -> Character::isDigit;
            case "ALNUM" -> cp -> Character.isAlphabetic(cp) || Character.isDigit(cp);
            case "PUNCT" -> CodePointTest.categories(PUNCTUATION);
            case "GRAPH" -> RegexProperties::isUnicodeGraph;
            case "PRINT" -> cp -> (isUnicodeGraph(cp) || isUnicodeBlank(cp))
                    && Character.getType(cp) != Character.CONTROL;
            case "BLANK" -> RegexProperties::isUnicodeBlank;
            case "CNTRL" -> CodePointTest.categories(bits(Character.CONTROL));
            case "XDIGIT" -> cp -> Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER || isHexDigit(cp);
            case "SPACE" -> RegexProperties::isWhiteSpace;
            default -> null;
        };
    }

    /** A POSIX class as it is without UNICODE_CHARACTER_CLASS, by its exact name. */
    private static CodePointTest asciiPosix(String name) {
        return switch (name) {
            case "Lower" -> CodePointTest.between('a', 'z');
            case "Upper" -> CodePointTest.between('A', 'Z');
            case "ASCII" -> CodePointTest.between(0, 0x7F);
            case "Alpha" -> CodePointTest::isAsciiLetter;
            case "Digit" -> CodePointTest.between('0', '9');
            case "Alnum" -> cp -> CodePointTest.isAsciiLetter(cp) || cp >= '0' && cp <= '9';
            case "Punct" -> RegexProperties::isAsciiPunct;
            case "Graph" -> cp -> cp > 0x20 && cp < 0x7F;
            case "Print" -> cp -> cp >= 0x20 && cp < 0x7F;
            case "Blank" -> cp -> cp == ' ' || cp == '\t';
            case "Cntrl" -> cp -> cp < 0x20 || cp == 0x7F;
            case "XDigit" -> cp -> cp >= '0' && cp <= '9' || cp >= 'a' && cp <= 'f' || cp >= 'A' && cp <= 'F';
            case "Space" -> RegexProperties::isAsciiSpace;
            default -> null;
        };
    }

    /** \d, \s, \w, \h or \v, by the letter after the backslash. */
    static CodePointTest predefined(char letter, boolean unicodeClasses) {
        return switch (letter) {
            case 'd' -> unicodeClasses ? Character::isDigit : CodePointTest.between('0', '9');
            case 's' -> unicodeClasses ? RegexProperties::isWhiteSpace : RegexProperties::isAsciiSpace;
            case 'w' -> unicodeClasses ? RegexProperties::isUnicodeWord : RegexProperties::isAsciiWord;
            case 'h' -> RegexProperties::isHorizontalSpace;
            case 'v' -> RegexProperties::isVerticalSpace;
            default -> throw new IllegalArgumentException("no predefined class \\" + letter);
        };
    }

    static boolean isAsciiWord(int cp) {
        return CodePointTest.isAsciiLetter(cp) || cp >= '0' && cp <= '9' || cp == '_';
    }

    static boolean isUnicodeWord(int cp) {
        if (Character.isAlphabetic(cp)) {
            return true;
        }
        int type = Character.getType(cp);
        return (MARKS >> type & 1) != 0 || type == Character.DECIMAL_DIGIT_NUMBER
                || type == Character.CONNECTOR_PUNCTUATION || isJoinControl(cp);
    }

    static boolean isAsciiSpace(int cp) {
        return cp == ' ' || cp >= '\t' && cp <= '\r';
    }

    /** The Unicode White_Space property (PropList.txt of the UCD). */
    static boolean isWhiteSpace(int cp) {
        return cp >= 0x09 && cp <= 0x0D || cp == 0x20 || cp == 0x85 || cp == 0xA0 || cp == 0x1680
                || cp >= 0x2000 && cp <= 0x200A || cp == 0x2028 || cp == 0x2029 || cp == 0x202F
                || cp == 0x205F || cp == 0x3000;
    }

    /** The Unicode Hex_Digit property (PropList.txt of the UCD). */
    static boolean isHexDigit(int cp) {
        return cp >= '0' && cp <= '9' || cp >= 'a' && cp <= 'f' || cp >= 'A' && cp <= 'F'
                || cp >= 0xFF10 && cp <= 0xFF19 || cp >= 0xFF21 && cp <= 0xFF26 || cp >= 0xFF41 && cp <= 0xFF46;
    }

    static boolean isJoinControl(int cp) {
        return cp == 0x200C || cp == 0x200D;
    }

    static boolean isHorizontalSpace(int cp) {
        return cp == ' ' || cp == '\t' || cp == 0xA0 || cp == 0x1680 || cp == 0x180E
                || cp >= 0x2000 && cp <= 0x200A || cp == 0x202F || cp == 0x205F || cp == 0x3000;
    }

    static boolean isVerticalSpace(int cp) {
        return cp >= '\n' && cp <= '\r' || cp == 0x85 || cp == 0x2028 || cp == 0x2029;
    }

    private static boolean isAsciiPunct(int cp) {
        return cp >= '!' && cp <= '/' || cp >= ':' && cp <= '@' || cp >= '[' && cp <= '`' || cp >= '{' && cp <= '~';
    }

    private static boolean isUnicodeGraph(int cp) {
        if (isWhiteSpace(cp)) {
            return false;
        }
        int type = Character.getType(cp);
        return type != Character.CONTROL && type != Character.SURROGATE && type != Character.UNASSIGNED;
    }

    private static boolean isUnicodeBlank(int cp) {
        if (!isWhiteSpace(cp)) {
            return false;
        }
        int type = Character.getType(cp);
        return type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR
                && !(cp >= 0x0A && cp <= 0x0D) && cp != 0x85;
    }
}
