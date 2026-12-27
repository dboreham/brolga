package java.text;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;
import java.util.TimeZone;
import brolga.internal.LocaleSupport;
import brolga.internal.ZoneStrings;
import brolga.internal.ZoneTextNames;

/**
 * Date formatting and parsing from a pattern, through the formatter's {@link Calendar}. The pattern
 * letters follow the class documentation; parsing rules not stated there (whitespace, adjacent
 * numeric fields, zone names, error indexes) follow probes on OpenJDK 25, recorded in
 * reports/simpledateformat-probes.
 *
 * <p>Locale data exists for the root locale, English and US English. Localized patterns and the
 * number format are not provided.
 */
public class SimpleDateFormat extends DateFormat {

    // BEGIN generated: long-eras
    // Written by scripts/text_tables.py; do not edit.
    // CLDR 47 (Unicode License v3): main/root.xml, main/en.xml, main/en_001.xml, main/en_GB.xml,
    // supplemental/supplementalData.xml, supplemental/dayPeriods.xml
    // cldr-common-47.zip sha256 d5ee2abac64158c04884a722f8ef4830ea22b6c74aac20185be2838db8eda788
    /** English long era names, which parsing accepts beside the symbols' short ones. */
    private static final String[] LONG_ERAS = {"Before Christ", "Anno Domini"};
    // END generated: long-eras

    private String pattern;
    private Element[] elements;
    private DateFormatSymbols symbols;
    private boolean symbolsGiven;
    private Locale locale;
    private Date defaultCenturyStart;
    private int defaultCenturyStartYear;

    /** A literal (letter 0) or a pattern letter repeated {@code count} times. */
    private static final class Element {
        final char letter;
        final int count;
        final String text;
        final boolean abutted;

        Element(char letter, int count, String text, boolean abutted) {
            this.letter = letter;
            this.count = count;
            this.text = text;
            this.abutted = abutted;
        }

        /** Whether the field reads and writes a number. */
        boolean numeric() {
            return letter != 0 && "GEazZX".indexOf(letter) < 0 && !((letter == 'M' || letter == 'L') && count >= 3);
        }
    }

    public SimpleDateFormat() {
        this(dateTimePattern(SHORT, SHORT, Locale.getDefault(Locale.Category.FORMAT)));
    }

    public SimpleDateFormat(String pattern) {
        this(pattern, Locale.getDefault(Locale.Category.FORMAT));
    }

    public SimpleDateFormat(String pattern, Locale locale) {
        this(pattern, DateFormatSymbols.getInstance(locale), locale);
    }

    public SimpleDateFormat(String pattern, DateFormatSymbols formatSymbols) {
        this(pattern, (DateFormatSymbols) formatSymbols.clone(), numberLocale());
        symbolsGiven = true;
    }

    /**
     * The default format locale, which writes the digits of a date even when the symbols come
     * from the caller. It needs data the library has.
     */
    private static Locale numberLocale() {
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        if (!LocaleSupport.hasFormattingData(locale)) {
            throw LocaleSupport.missing("number formatting data for locale " + locale
                    + ", which the digits of a date use", locale);
        }
        return locale;
    }

    private SimpleDateFormat(String pattern, DateFormatSymbols symbols, Locale locale) {
        LocaleSupport.requireNoUnicodeKey(locale, "tz", "date and time formatting");
        this.symbols = symbols;
        this.locale = locale;
        this.elements = compile(Objects.requireNonNull(pattern));
        this.pattern = pattern;
        numberFormat = NumberFormat.getIntegerInstance(locale);
        numberFormat.setGroupingUsed(false);
        String weekKey = locale.getUnicodeLocaleType("rg") != null ? "rg"
                : locale.getUnicodeLocaleType("fw") != null ? "fw" : null;
        if (weekKey != null) {
            for (Element element : elements) {
                if (element.letter == 'Y' || element.letter == 'w' || element.letter == 'W') {
                    throw LocaleSupport.missing("week date formatting for locale " + locale
                            + " needs Unicode key " + weekKey + " data, which is not in this build yet", locale);
                }
            }
            LocaleSupport.requireNoUnicodeKey(locale, "ca", "calendar selection");
            LocaleSupport.requireNoUnicodeKey(locale, "tz", "calendar time zone");
            calendar = Calendar.getInstance(TimeZone.getDefault(), locale.stripExtensions());
        } else {
            calendar = Calendar.getInstance(TimeZone.getDefault(), locale);
        }
        calendar.setTimeInMillis(System.currentTimeMillis());
        calendar.add(Calendar.YEAR, -80);
        setCenturyStart(calendar.getTime());
    }

    /**
     * The formatter writes and reads digits itself, so it takes only the number format it already
     * has.
     */
    @Override
    public void setNumberFormat(NumberFormat format) {
        if (format != numberFormat) {
            throw new UnsupportedOperationException("SimpleDateFormat.setNumberFormat with another number format is not "
                    + "in this build, because the formatter writes and reads digits itself");
        }
    }

