// A format known only at run time, in a program that boxes no long and makes no Date.
public class FormatDateRuntimeNumbers {
    public static void main(String[] args) {
        String format = args.length > 0 ? args[0] : "%d %s%n";
        System.out.printf(format, args.length + 7, "text");
        System.out.println(String.format(format, 1, 'c'));
    }
}
