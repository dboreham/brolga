import java.text.ParsePosition;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

// Every offset style, followed by every kind of element, printed and read back, strict and lenient;
// then what each parser reads from texts that are not its own output.
public class TimeOffsetPatterns {
    static final String[] PATTERNS = {
        "+HH", "+HHmm", "+HH:mm", "+HHMM", "+HH:MM", "+HHMMss", "+HH:MM:ss", "+HHMMSS", "+HH:MM:SS", "+HHmmss",
        "+HH:mm:ss", "+H", "+Hmm", "+H:mm", "+HMM", "+H:MM", "+HMMss", "+H:MM:ss", "+HMMSS", "+H:MM:SS",
        "+Hmmss", "+H:mm:ss",
    };

    record Style(String name, Consumer<DateTimeFormatterBuilder> append) {
    }

    static List<Style> styles() {
        List<Style> all = new ArrayList<>();
        for (String letters : new String[] {"O", "OOOO", "X", "XX", "XXX", "XXXX", "XXXXX", "x", "xx", "xxx",
                "xxxx", "xxxxx", "Z", "ZZ", "ZZZ", "ZZZZ", "ZZZZZ"}) {
            all.add(new Style(letters, b -> b.appendPattern(letters)));
        }
        for (String pattern : PATTERNS) {
            all.add(new Style(pattern, b -> b.appendOffset(pattern, "Z")));
        }
        all.add(new Style("id", b -> b.appendOffsetId()));
        all.add(new Style("short", b -> b.appendLocalizedOffset(TextStyle.SHORT)));
        all.add(new Style("full", b -> b.appendLocalizedOffset(TextStyle.FULL)));
        return all;
    }

