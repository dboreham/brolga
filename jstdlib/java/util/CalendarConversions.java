package java.util;

import java.text.DecimalFormatSymbols;
import java.time.DateTimeException;
import java.time.temporal.TemporalAccessor;
import brolga.internal.LocaleSupport;

/**
 * Reads a {@code Calendar}'s fields, a {@code TemporalAccessor}'s through its {@code __jrt} default
 * methods, and a {@code long} or {@code Date} as a {@code GregorianCalendar} in the default zone.
 * Probes of the JDK settle which fields each conversion reads and what it names when one is
 * missing (fixture FormatDates). Each kind of argument links only where the program makes one.
 */
final class CalendarConversions extends DateConversions {
    @Override
    String convert(char suffix, Object arg, Locale locale) {
        Calendar calendar = null;
        TemporalAccessor temporal = null;
        if (arg instanceof Long value) {
            calendar = ((Number) value).__jrtCalendar();
        } else if (arg instanceof Date date) {
            calendar = date.__jrtCalendar();
        } else if (arg instanceof Calendar given) {
            calendar = (Calendar) given.clone();
            // By probe, a non-lenient calendar with a field out of range prints as a lenient one.
            calendar.setLenient(true);
        } else if (arg instanceof TemporalAccessor accessor) {
            temporal = accessor;
        } else {
            throw new IllegalFormatConversionException(suffix, arg.getClass());
        }
        return new Conversion(calendar, temporal, arg, locale).text(suffix);
    }

    /** One specifier's argument: {@code calendar} or {@code temporal}, whichever is not null. */
    private static final class Conversion {
        private final Calendar calendar;
        private final TemporalAccessor temporal;
        private final Object arg;
        private final Locale locale;

        Conversion(Calendar calendar, TemporalAccessor temporal, Object arg, Locale locale) {
            this.calendar = calendar;
            this.temporal = temporal;
            this.arg = arg;
            this.locale = locale;
        }

        /** The text of one conversion; a composite is made of others, in the order it prints them. */
        String text(char suffix) {
            return switch (suffix) {
                case 'R' -> text('H') + ":" + text('M');
                case 'T' -> text('H') + ":" + text('M') + ":" + text('S');
                case 'r' -> text('I') + ":" + text('M') + ":" + text('S') + " " + upper(text('p'));
                case 'D' -> text('m') + "/" + text('d') + "/" + text('y');
                case 'c' -> text('a') + " " + text('b') + " " + text('d') + " " + text('T') + " " + text('Z')
                        + " " + text('Y');
                case 'F' -> isoDate();
                default -> {
                    try {
                        yield field(suffix);
                    } catch (DateTimeException e) {
                        throw new IllegalFormatConversionException(suffix, arg.getClass());
                    }
                }
            };
        }

        private String upper(String text) {
            return text.toUpperCase(locale == null ? Locale.getDefault(Locale.Category.FORMAT) : locale);
        }

        /**
         * The year, month and day. A {@code TemporalAccessor}'s year takes a sign when it is negative
         * or over four digits; a failure to read it names {@code F}, and the others name their own.
         */
        private String isoDate() {
            long year;
            try {
                year = temporal == null ? calendar.get(Calendar.YEAR) : temporal.__jrtDateField('F');
            } catch (DateTimeException e) {
                throw new IllegalFormatConversionException('F', arg.getClass());
            }
            String text;
            if (temporal == null) {
                text = number(year, 4);
            } else if (year < 0) {
                text = "-" + number(-year, 4);
            } else {
                text = year > 9999 ? "+" + number(year, 4) : number(year, 4);
            }
            return text + "-" + text('m') + "-" + text('d');
        }

        private String field(char suffix) {
            return switch (suffix) {
                case 'H', 'M', 'S', 'm', 'd' -> number(value(suffix), 2);
                case 'I' -> number(value(suffix), 2);
                case 'k', 'l', 'e' -> number(value(suffix), 1);
                case 'L', 'j' -> number(value(suffix), 3);
                case 'N' -> number(value(suffix), 9);
                case 'Y' -> number(value(suffix), 4);
                case 'C' -> number(value(suffix) / 100, 2);
                case 'y' -> number(value(suffix) % 100, 2);
                case 's', 'Q' -> number(value(suffix), 1);
                case 'z' -> offset();
                case 'Z' -> zone();
                case 'p' -> name(Calendar.AM_PM, Calendar.SHORT, (int) value(suffix)).toLowerCase(Locale.ROOT);
                case 'B' -> name(Calendar.MONTH, Calendar.LONG, (int) value(suffix));
                case 'b', 'h' -> name(Calendar.MONTH, Calendar.SHORT, (int) value(suffix));
                case 'A' -> name(Calendar.DAY_OF_WEEK, Calendar.LONG, (int) value(suffix) - 1);
                case 'a' -> name(Calendar.DAY_OF_WEEK, Calendar.SHORT, (int) value(suffix) - 1);
                default -> throw new AssertionError(suffix);
            };
        }