    public void set2DigitYearStart(Date startDate) {
        setCenturyStart(startDate);
    }

    private void setCenturyStart(Date startDate) {
        defaultCenturyStart = new Date(startDate.getTime());
        calendar.setTime(startDate);
        defaultCenturyStartYear = calendar.get(Calendar.YEAR);
    }

    public Date get2DigitYearStart() {
        return (Date) defaultCenturyStart.clone();
    }

    public void applyPattern(String pattern) {
        elements = compile(pattern);
        this.pattern = pattern;
    }

    public String toPattern() {
        return pattern;
    }

    public void applyLocalizedPattern(String pattern) {
        throw new UnsupportedOperationException("localized date patterns");
    }

    public String toLocalizedPattern() {
        throw new UnsupportedOperationException("localized date patterns");
    }

    public DateFormatSymbols getDateFormatSymbols() {
        return (DateFormatSymbols) symbols.clone();
    }

    public void setDateFormatSymbols(DateFormatSymbols newFormatSymbols) {
        symbols = (DateFormatSymbols) newFormatSymbols.clone();
        symbolsGiven = true;
    }

    /**
     * A named date or time style of {@code locale} that equals this format, as MessageFormat's
     * API docs map them, else {@code date} and this pattern. Medium is tried first, since it is
     * the default style and is written with no style. A locale with no date data has no named
     * style.
     */
    @Override
    String messageElement(StringBuffer buffer, Locale locale) {
        String[] names = {",full", ",long", "", ",short"};
        try {
            for (int style : new int[] {MEDIUM, SHORT, LONG, FULL}) {
                if (equals(getDateInstance(style, locale))) {
                    buffer.append(",date").append(names[style]);
                    return null;
                }
                if (equals(getTimeInstance(style, locale))) {
                    buffer.append(",time").append(names[style]);
                    return null;
                }
            }
        } catch (UnsupportedOperationException e) {
            // No date data for the locale: no named style can equal this format.
        }
        // No pattern element names the empty pattern: an empty style reads back as the default one,
        // so type and style are left out, as MessageFormat.toPattern documents.
        if (pattern.isEmpty()) {
            return null;
        }
        buffer.append(",date,");
        // A pattern of blanks alone would read back as the default style, so it is quoted.
        return pattern.trim().isEmpty() ? "'" + pattern + "'" : pattern;
    }

    /**
     * The formatted text, each pattern field's run carrying its {@link DateFormat.Field} as both
     * key and value, and literal text carrying none, as probes on OpenJDK 25 show.
     */
    @Override
    public AttributedCharacterIterator formatToCharacterIterator(Object obj) {
        if (obj == null) {
            throw new NullPointerException("formatToCharacterIterator must be passed non-null object");
        }
        StringBuffer text = new StringBuffer();
        int[] ends = new int[elements.length + 1];
        calendar.setTime(asDate(obj));
        for (int i = 0; i < elements.length; i++) {
            Element e = elements[i];
            if (e.letter == 0) {
                text.append(e.text);
            } else {
                formatField(e.letter, e.count, text);
            }
            ends[i + 1] = text.length();
        }
        AttributedString result = new AttributedString(text.toString());
        for (int i = 0; i < elements.length; i++) {
            char letter = elements[i].letter;
            if (letter != 0 && ends[i] < ends[i + 1]) {
                DateFormat.Field field = attributeOf(letter);
                result.addAttribute(field, field, ends[i], ends[i + 1]);
            }
        }
        return result.getIterator();
    }

    private static Date asDate(Object obj) {
        if (obj instanceof Date date) {
            return date;
        }
        if (obj instanceof Number number) {
            return new Date(number.longValue());
        }
        throw new IllegalArgumentException("Cannot format given Object as a Date");
    }

    @Override
    public Object clone() {
        SimpleDateFormat copy = (SimpleDateFormat) super.clone();
        copy.symbols = (DateFormatSymbols) symbols.clone();
        copy.defaultCenturyStart = (Date) defaultCenturyStart.clone();
        return copy;
    }

    @Override
    public int hashCode() {
        return pattern.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof SimpleDateFormat other && super.equals(other) && pattern.equals(other.pattern)
                && symbols.equals(other.symbols);
    }

    // --- Pattern ---

