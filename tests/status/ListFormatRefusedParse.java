import java.text.ListFormat;
import java.util.Locale;

public class ListFormatRefusedParse {
    public static void main(String[] args) throws Exception {
        ListFormat format = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        System.out.println(format.parse("a, , , and , and , ").size());
    }
}
