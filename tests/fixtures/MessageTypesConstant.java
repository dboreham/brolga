import java.text.ChoiceFormat;
import java.text.Format;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Constant patterns with and without list and java.time elements, and a message with none whose
 * subformats the program replaces or changes with choices that have them.
 */
public class MessageTypesConstant {
    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        Object[] values = {List.of("a", "b"), LocalDate.of(2023, 11, 16)};
        System.out.println(MessageFormat.format("{0,list} on {1,dtf_date,full}", values));
        System.out.println(new MessageFormat("{1,ISO_LOCAL_DATE}").format(values));
        System.out.println(new MessageFormat("{0,list,or}", Locale.ROOT).format(values));
        MessageFormat applied = new MessageFormat("");
        applied.applyPattern("{0,list}");
        System.out.println(applied.format(values));

        MessageFormat set = new MessageFormat("{2}", Locale.US);
        set.setFormat(0, new ChoiceFormat("0#{0,list} on {1,ISO_DATE}"));
        System.out.println(set.format(new Object[] {values[0], values[1], 0}));

        MessageFormat changed = new MessageFormat("{2,choice,0#none}", Locale.US);
        Format[] formats = changed.getFormats();
        ((ChoiceFormat) formats[0]).applyPattern("0#{0,list,or}");
        changed.setFormat(0, formats[0]);
        System.out.println(changed.format(new Object[] {values[0], values[1], 0}));

        MessageFormat choices = new MessageFormat("{2,choice,0#none}", Locale.US);
        ((ChoiceFormat) choices.getFormatsByArgumentIndex()[2]).setChoices(new double[] {0},
                new String[] {"{1,dtf_date}"});
        System.out.println(choices.format(new Object[] {values[0], values[1], 0}));
    }
}
