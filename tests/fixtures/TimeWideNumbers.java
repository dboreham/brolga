import java.text.ParsePosition;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.Locale;

/** Numbers whose minimum or reduced width is ten digits or more. */
public class TimeWideNumbers {
    public static void main(String[] args) {
        int[] years = {0, 7, 45, 812, 2024, 12345, 123456, 1234567, 12345678, 999999999};
        for (String letter : new String[] {"u", "y", "Y"}) {
            for (int count : new int[] {9, 10, 11, 18, 19, 20}) {
                String name = letter + "*" + count;
                try {
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern(letter.repeat(count), Locale.ROOT);
                    System.out.println(name + " " + formatter);
                    for (int sign : new int[] {1, -1}) {
                        StringBuilder out = new StringBuilder(name);
                        for (int year : years) {
                            // mid-year, so that the week year is the year
                            out.append(' ').append(attempt(formatter, LocalDate.of(sign * year, 6, 15)));
                        }
                        System.out.println(out);
                    }
                    String digits = "0".repeat(Math.max(count - 4, 0)) + "2024";
                    System.out.println(name + parsed(formatter, digits) + parsed(formatter, "+" + digits)
                            + parsed(formatter, "-" + digits));
                } catch (IllegalArgumentException e) {
                    System.out.println(name + " " + e.getMessage());
                }
            }
        }

        // values on both sides of the minimum width
        for (int width : new int[] {9, 10, 11, 14, 17, 18, 19}) {
            DateTimeFormatter formatter = new DateTimeFormatterBuilder()
                    .appendValue(ChronoField.INSTANT_SECONDS, width, 19, SignStyle.EXCEEDS_PAD)
                    .toFormatter(Locale.ROOT);
            long limit = 1;
            for (int i = 0; i < Math.min(width, 18); i++) {
                limit *= 10;
            }
            StringBuilder out = new StringBuilder("seconds " + width);
            for (long value : new long[] {5, limit - 1, limit, Long.MAX_VALUE, -5, -limit, Long.MIN_VALUE}) {
                out.append(' ').append(attempt(formatter, seconds(value)));
            }
            System.out.println(out);
        }

        // reduced values; an int base is refused when base + 10^maxWidth is no int
        for (int[] widths : new int[][] {{9, 9}, {10, 10}, {2, 10}}) {
            String name = "reduced " + widths[0] + " to " + widths[1];
            for (int base : new int[] {0, 2000, -2000, 999999999, 1147483647, 1147483648}) {
                try {
                    DateTimeFormatter formatter = new DateTimeFormatterBuilder()
                            .appendValueReduced(ChronoField.INSTANT_SECONDS, widths[0], widths[1], base)
                            .toFormatter(Locale.ROOT);
                    System.out.println(name + " " + base + " " + attempt(formatter, seconds(base + 5L)));
                } catch (RuntimeException e) {
                    System.out.println(name + " " + base + " " + e.getClass().getSimpleName() + " " + e.getMessage());
                }
            }
            // a base date is not checked
            reduced(name + " from 2000", new DateTimeFormatterBuilder()
                    .appendValueReduced(ChronoField.YEAR, widths[0], widths[1], LocalDate.of(2000, 1, 1))
                    .toFormatter(Locale.ROOT));
        }
    }

    static void reduced(String name, DateTimeFormatter formatter) {
        StringBuilder out = new StringBuilder(name);
        for (int year : new int[] {7, 1999, 2024, 999999999, -45}) {
            out.append(' ').append(attempt(formatter, LocalDate.of(year, 6, 15)));
        }
        out.append(parsed(formatter, "07")).append(parsed(formatter, "000002024"))
                .append(parsed(formatter, "0000002024")).append(parsed(formatter, "999999999"));
        System.out.println(out);
    }

    static TemporalAccessor seconds(long value) {
        return new TemporalAccessor() {
            public boolean isSupported(java.time.temporal.TemporalField field) {
                return field == ChronoField.INSTANT_SECONDS;
            }

            public long getLong(java.time.temporal.TemporalField field) {
                return value;
            }
        };
    }

    static String attempt(DateTimeFormatter formatter, TemporalAccessor temporal) {
        try {
            return formatter.format(temporal);
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String parsed(DateTimeFormatter formatter, String text) {
        ParsePosition position = new ParsePosition(0);
        TemporalAccessor result = formatter.parseUnresolved(text, position);
        if (position.getErrorIndex() >= 0) {
            return " x" + position.getErrorIndex();
        }
        String value = result.isSupported(ChronoField.YEAR) ? " u" + result.getLong(ChronoField.YEAR)
                : result.isSupported(ChronoField.YEAR_OF_ERA) ? " y" + result.getLong(ChronoField.YEAR_OF_ERA)
                : " " + result.toString().replaceAll(".*=|\\}.*", "");
        return " " + position.getIndex() + value;
    }
}
