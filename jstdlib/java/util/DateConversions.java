package java.util;

/**
 * The {@code %t} and {@code %T} conversions of {@link Formatter}. Only {@link Formatter#__jrtDates}
 * makes an implementation, so a program whose format strings are all constants without these
 * conversions links none of it.
 */
abstract class DateConversions {
    /**
     * What the conversion {@code suffix} prints for {@code arg}, which is not null, before padding
     * and upper case.
     */
    abstract String convert(char suffix, Object arg, Locale locale);
}
