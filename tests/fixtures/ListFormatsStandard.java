import java.text.ListFormat;
import java.util.List;
import java.util.Locale;

/** Only the locale's lists, by ListFormat alone: no custom patterns. */
public class ListFormatsStandard {
    public static void main(String[] args) throws Exception {
        ListFormat format = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        String text = format.format(List.of("a", "b", "c"));
        System.out.println(text + " " + format.parse(text));
    }
}
