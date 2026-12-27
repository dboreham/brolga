import java.text.ChoiceFormat;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Every way an array goes into a ChoiceFormat or comes out of it, and whether writing to it shows. */
public class ChoiceArrays {
    static void show(String label, ChoiceFormat choice) {
        System.out.println(label + " | " + Arrays.toString(choice.getLimits()) + Arrays.toString(choice.getFormats())
                + " " + choice.format(0) + " " + choice.format(5L) + " " + choice.toPattern());
    }

    static void write(ChoiceFormat choice) {
        choice.getFormats()[0] = "written";
        choice.getLimits()[1] = 100;
    }

    public static void main(String[] args) {
        double[] limits = {0, 1};
        String[] formats = {"a", "b"};
        ChoiceFormat arrays = new ChoiceFormat(limits, formats);
        limits[1] = 100;
        formats[0] = "written";
        show("constructor in", arrays);

        limits = new double[] {0, 1};
        formats = new String[] {"c", "d"};
        arrays.setChoices(limits, formats);
        limits[1] = 100;
        formats[0] = "written";
        show("setChoices in", arrays);
        write(arrays);
        show("out of arrays", arrays);

        ChoiceFormat pattern = new ChoiceFormat("0#a|1#b");
        write(pattern);
        show("out of a pattern constructor", pattern);
        pattern.applyPattern("0#e|1#f");
        write(pattern);
        show("out of applyPattern", pattern);
        ChoiceFormat clone = (ChoiceFormat) pattern.clone();
        write(clone);
        show("out of a clone", clone);
        show("the cloned", pattern);
        System.out.println("same arrays " + (pattern.getFormats() == pattern.getFormats()) + " "
                + (pattern.getLimits() == pattern.getLimits()));

        try {
            pattern.setChoices(new double[1], new String[2]);
        } catch (IllegalArgumentException e) {
            show("after unequal lengths", pattern);
        }

        for (String text : new String[] {"{0,choice,0#none|1#one}", args.length > 0 ? args[0] : "{0,choice,0#none|1#one}"}) {
            MessageFormat message = new MessageFormat(text, Locale.US);
            write((ChoiceFormat) message.getFormats()[0]);
            write((ChoiceFormat) message.getFormatsByArgumentIndex()[0]);
            System.out.println("message " + message.format(new Object[] {0, List.of("a", "b")}) + " " + message.toPattern());
        }
    }
}
