import java.util.*;

/** Which methods of a Calendar.Builder subclass the other methods call. */
public class CalendarBuilderOverride {
    static class Traced extends Calendar.Builder {
        @Override
        public Calendar.Builder set(int field, int value) {
            System.out.println("  set " + field + " " + value);
            return super.set(field, value);
        }

        @Override
        public Calendar.Builder setFields(int... pairs) {
            System.out.println("  setFields " + Arrays.toString(pairs));
            return super.setFields(pairs);
        }

        @Override
        public Calendar.Builder setInstant(long instant) {
            System.out.println("  setInstant " + instant);
            return super.setInstant(instant);
        }
    }

    public static void main(String[] args) {
        System.out.println("setFields");
        new Traced().setFields(1, 2000, 2, 3);
        System.out.println("setDate");
        new Traced().setDate(2000, 1, 2);
        System.out.println("setWeekDate");
        new Traced().setWeekDate(2000, 1, 2);
        System.out.println("setInstant(Date)");
        new Traced().setInstant(new Date(5));
        System.out.println("a set that drops the year");
        Calendar c = new Calendar.Builder() {
            @Override
            public Calendar.Builder set(int field, int value) {
                return field == Calendar.YEAR ? this : super.set(field, value);
            }
        }.setTimeZone(TimeZone.getTimeZone("UTC")).setDate(2000, 1, 2).build();
        System.out.println(c.get(Calendar.YEAR) + "-" + c.get(Calendar.MONTH) + "-" + c.get(Calendar.DAY_OF_MONTH));
    }
}