    static List<Style> followers() {
        List<Style> all = new ArrayList<>();
        all.add(new Style("end", b -> { }));
        for (String literal : new String[] {":", "+", "-", "1", "77", ":30", "x", "Z", " ", ".", ": "}) {
            all.add(new Style("'" + literal + "'", b -> b.appendLiteral(literal)));
        }
        all.add(new Style("number", b -> b.appendValue(ChronoField.SECOND_OF_MINUTE, 2)));
        all.add(new Style(":number", b -> b.appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)));
        all.add(new Style("text", b -> b.appendText(ChronoField.AMPM_OF_DAY)));
        all.add(new Style("[:number]", b -> b.optionalStart().appendLiteral(':')
                .appendValue(ChronoField.SECOND_OF_MINUTE, 2).optionalEnd()));
        all.add(new Style("[x]y", b -> b.optionalStart().appendLiteral('x').optionalEnd().appendLiteral('y')));
        all.add(new Style("offset", b -> b.appendOffset("+HH:mm", "Z")));
        all.add(new Style("[offset]", b -> b.optionalStart().appendOffset("+HHMM", "+0000").optionalEnd()));
        return all;
    }

    static final int[] OFFSETS = {0, 1, -1, 59, -59, 60, -60, 1800, -1800, 3600, -3600, 20700, -20730, 36000,
        -43200, 45296, 64800, -64800};

    static String read(DateTimeFormatter formatter, String text) {
        ParsePosition position = new ParsePosition(0);
        try {
            TemporalAccessor parsed = formatter.parseUnresolved(text, position);
            if (position.getErrorIndex() >= 0) {
                return "E" + position.getErrorIndex();
            }
            return position.getIndex() + (parsed.isSupported(ChronoField.OFFSET_SECONDS)
                    ? "=" + parsed.getLong(ChronoField.OFFSET_SECONDS) : "");
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + "(" + e.getMessage() + ")";
        }
    }

    static DateTimeFormatter build(boolean lenient, Style style, Style follower) {
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
        if (lenient) {
            builder.parseLenient();
        }
        style.append().accept(builder);
        follower.append().accept(builder);
        return builder.toFormatter(Locale.US);
    }

    static void roundTrips() {
        for (Style style : styles()) {
            for (Style follower : followers()) {
                for (boolean lenient : new boolean[] {false, true}) {
                    DateTimeFormatter formatter = build(lenient, style, follower);
                    StringBuilder line = new StringBuilder(style.name() + " " + follower.name() + (lenient ? " L" : " S"));
                    for (int seconds : OFFSETS) {
                        String text = formatter.format(OffsetTime.of(1, 2, 3, 0, ZoneOffset.ofTotalSeconds(seconds)));
                        line.append(' ').append(text).append('>').append(read(formatter, text));
                    }
                    System.out.println(line);
                }
            }
        }
    }

    static final String[] TEXTS = {
        "", "+", "-", "+1", "+12", "+123", "+1234", "+12345", "+123456", "+1234567", "+1:", "+1:2", "+1:23",
        "+1:23:45", "+12:", "+12:3", "+12:34", "+12:34:", "+12:34:5", "+12:34:56", "+12:34:x5", "+12:3456",
        "+1234:56", "+12:60", "+12:34:60", "+160", "+1260", "+123460", "+12360", "+18", "+19", "+23", "+24",
        "+59", "+60", "+99", "+2400", "+24:00", "+9:00", "-00", "-0000", "+00:00", "+00:00:00", "Z", "z", "12",
        "+x", "+1x", "+12x", "+12:x", "+12:x5", "+12:3x", "+12:34x", "+12:34:5x", "+123x", "-12:34:56",
    };

    static void texts() {
        List<Style> parsers = new ArrayList<>();
        for (String pattern : PATTERNS) {
            parsers.add(new Style(pattern, b -> b.appendOffset(pattern, "Z")));
        }
        parsers.add(new Style("short", b -> b.appendLocalizedOffset(TextStyle.SHORT)));
        parsers.add(new Style("full", b -> b.appendLocalizedOffset(TextStyle.FULL)));
        for (Style style : parsers) {
            for (boolean lenient : new boolean[] {false, true}) {
                DateTimeFormatter formatter = build(lenient, style, new Style("end", b -> { }));
                String gmt = style.name().startsWith("+") ? "" : "GMT";
                StringBuilder line = new StringBuilder("texts " + style.name() + (lenient ? " L" : " S"));
                for (String text : TEXTS) {
                    line.append(' ').append(text).append('>').append(read(formatter, gmt + text));
                }
                System.out.println(line);
            }
        }
        for (String text : new String[] {"", "G", "GM", "GMT", "gmt+1", "UTC+1", "GMT +1", "GMTx"}) {
            for (TextStyle style : new TextStyle[] {TextStyle.SHORT, TextStyle.FULL}) {
                DateTimeFormatter strict = new DateTimeFormatterBuilder().appendLocalizedOffset(style).toFormatter(Locale.US);
                DateTimeFormatter folded = new DateTimeFormatterBuilder().parseCaseInsensitive().appendLiteral("ab")
                        .appendLocalizedOffset(style).toFormatter(Locale.US);
                System.out.println("prefix " + style + " <" + text + "> " + read(strict, text) + " " + read(folded, "AB" + text));
            }
        }
    }

    static void noOffsetTexts() {
        String[] texts = {"", "Z", "z", "+", "-", "+00", "+0030", "+00:30", "+00:00", "+05", "-05", "+0500", "gmt",
            "GMT", "0", "+x", "+25", "+2500", "x"};
        for (String none : new String[] {"", "Z", "+00", "+00:00", "+", "-", "GMT", "0"}) {
            for (String pattern : new String[] {"+HH", "+HHMM", "+HH:mm"}) {
                DateTimeFormatter exact = new DateTimeFormatterBuilder().appendOffset(pattern, none).toFormatter();
                DateTimeFormatter folded = new DateTimeFormatterBuilder().parseCaseInsensitive()
                        .appendOffset(pattern, none).toFormatter();
                StringBuilder line = new StringBuilder("none '" + none + "' " + pattern + " " + exact);
                for (String text : texts) {
                    line.append(' ').append(text).append('>').append(read(exact, text)).append('/').append(read(folded, text));
                }
                System.out.println(line);
            }
        }
    }

    static void others() {
        DateTimeFormatter[] predefined = {DateTimeFormatter.ISO_OFFSET_DATE_TIME, DateTimeFormatter.ISO_ZONED_DATE_TIME,
            DateTimeFormatter.ISO_DATE_TIME, DateTimeFormatter.ISO_INSTANT, DateTimeFormatter.RFC_1123_DATE_TIME};
        for (String offset : new String[] {"Z", "GMT", "+05", "+0530", "+05:30", "+053045", "+05:30:45", "+5", "+24:00", "+05:3"}) {
            StringBuilder line = new StringBuilder("predefined " + offset);
            for (int i = 0; i < predefined.length; i++) {
                String head = i == 4 ? "Tue, 3 Jun 2008 11:05:30 " : "2011-12-03T10:15:30";
                line.append(' ').append(read(predefined[i], head + offset));
            }
            System.out.println(line);
        }
        System.out.println(OffsetDateTime.parse("2011-12-03T10:15:30+05"));
        for (boolean lenient : new boolean[] {false, true}) {
            DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
            if (lenient) {
                builder.parseLenient();
            }
            DateTimeFormatter zones = builder.appendZoneId().toFormatter();
            for (String text : new String[] {"Z", "+0530", "+5", "+05", "+05:30", "+05:3", "GMT+0530", "GMT+5",
                    "UTC+05:30:1", "UT-1", "+24", "+99", "GMT+24", "GMT+", "+05x", "+"}) {
                ParsePosition position = new ParsePosition(0);
                try {
                    TemporalAccessor parsed = zones.parseUnresolved(text, position);
                    System.out.println("zone " + lenient + " " + text + " " + (position.getErrorIndex() >= 0
                            ? "E" + position.getErrorIndex()
                            : position.getIndex() + " " + parsed.query(java.time.temporal.TemporalQueries.zoneId())));
                } catch (RuntimeException e) {
                    System.out.println("zone " + lenient + " " + text + " " + e.getClass().getSimpleName());
                }
            }
        }
        try {
            new DateTimeFormatterBuilder().appendOffset("+HH:mmss", "Z");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        roundTrips();
        texts();
        noOffsetTexts();
        others();
    }
}
