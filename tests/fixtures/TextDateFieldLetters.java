import java.text.AttributedCharacterIterator;
import java.text.DateFormat;
import java.text.FieldPosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Which field constant and which attribute each pattern letter of SimpleDateFormat has. */
public class TextDateFieldLetters {
    private static final DateFormat.Field[] FIELDS = {
        DateFormat.Field.ERA, DateFormat.Field.YEAR, DateFormat.Field.MONTH, DateFormat.Field.DAY_OF_MONTH,
        DateFormat.Field.HOUR_OF_DAY1, DateFormat.Field.HOUR_OF_DAY0, DateFormat.Field.MINUTE,
        DateFormat.Field.SECOND, DateFormat.Field.MILLISECOND, DateFormat.Field.DAY_OF_WEEK,
        DateFormat.Field.DAY_OF_YEAR, DateFormat.Field.DAY_OF_WEEK_IN_MONTH, DateFormat.Field.WEEK_OF_YEAR,
        DateFormat.Field.WEEK_OF_MONTH, DateFormat.Field.AM_PM, DateFormat.Field.HOUR1, DateFormat.Field.HOUR0,
        DateFormat.Field.TIME_ZONE,
    };

    private static SimpleDateFormat format(String pattern) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT+05:30"));
        return f;
    }

    private static String find(SimpleDateFormat f, Date date, FieldPosition pos) {
        f.format(date, new StringBuffer(), pos);
        return pos.getBeginIndex() + "-" + pos.getEndIndex();
    }

    private static void show(String pattern, Date date) {
        SimpleDateFormat f = format(pattern);
        System.out.println(pattern + ": " + f.format(date));
        for (int id = DateFormat.ERA_FIELD; id <= DateFormat.TIMEZONE_FIELD; id++) {
            System.out.println("  id " + id + " " + find(f, date, new FieldPosition(id)));
        }
        for (DateFormat.Field field : FIELDS) {
            System.out.println("  " + field + " " + find(f, date, new FieldPosition(field)));
        }
        AttributedCharacterIterator it = f.formatToCharacterIterator(date);
        for (int i = it.getBeginIndex(); i < it.getEndIndex(); i = it.getRunLimit()) {
            it.setIndex(i);
            System.out.println("  run " + i + "-" + it.getRunLimit() + " " + it.getAttributes());
        }
    }

    public static void main(String[] args) {
        Date date = new Date(1_234_567_890_123L);
        String letters = "GyYMLwWDdFEuaHkKhmsSzZX";
        for (int i = 0; i < letters.length(); i++) {
            show(letters.substring(i, i + 1), date);
        }
        show("G y Y M L w W D d F E u a H k K h m s S z Z X", date);
        show("GGGG yy YYYY MMMM LLL EEEE zzzz XXX", date);
        for (char c = 'A'; c <= 'z'; c++) {
            if (Character.isLetter(c) && letters.indexOf(c) < 0) {
                try {
                    format(String.valueOf(c));
                    System.out.println(c + " accepted");
                } catch (IllegalArgumentException e) {
                    System.out.println(e.getMessage());
                }
            }
        }
    }
}