    private static Element[] compile(String pattern) {
        java.util.List<Element> out = new java.util.ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                int end = i + 1;
                if (end < pattern.length() && pattern.charAt(end) == '\'') {
                    literal.append('\'');
                    i = end + 1;
                    continue;
                }
                while (true) {
                    if (end >= pattern.length()) {
                        throw new IllegalArgumentException("Unterminated quote");
                    }
                    char q = pattern.charAt(end);
                    if (q == '\'' && end + 1 < pattern.length() && pattern.charAt(end + 1) == '\'') {
                        literal.append('\'');
                        end += 2;
                    } else if (q == '\'') {
                        break;
                    } else {
                        literal.append(q);
                        end++;
                    }
                }
                i = end + 1;
            } else if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') {
                if (attributeOf(c) == null) {
                    throw new IllegalArgumentException("Illegal pattern character '" + c + "'");
                }
                int count = 1;
                while (i + count < pattern.length() && pattern.charAt(i + count) == c) {
                    count++;
                }
                if (c == 'X' && count > 3) {
                    throw new IllegalArgumentException("invalid ISO 8601 format: length=" + count);
                }
                if (!literal.isEmpty()) {
                    out.add(new Element((char) 0, 0, literal.toString(), false));
                    literal.setLength(0);
                }
                out.add(new Element(c, count, null, false));
                i += count;
            } else {
                literal.append(c);
                i++;
            }
        }
        if (!literal.isEmpty()) {
            out.add(new Element((char) 0, 0, literal.toString(), false));
        }
        Element[] elements = out.toArray(new Element[0]);
        for (int k = 0; k + 1 < elements.length; k++) {
            if (elements[k].numeric() && elements[k + 1].numeric()) {
                elements[k] = new Element(elements[k].letter, elements[k].count, null, true);
            }
        }
        return elements;
    }

    /**
     * The attribute of the pattern letter {@code letter}, or null when no pattern has that letter.
     * What Y, L, u, Z and X stand for is as fixture TextDateFieldLetters shows on the JVM.
     */
    private static DateFormat.Field attributeOf(char letter) {
        return switch (letter) {
            case 'G' -> DateFormat.Field.ERA;
            case 'y', 'Y' -> DateFormat.Field.YEAR;
            case 'M', 'L' -> DateFormat.Field.MONTH;
            case 'w' -> DateFormat.Field.WEEK_OF_YEAR;
            case 'W' -> DateFormat.Field.WEEK_OF_MONTH;
            case 'D' -> DateFormat.Field.DAY_OF_YEAR;
            case 'd' -> DateFormat.Field.DAY_OF_MONTH;
            case 'F' -> DateFormat.Field.DAY_OF_WEEK_IN_MONTH;
            case 'E', 'u' -> DateFormat.Field.DAY_OF_WEEK;
            case 'a' -> DateFormat.Field.AM_PM;
            case 'H' -> DateFormat.Field.HOUR_OF_DAY0;
            case 'k' -> DateFormat.Field.HOUR_OF_DAY1;
            case 'K' -> DateFormat.Field.HOUR0;
            case 'h' -> DateFormat.Field.HOUR1;
            case 'm' -> DateFormat.Field.MINUTE;
            case 's' -> DateFormat.Field.SECOND;
            case 'S' -> DateFormat.Field.MILLISECOND;
            case 'z', 'Z', 'X' -> DateFormat.Field.TIME_ZONE;
            default -> null;
        };
    }

    /** The field constant of {@code DateFormat} for the pattern letter {@code letter}. */
    private static int fieldOf(char letter) {
        return switch (letter) {
            case 'G' -> ERA_FIELD;
            case 'y', 'Y' -> YEAR_FIELD;
            case 'M', 'L' -> MONTH_FIELD;
            case 'w' -> WEEK_OF_YEAR_FIELD;
            case 'W' -> WEEK_OF_MONTH_FIELD;
            case 'D' -> DAY_OF_YEAR_FIELD;
            case 'd' -> DATE_FIELD;
            case 'F' -> DAY_OF_WEEK_IN_MONTH_FIELD;
            case 'E', 'u' -> DAY_OF_WEEK_FIELD;
            case 'a' -> AM_PM_FIELD;
            case 'H' -> HOUR_OF_DAY0_FIELD;
            case 'k' -> HOUR_OF_DAY1_FIELD;
            case 'K' -> HOUR0_FIELD;
            case 'h' -> HOUR1_FIELD;
            case 'm' -> MINUTE_FIELD;
            case 's' -> SECOND_FIELD;
            case 'S' -> MILLISECOND_FIELD;
            case 'z', 'Z', 'X' -> TIMEZONE_FIELD;
            default -> throw new IllegalStateException("not a pattern letter: " + letter);
        };
    }

    // --- Formatting ---

    @Override
    public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition pos) {
        // By probe, the position is zeroed first, so a field the text lacks leaves 0-0 (fixture FieldPositions).
        pos.clear();
        calendar.setTime(date);
        boolean found = false;
        for (Element e : elements) {
            int begin = toAppendTo.length();
            if (e.letter == 0) {
                toAppendTo.append(e.text);
                continue;
            }
            formatField(e.letter, e.count, toAppendTo);
            boolean match = pos.getFieldAttribute() != null
                ? pos.getFieldAttribute() == attributeOf(e.letter) : pos.getField() == fieldOf(e.letter);
            if (match && !found) {
                pos.setBeginIndex(begin);
                pos.setEndIndex(toAppendTo.length());
                found = true;
            }
        }
        return toAppendTo;
    }

    private void formatField(char letter, int count, StringBuffer out) {
        Calendar c = calendar;
        switch (letter) {
            case 'G' -> {
                requireText(eraFormatItem());
                // A null name writes nothing, here and below (fixture FormatNulls).
                out.append(Objects.toString(symbols.eras[c.get(Calendar.ERA)], ""));
            }
            case 'y' -> year(c.get(Calendar.YEAR), count, out);
            case 'Y' -> year(c.isWeekDateSupported() ? c.getWeekYear() : c.get(Calendar.YEAR), count, out);
            case 'M', 'L' -> {
                int month = c.get(Calendar.MONTH);
                String name = null;
                if (count >= 4) {
                    symbols.requireValue(fullMonthItem(letter), month + 1);
                    name = symbols.months[month];
                } else if (count == 3) {
                    requireText(LocaleSupport.DateTimeItem.MONTH_SHORT);
                    name = symbols.shortMonths[month];
                }
                // A null month name leaves the number (fixture FormatNulls).
                if (name != null) {
                    out.append(name);
                } else {
                    number(month + 1, count, out);
                }
            }
            case 'E' -> {
                int day = c.get(Calendar.DAY_OF_WEEK);
                requireText(count >= 4 ? fullDayItem() : LocaleSupport.DateTimeItem.DAY_SHORT);
                out.append(Objects.toString(count >= 4 ? symbols.weekdays[day] : symbols.shortWeekdays[day], ""));
            }
            case 'u' -> {
                int day = c.get(Calendar.DAY_OF_WEEK);
                number(day == Calendar.SUNDAY ? 7 : day - 1, count, out);
            }
            case 'a' -> {
                requireText(LocaleSupport.DateTimeItem.AM_PM);
                out.append(Objects.toString(symbols.ampms[c.get(Calendar.AM_PM)], ""));
            }
            case 'k' -> {
                int hour = c.get(Calendar.HOUR_OF_DAY);
                number(hour == 0 ? 24 : hour, count, out);
            }
            case 'h' -> {
                int hour = c.get(Calendar.HOUR);
                number(hour == 0 ? 12 : hour, count, out);
            }
            case 'z' -> {
                symbols.requireZoneNames(locale);
                boolean daylight = c.get(Calendar.DST_OFFSET) != 0;
                String[][] rows = symbols.zoneStrings;
                if (rows != null) {
                    String[] row = row(rows, c.getTimeZone().getID());
                    if (row != null) {
                        String name = row[(daylight ? 3 : 1) + (count >= 4 ? 0 : 1)];
                        requireCallerZoneName(name);
                        out.append(name);
                    } else {
                        appendGmtOffset(c, out);
                    }
                } else if (symbols.usesRootZoneNames()) {
                    String name = ZoneTextNames.rootOrNull(c.getTimeZone().getID(),
                            (daylight ? 2 : 0) + (count >= 4 ? 0 : 1));
                    if (name != null) {
                        out.append(name);
                    } else {
                        appendGmtOffset(c, out);
                    }
                } else {
                    out.append(c.getTimeZone().getDisplayName(daylight, count >= 4 ? TimeZone.LONG : TimeZone.SHORT,
                            symbols.zoneNameLocale()));
                }
            }
            case 'Z' -> {
                int minutes = (c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET)) / 60_000;
                out.append(minutes < 0 ? '-' : '+');
                number(Math.abs(minutes) / 60, 2, out);
                number(Math.abs(minutes) % 60, 2, out);
            }
            case 'X' -> {
                // The sign is that of the whole minutes, so under a minute it is "+" (ZoneSignLimits).
                int offset = c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET);
                if (offset == 0) {
                    out.append('Z');
                    return;
                }
                int minutes = offset / 60_000;
                out.append(minutes < 0 ? '-' : '+');
                number(Math.abs(minutes) / 60, 2, out);
                if (count >= 2) {
                    if (count == 3) {
                        out.append(':');
                    }
                    number(Math.abs(minutes) % 60, 2, out);
                }
            }
            default -> number(c.get(calendarField(letter)), count, out);
        }
    }

    /** The calendar field a plain numeric letter shows. */
    private static int calendarField(char letter) {
        return switch (letter) {
            case 'd' -> Calendar.DAY_OF_MONTH;
            case 'D' -> Calendar.DAY_OF_YEAR;
            case 'F' -> Calendar.DAY_OF_WEEK_IN_MONTH;
            case 'w' -> Calendar.WEEK_OF_YEAR;
            case 'W' -> Calendar.WEEK_OF_MONTH;
            case 'H' -> Calendar.HOUR_OF_DAY;
            case 'K' -> Calendar.HOUR;
            case 'm' -> Calendar.MINUTE;
            case 's' -> Calendar.SECOND;
            case 'S' -> Calendar.MILLISECOND;
            default -> throw new IllegalStateException("not a numeric letter: " + letter);
        };
    }

    /** A year: two letters keep the last two digits and the sign, any other count pads. */
    private static void year(int year, int count, StringBuffer out) {
        if (count == 2) {
            if (year < 0) {
                out.append('-');
            }
            number(Math.abs(year) % 100, 2, out);
        } else {
            number(year, count, out);
        }
    }

    /**
     * {@code GMT}, a sign, hours and minutes, and seconds when there are any. The sign is that of
     * the whole seconds, and each part takes two characters, digits or not (ZoneSignLimits).
     */
    private static void appendGmtOffset(Calendar c, StringBuffer out) {
        int millis = c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET);
        int seconds = Math.abs(millis / 1000);
        out.append("GMT").append(millis / 1000 < 0 ? '-' : '+');
        twoCharacters(seconds / 3600, out);
        twoCharacters(seconds / 60 % 60, out.append(':'));
        if (seconds % 60 != 0) {
            twoCharacters(seconds % 60, out.append(':'));
        }
    }

    private static void twoCharacters(int value, StringBuffer out) {
        out.append((char) ('0' + value / 10)).append((char) ('0' + value % 10));
    }

    /** A number with its sign first and its digits padded with zeros to {@code width}. */
    private static void number(int value, int width, StringBuffer out) {
        String digits = Long.toString(Math.abs((long) value));
        if (value < 0) {
            out.append('-');
        }
        for (int i = digits.length(); i < width; i++) {
            out.append('0');
        }
        out.append(digits);
    }

    // --- Parsing ---

    /** A parse step's outcome: the next index, or the error index encoded as {@code -1 - index}. */
    private static int fail(int index) {
        return -1 - index;
    }

    @Override
    public Date parse(String text, ParsePosition pos) {
        int start = pos.getIndex();
        int at = start;
        ParseState state = new ParseState();
        for (Element e : elements) {
            at = e.letter == 0 ? matchLiteral(text, at, e.text, calendar.isLenient()) : parseField(text, at, e, state);
            if (at < 0) {
                pos.setErrorIndex(-1 - at);
                return null;
            }
        }
        Date date;
        try {
            state.applyTo(calendar);
            if (state.weekYear != null) {
                calendar.setWeekDate(state.weekYear, state.weekOfYear != null ? state.weekOfYear : 1,
                        state.dayOfWeek != null ? state.dayOfWeek : calendar.getFirstDayOfWeek());
            }
            date = calendar.getTime();
            if (state.ambiguousYear != null && date.before(defaultCenturyStart)) {
                calendar.set(Calendar.YEAR, state.ambiguousYear + 100);
                date = calendar.getTime();
            }
        } catch (IllegalArgumentException e) {
            pos.setErrorIndex(at);
            return null;
        }
        pos.setIndex(at);
        return date;
    }

    /** What parsing has read. The calendar gets it once every field is read, so a failed parse leaves its fields alone. */
    private static final class ParseState {
        Integer ambiguousYear;
        Integer weekYear;
        Integer weekOfYear;
        Integer dayOfWeek;

        /** The calendar fields read so far, each followed by its value. */
        private int[] fields = new int[16];
        private int length;

        void set(int field, int value) {
            if (length == fields.length) {
                fields = Arrays.copyOf(fields, 2 * length);
            }
            fields[length++] = field;
            fields[length++] = value;
        }

        void remove(int field) {
            int kept = 0;
            for (int i = 0; i < length; i += 2) {
                if (fields[i] != field) {
                    fields[kept++] = fields[i];
                    fields[kept++] = fields[i + 1];
                }
            }
            length = kept;
        }

        void applyTo(Calendar calendar) {
            calendar.clear();
            for (int i = 0; i < length; i += 2) {
                calendar.set(fields[i], fields[i + 1]);
            }
        }
    }

    /** Matches literal text exactly, except that when lenient any space separator matches any other. */
    private static int matchLiteral(String text, int at, String literal, boolean lenient) {
        for (int i = 0; i < literal.length(); i++, at++) {
            if (at >= text.length()) {
                return fail(at);
            }
            char want = literal.charAt(i);
            char got = text.charAt(at);
            if (want != got && !(lenient && isSpaceSeparator(want) && isSpaceSeparator(got))) {
                return fail(at);
            }
        }
        return at;
    }

    private static boolean isSpaceSeparator(char c) {
        return Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    private static int skipBlanks(String text, int at) {
        while (at < text.length() && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return at;
    }

    /** Reads one field. A failure is at the first character after the blanks, or at the blanks when nothing follows. */
    private int parseField(String text, int start, Element e, ParseState state) {
        char letter = e.letter;
        if (skipBlanks(text, start) >= text.length()) {
            return fail(start);
        }
        if (letter == 'z') {
            symbols.requireZoneNames(locale);
            return parseGeneralZone(text, start, state);
        }
        if (letter == 'Z') {
            return parseGeneralZone(text, start, state);
        }
        if (letter == 'X') {
            return parseIsoZone(text, start, e.count, state);
        }
        if (!e.numeric()) {
            return parseText(text, start, letter, e.count, state);
        }

        int at = skipBlanks(text, start);
        int end = e.abutted ? start + e.count : text.length();
        if (end > text.length()) {
            return fail(at);
        }
        at = Math.min(at, end);
        boolean negative = at < end && text.charAt(at) == '-';
        int digitsStart = negative ? at + 1 : at;
        int i = digitsStart;
        long value = 0;
        while (i < end && Character.digit(text.charAt(i), 10) >= 0) {
            value = value * 10 + Character.digit(text.charAt(i), 10);
            i++;
        }
        if (i == digitsStart) {
            return fail(at);
        }
        int v = (int) (negative ? -value : value);
        Calendar c = calendar;
        switch (letter) {
            case 'y', 'Y' -> {
                if (e.count <= 2 && !negative && i - digitsStart == 2) {
                    int century = defaultCenturyStartYear / 100 * 100;
                    v += century + (v < defaultCenturyStartYear % 100 ? 100 : 0);
                    if (v == defaultCenturyStartYear) {
                        state.ambiguousYear = v;
                    }
                }
                if (letter == 'Y' && c.isWeekDateSupported()) {
                    state.weekYear = v;
                } else {
                    state.set(Calendar.YEAR, v);
                }
            }
            case 'M', 'L' -> state.set(Calendar.MONTH, v - 1);
            case 'u' -> {
                int day = v >= 1 && v <= 7 ? (v == 7 ? Calendar.SUNDAY : v + 1) : v;
                state.set(Calendar.DAY_OF_WEEK, day);
                state.dayOfWeek = day;
            }
            case 'k' -> {
                if (!c.isLenient() && (v < 1 || v > 24)) {
                    return fail(i);
                }
                state.set(Calendar.HOUR_OF_DAY, v == 24 ? 0 : v);
            }
            case 'h' -> {
                if (!c.isLenient() && (v < 1 || v > 12)) {
                    return fail(i);
                }
                state.set(Calendar.HOUR, v == 12 ? 0 : v);
            }
            case 'w' -> {
                state.set(Calendar.WEEK_OF_YEAR, v);
                state.weekOfYear = v;
            }
            default -> state.set(calendarField(letter), v);
        }
        return i;
    }

    /** A text field: the longest name, ignoring case, among the field's long and short names. */
    private int parseText(String text, int start, char letter, int count, ParseState state) {
        int at = skipBlanks(text, start);
        if (at != start) {
            return fail(at);
        }
        if ((letter == 'M' || letter == 'L') && count >= 3 && !symbolsGiven
                && locale.getLanguage().isEmpty() && !symbols.hasData(fullMonthItem(letter))) {
            String[] full = new DateFormatSymbols(Locale.US).months;
            for (int month = 0; month < 12; month++) {
                if (full[month].length() > symbols.shortMonths[month].length()
                        && text.regionMatches(true, start, full[month], 0, full[month].length())) {
                    throw LocaleSupport.missing("Date-time text for locale " + locale
                            + " needs locale data, which is not in this build yet", locale);
                }
            }
        }
        String[][] lists = switch (letter) {
            case 'G' -> hasText(eraParseItem()) || symbols.hasValue(eraParseItem(), 0)
                    || symbols.hasValue(eraParseItem(), 1)
                    ? symbolsGiven || DateFormatSymbols.isRoot(locale)
                            ? new String[][] {symbols.eras} : new String[][] {symbols.eras, LONG_ERAS}
                    : new String[0][];
            case 'M', 'L' -> hasText(fullMonthItem(letter))
                    ? new String[][] {symbols.months, symbols.shortMonths} : new String[][] {symbols.shortMonths};
            case 'E' -> hasText(fullDayItem())
                    ? new String[][] {symbols.weekdays, symbols.shortWeekdays} : new String[][] {symbols.shortWeekdays};
            default -> hasText(LocaleSupport.DateTimeItem.AM_PM)
                    ? new String[][] {symbols.ampms} : new String[0][];
        };
        if (lists.length == 0) {
            requireText(letter == 'G' ? eraParseItem() : LocaleSupport.DateTimeItem.AM_PM);
        }
        int best = -1;
        int bestLength = 0;
        for (String[] names : lists) {
            for (int i = 0; i < names.length; i++) {
                if (letter == 'G' && !symbols.hasValue(eraParseItem(), i)) {
                    continue;
                }
                String name = names[i];
                if (name != null && name.length() > bestLength
                        && text.regionMatches(true, start, name, 0, name.length())) {
                    best = i;
                    bestLength = name.length();
                }
            }
        }
        if (best < 0) {
            if (letter == 'G') {
                requireText(eraParseItem());
            }
            return fail(start);
        }
        int field = switch (letter) {
            case 'G' -> Calendar.ERA;
            case 'M', 'L' -> Calendar.MONTH;
            case 'E' -> Calendar.DAY_OF_WEEK;
            default -> Calendar.AM_PM;
        };
        state.set(field, best);
        if (field == Calendar.DAY_OF_WEEK) {
            state.dayOfWeek = best;
        }
        return start + bestLength;
    }

    private boolean hasText(LocaleSupport.DateTimeItem item) {
        return symbols.hasData(item);
    }

    private LocaleSupport.DateTimeItem fullMonthItem(char letter) {
        if (symbolsGiven) {
            return LocaleSupport.DateTimeItem.SYMBOLS_MONTH_FULL;
        }
        if (letter == 'M' && locale.getLanguage().isEmpty() && !locale.getScript().isEmpty()) {
            // Another pattern field selects the root script's shared format form.
            int fields = 0;
            for (Element element : elements) {
                if (element.letter != 0 && ++fields > 1) {
                    return LocaleSupport.DateTimeItem.MONTH_SHORT;
                }
            }
        }
        return LocaleSupport.DateTimeItem.LEGACY_MONTH_FULL;
    }

    private LocaleSupport.DateTimeItem fullDayItem() {
        return symbolsGiven ? LocaleSupport.DateTimeItem.SYMBOLS_DAY_FULL
                : LocaleSupport.DateTimeItem.LEGACY_DAY_FULL;
    }

    private LocaleSupport.DateTimeItem eraFormatItem() {
        return symbolsGiven ? LocaleSupport.DateTimeItem.SYMBOLS_ERA_SHORT
                : LocaleSupport.DateTimeItem.ERA_SHORT;
    }

    private LocaleSupport.DateTimeItem eraParseItem() {
        return symbolsGiven ? LocaleSupport.DateTimeItem.SYMBOLS_ERA_SHORT
                : LocaleSupport.DateTimeItem.LEGACY_ERA_PARSE;
    }

    private void requireText(LocaleSupport.DateTimeItem item) {
        symbols.requireData(item);
    }

    /**
     * A general or RFC 822 zone ({@code z} and {@code Z} parse the same): {@code GMT} with an
     * optional offset, a signed four-digit offset, or a zone name. A name sets the formatter's
     * zone, and is looked up in the formatter's zone, the default zone, then the JDK's table order.
     */
    private int parseGeneralZone(String text, int start, ParseState state) {
        // "GMT" starts the GMT form only where the field starts. After blanks it is a zone name,
        // which sets the zone (LibZoneParseProbe, "  GMT+1:00"). A sign may follow blanks.
        if (text.regionMatches(true, start, "GMT", 0, 3)) {
            return parseGmtZone(text, start + 3, state);
        }
        int at = skipBlanks(text, start);
        char c = text.charAt(at);
        if (c == '+' || c == '-') {
            return parseOffset(text, at, true, false, state);
        }
        return parseZoneName(text, at, state);
    }

    /**
     * What follows {@code GMT}: {@code Sign Hours : Minutes} as the class documentation gives it.
     * Without a sign it is offset zero, and the text after it is left (LibZoneParseProbe, "GMTx").
     */
    private static int parseGmtZone(String text, int at, ParseState state) {
        if (at >= text.length() || text.charAt(at) != '+' && text.charAt(at) != '-') {
            setOffset(0, state);
            return at;
        }
        int sign = text.charAt(at) == '-' ? -1 : 1;
        int i = at + 1;
        if (i >= text.length() || !isDigit(text.charAt(i))) {
            return fail(i);
        }
        int hours = digit(text, i++);
        if (i < text.length() && isDigit(text.charAt(i))) {
            hours = 10 * hours + digit(text, i);
            // The error index is the digit that leaves the range (LibZoneParseProbe, "GMT+24:00").
            if (hours > 23) {
                return fail(i);
            }
            i++;
        }
        if (i >= text.length() || text.charAt(i) != ':') {
            return fail(i);
        }
        int minutes = twoDigits(text, i + 1, 59);
        if (minutes < 0) {
            return minutes;
        }
        setOffset(sign * (hours * 60 + minutes) * 60_000, state);
        return i + 3;
    }

    /**
     * A zone name, ignoring case. The row of the format's zone is searched first, then the default
     * zone's, then every row in order. In a row the long and short standard names and the long and
     * short daylight names are tried in that order, and the first that fits is taken, even if a
     * later one is longer (LibZoneParseProbe, "dup", "across", "prefix").
     */
    private int parseZoneName(String text, int at, ParseState state) {
        symbols.requireZoneNames(locale);
        String[][] rows = symbols.zoneStrings;
        if (rows == null) {
            if (symbols.usesRootZoneNames()) {
                throw new UnsupportedOperationException("time zone names for the root locale");
            }
            rows = ZoneStrings.rows();
        }
        TimeZone current = calendar.getTimeZone();
        String[] own = row(rows, current.getID());
        String[] ofDefault = row(rows, TimeZone.getDefault().getID());
        // The two preferred rows come before index 0.
        for (int i = -2; i < rows.length; i++) {
            String[] row = i == -2 ? own : i == -1 ? ofDefault : rows[i];
            if (row == null) {
                continue;
            }
            for (int column = 1; column <= 4; column++) {
                String name = row[column];
                requireCallerZoneName(name);
                if (!text.regionMatches(true, at, name, 0, name.length())) {
                    continue;
                }
                boolean daylight = column > 2;
                // The name of the same length style for the other half of the year.
                String counterpart = row[daylight ? column - 2 : column + 2];
                requireCallerZoneName(counterpart);
                // The calendar gets the zone at once, even if the parse fails later, and keeps its
                // own object when that equals the named zone (LibZoneDetailProbe, "object").
                TimeZone named = TimeZone.getTimeZone(row[0]);
                if (!named.equals(current)) {
                    calendar.setTimeZone(named);
                }
                // A name used for both halves says nothing about the offset.
                if (!name.equalsIgnoreCase(counterpart)) {
                    applySeason(daylight, named.getDSTSavings(), state);
                }
                return at + name.length();
            }
        }
        return fail(at);
    }

    /**
     * A standard or daylight name replaces an offset read before it: the zone's offset at the date
     * applies, without saving or with the zone's. A daylight name of a zone that has no saving now
     * changes nothing (LibZoneParseProbe, "Z z"; LibZoneDetailProbe, "history").
     */
    private static void applySeason(boolean daylight, int zoneSaving, ParseState state) {
        if (daylight && zoneSaving == 0) {
            return;
        }
        state.remove(Calendar.ZONE_OFFSET);
        state.set(Calendar.DST_OFFSET, daylight ? zoneSaving : 0);
    }

    private static void requireCallerZoneName(String name) {
        if (name == null || name.isEmpty()) {
            throw new UnsupportedOperationException("a caller's time zone name is empty or null");
        }
    }

    private static String[] row(String[][] rows, String id) {
        for (String[] row : rows) {
            if (id.equals(row[0])) {
                return row;
            }
        }
        return null;
    }

    /** An ISO 8601 zone: {@code Z}, or a sign and hours, then minutes for XX, or a colon and minutes for XXX. */
    private static int parseIsoZone(String text, int start, int count, ParseState state) {
        int at = skipBlanks(text, start);
        char c = text.charAt(at);
        if (c == 'Z') {
            setOffset(0, state);
            return at + 1;
        }
        if (c != '+' && c != '-') {
            return fail(at + 1);
        }
        return parseOffset(text, at, count >= 2, count == 3, state);
    }

    /** A sign and two-digit hours at {@code at}, then two-digit minutes when {@code minutes}. */
    private static int parseOffset(String text, int at, boolean minutes, boolean colon, ParseState state) {
        int sign = text.charAt(at) == '-' ? -1 : 1;
        int hours = twoDigits(text, at + 1, 23);
        if (hours < 0) {
            return hours;
        }
        at += 3;
        int mins = 0;
        if (minutes) {
            if (colon) {
                if (at >= text.length() || text.charAt(at) != ':') {
                    return fail(at);
                }
                at++;
            }
            mins = twoDigits(text, at, 59);
            if (mins < 0) {
                return mins;
            }
            at += 2;
        }
        setOffset(sign * (hours * 60 + mins) * 60_000, state);
        return at;
    }

    /** Two digits at {@code at} as a number up to {@code max}, or a failure at the bad digit. */
    private static int twoDigits(String text, int at, int max) {
        for (int i = at; i < at + 2; i++) {
            if (i >= text.length() || !isDigit(text.charAt(i))) {
                return fail(i);
            }
        }
        int value = digit(text, at) * 10 + digit(text, at + 1);
        return value > max ? fail(at + 1) : value;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int digit(String text, int at) {
        return text.charAt(at) - '0';
    }

    private static void setOffset(int zoneOffset, ParseState state) {
        state.set(Calendar.ZONE_OFFSET, zoneOffset);
        state.set(Calendar.DST_OFFSET, 0);
    }
}
