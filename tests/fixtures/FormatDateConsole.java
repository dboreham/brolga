import java.io.Console;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

// Console's methods that take a format, with constant and run-time date formats and a constant
// format without dates. Run on a terminal, with a line typed for each read.
public class FormatDateConsole {
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        Date date = new Date(1_000_000_000_000L);
        long number = args.length + 42L;
        String runtime = args.length > 0 ? args[0] : "%tc";
        Console console = System.console();

        console.printf("%tF%n", date).printf(Locale.US, "%TB%n", date);
        console.format("%tD%n", date).format(Locale.US, "%tY%n", date);
        console.printf(runtime, date).printf(Locale.US, runtime, date);
        console.format(runtime, 0L).format(Locale.US, runtime, 0L);
        console.printf("%n%d%n", number).printf(Locale.US, "%d%n", number);
        console.format("%d%n", number).format(Locale.US, "%d%n", number);
        console.flush();

        System.out.println(console.readLine("%tF> ", date));
        System.out.println(console.readLine(Locale.US, "%tF> ", date));
        System.out.println(console.readLine(runtime, date));
        System.out.println(console.readLine(Locale.US, runtime, date));
        System.out.println(console.readLine("%d> ", number));
        System.out.println(console.readLine(Locale.US, "%d> ", number));
        System.out.println(console.readPassword("%tF: ", date));
        System.out.println(console.readPassword(Locale.US, "%tF: ", date));
        System.out.println(console.readPassword(runtime, date));
        System.out.println(console.readPassword(Locale.US, runtime, date));
        System.out.println(console.readPassword("%d: ", number));
        System.out.println(console.readPassword(Locale.US, "%d: ", number));
    }
}
