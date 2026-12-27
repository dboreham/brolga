import java.text.MessageFormat;
import java.text.NumberFormat;
import java.util.Date;
import java.util.Locale;

/** Constant patterns whose only date elements are date and time, one with a replaced subformat. */
public class MessageDatesConstant {
    public static void main(String[] args) {
        Object[] values = {new Date(0), 1234};
        System.out.println(MessageFormat.format("{0,date} {1,number}", values));
        System.out.println(new MessageFormat("{0,time,short}").format(values));
        System.out.println(new MessageFormat("{0,date,yyyy}", Locale.US).format(values));
        MessageFormat format = new MessageFormat("{1}", Locale.US);
        format.applyPattern("{0,date,full} {1}");
        format.setFormat(1, NumberFormat.getPercentInstance(Locale.US));
        System.out.println(format.format(values) + " " + format.toPattern());
    }
}
