import java.io.*;
import java.time.temporal.*;
import java.util.*;

/**
 * Which default locale each method that formats uses, when the plain default, the one for FORMAT
 * and the one for DISPLAY differ. PrintWriter documents the plain one, all others FORMAT.
 * Also what a date conversion asks an argument of two kinds.
 */
public class FormatDefaultLocale {
    static class CalendarToo extends GregorianCalendar implements TemporalAccessor {
        CalendarToo() { super(2020, Calendar.MARCH, 4); }
        @Override public boolean isSupported(TemporalField f) { System.out.println("asked " + f); return true; }
        @Override public long getLong(TemporalField f) { System.out.println("read " + f); return 7; }
        @Override public int get(TemporalField f) { System.out.println("get " + f); return 7; }
    }

    static class DateToo extends Date implements TemporalAccessor {
        DateToo() { super(0L); }
        @Override public long getTime() { System.out.println("getTime"); return 86_400_000L * 40; }
        @Override public boolean isSupported(TemporalField f) { System.out.println("asked " + f); return true; }
        @Override public long getLong(TemporalField f) { System.out.println("read " + f); return 7; }
    }

    static void every(String chosen) throws IOException {
        var march = new GregorianCalendar(2020, Calendar.MARCH, 4);
        System.out.println("String " + String.format("%tB", march) + " " + String.format(chosen, march)
                + " " + "%tB".formatted(march) + " " + chosen.formatted(march));
        System.out.format("PrintStream %tB ", march).format(chosen, march);
        System.out.printf(" %tB ", march).printf(chosen, march).println();
        var text = new StringWriter();
        var writer = new PrintWriter(text);
        writer.format("PrintWriter %tB ", march).format(chosen, march);
        writer.printf(" %tB ", march).printf(chosen, march).flush();
        System.out.println(text);
        var bytes = new ByteArrayOutputStream();
        var formatters = List.of(new Formatter(), new Formatter(new StringBuilder()),
                new Formatter(new PrintStream(bytes)), new Formatter(bytes), new Formatter(bytes, "UTF-8"));
        for (Formatter f : formatters) {
            f.format("%tB ", march).flush();
            System.out.print("Formatter " + f.locale() + " ");
        }
        System.out.println(formatters.get(0) + "" + formatters.get(1) + bytes);
        System.out.println("Scanner " + new Scanner("").locale());
    }

    public static void main(String[] args) throws IOException {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String chosen = args.length > 0 ? args[0] : "%tB";
        for (Locale plain : new Locale[] {Locale.US, Locale.ROOT}) {
            Locale.setDefault(plain);
            for (Locale format : new Locale[] {Locale.US, Locale.ROOT}) {
                Locale.setDefault(Locale.Category.FORMAT, format);
                Locale.setDefault(Locale.Category.DISPLAY, format == Locale.US ? Locale.ROOT : Locale.US);
                System.out.println("plain " + plain + ", format " + format);
                every(chosen);
            }
        }
        Locale.setDefault(Locale.US);
        System.out.println(String.format("%tY %<tm %<td %<tH", new CalendarToo()));
        System.out.println(String.format("%tY %<tm", new DateToo()));
        System.out.println(String.format(args.length > 0 ? args[0] : "%tF", new CalendarToo()));
    }
}
