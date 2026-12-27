import java.text.ChoiceFormat;
import java.text.FieldPosition;
import java.text.Format;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * A ChoiceFormat subclass for each method it may override, each constructor and each way into a
 * message, giving a nested element of each kind, on a constant and on a computed pattern.
 */
public class ChoiceSubclasses {
    static String nested;

    static class Writes extends ChoiceFormat {
        Writes(String pattern) {
            super(pattern);
        }

        Writes(double[] limits, String[] formats) {
            super(limits, formats);
        }

        @Override
        public StringBuffer format(double value, StringBuffer buffer, FieldPosition position) {
            return buffer.append(nested);
        }

        @Override
        public StringBuffer format(long value, StringBuffer buffer, FieldPosition position) {
            return buffer.append(nested);
        }
    }

    static final class ByPattern extends Writes {
        ByPattern() {
            super("0#x");
        }

        @Override
        public void applyPattern(String pattern) {
            System.out.println("  own applyPattern " + pattern);
        }
    }

    static final class ByArrays extends Writes {
        ByArrays() {
            super(new double[] {0}, new String[] {"x"});
        }

        @Override
        public void setChoices(double[] limits, String[] formats) {
            System.out.println("  own setChoices " + formats[0]);
        }
    }

    static final class Readers extends Writes {
        Readers() {
            super("0#x");
        }

        @Override
        public Object[] getFormats() {
            System.out.println("  own getFormats");
            return new Object[0];
        }

        @Override
        public double[] getLimits() {
            System.out.println("  own getLimits");
            return new double[0];
        }

        @Override
        public String toPattern() {
            return "0#own";
        }

        @Override
        public Object clone() {
            System.out.println("  own clone");
            return super.clone();
        }
    }

    static ChoiceFormat make(int kind) {
        return switch (kind) {
            case 0 -> new ByPattern();
            case 1 -> new ByArrays();
            case 2 -> new Readers();
            case 3 -> new Writes("0#x");
            default -> new Writes(new double[] {0}, new String[] {"x"});
        };
    }

    static void set(MessageFormat message, int way, Format format) {
        switch (way) {
            case 0 -> message.setFormat(0, format);
            case 1 -> message.setFormats(new Format[] {format});
            case 2 -> message.setFormatByArgumentIndex(0, format);
            default -> message.setFormatsByArgumentIndex(new Format[] {format});
        }
    }

    static void show(String label, MessageFormat message) {
        Object[] values = {0, List.of("a", "b"), new Date(0), LocalDate.of(2023, 11, 16)};
        try {
            System.out.println(label + " | " + message.format(values));
            System.out.println("  " + message.toPattern());
        } catch (RuntimeException e) {
            System.out.println(label + " | " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.US);
        String computed = args.length > 0 ? args[0] : "{0}";
        String[] elements = {"{1,list}", "{2,date,short}", "{2,time,short}", "{3,dtf_date}", "{3,ISO_DATE}",
            "{0,choice,0#{1,list,or}}", "{1,number,compact_none}"};
        for (String element : elements) {
            nested = element;
            for (int kind = 0; kind < 5; kind++) {
                MessageFormat constant = new MessageFormat("{0}", Locale.US);
                set(constant, kind % 4, make(kind));
                show(element + " constant " + kind, constant);
                MessageFormat read = new MessageFormat(computed, Locale.US);
                set(read, kind % 4, make(kind));
                show(element + " computed " + kind, read);
            }
        }
        nested = "{1,list}";
        for (int way = 0; way < 4; way++) {
            MessageFormat constant = new MessageFormat("{0}", Locale.US);
            set(constant, way, make(0));
            show("way " + way, constant);
        }
    }
}