        /**
         * The number behind one suffix: the month from 0, the day of the week from Sunday as 1, the
         * whole year for {@code C} and {@code y}, and {@code z} in milliseconds.
         */
        private long value(char suffix) {
            if (temporal != null) {
                return temporal.__jrtDateField(suffix);
            }
            return switch (suffix) {
                case 'H', 'k' -> calendar.get(Calendar.HOUR_OF_DAY);
                case 'I', 'l' -> {
                    int hour = calendar.get(Calendar.HOUR_OF_DAY);
                    yield hour == 0 || hour == 12 ? 12 : hour % 12;
                }
                case 'M' -> calendar.get(Calendar.MINUTE);
                case 'S' -> calendar.get(Calendar.SECOND);
                case 'L' -> calendar.get(Calendar.MILLISECOND);
                case 'N' -> calendar.get(Calendar.MILLISECOND) * 1_000_000;
                case 'p' -> calendar.get(Calendar.AM_PM);
                case 'z' -> calendar.get(Calendar.ZONE_OFFSET) + calendar.get(Calendar.DST_OFFSET);
                case 's' -> calendar.getTimeInMillis() / 1000;
                case 'Q' -> calendar.getTimeInMillis();
                case 'B', 'b', 'h', 'm' -> calendar.get(Calendar.MONTH) + (suffix == 'm' ? 1 : 0);
                case 'A', 'a' -> calendar.get(Calendar.DAY_OF_WEEK);
                case 'C', 'Y', 'y' -> calendar.get(Calendar.YEAR);
                case 'j' -> calendar.get(Calendar.DAY_OF_YEAR);
                case 'd', 'e' -> calendar.get(Calendar.DAY_OF_MONTH);
                default -> throw new AssertionError(suffix);
            };
        }

        /** Hours and minutes from UTC, with a sign that stays as it is in every locale. */
        private String offset() {
            long millis = value('z');
            long minutes = Math.abs(millis) / 60_000;
            return (millis < 0 ? "-" : "+") + number(minutes / 60 * 100 + minutes % 60, 4);
        }

        /**
         * Zeros in front of the number up to {@code width}, then every character, a minus sign
         * included, moved by as much as the locale's zero is from {@code 0}, as the JDK prints it.
         */
        private String number(long value, int width) {
            String digits = Long.toString(value);
            char zero = locale == null ? '0' : DecimalFormatSymbols.getInstance(locale).getZeroDigit();
            StringBuilder text = new StringBuilder();
            for (int i = digits.length(); i < width; i++) {
                text.append(zero);
            }
            for (int i = 0; i < digits.length(); i++) {
                text.append((char) (digits.charAt(i) + zero - '0'));
            }
            return text.toString();
        }

        /** The zone's short name. */
        private String zone() {
            Locale names = locale == null ? Locale.US : locale;
            if (temporal != null) {
                return temporal.__jrtZoneText(names);
            }
            TimeZone zone = calendar.getTimeZone();
            return zone.getDisplayName(calendar.get(Calendar.DST_OFFSET) != 0, TimeZone.SHORT, names);
        }

        /**
         * A month, day or half-day name. Only root, {@code en} and {@code en_US} have them, and root's
         * are the short ones. A month of 12 and a day before Sunday have the empty name, as in
         * {@code DateFormatSymbols}.
         */
        private String name(int field, int style, int index) {
            boolean root = false;
            if (locale != null) {
                if (LocaleSupport.hasUnmatchedDateScript(locale)) {
                    root = true;
                } else if (LocaleSupport.hasFormattingData(locale)) {
                    root = locale.getLanguage().isEmpty();
                } else {
                    throw LocaleSupport.missing("date formatting data for locale " + locale, locale);
                }
            }
            if (field == Calendar.MONTH && index == 12 || field == Calendar.DAY_OF_WEEK && index == -1) {
                return "";
            }
            return CalendarNames.names(field, root ? Calendar.SHORT : style, false)[index];
        }
    }
}
