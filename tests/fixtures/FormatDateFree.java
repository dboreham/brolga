import java.util.Date;
import java.util.logging.Logger;

// Only constant formats without %t, in a program that boxes longs, makes a Date and logs.
public class FormatDateFree {
    public static void main(String[] args) {
        long number = args.length + 7L;
        System.out.println(String.format("%d %s", number, new Date(0).getTime()));
        System.out.println("%08d".formatted(number));
        System.out.printf("%d time: %s%n", number, "t");
        Logger.getLogger("x").setUseParentHandlers(false);
        Logger.getLogger("x").info("logged " + number);
    }
}
