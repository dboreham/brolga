import java.util.Arrays;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** The regex methods that compile a pattern from their argument, called again with one they had. */
public class KeptPatterns {
    interface Step {
        Object run();
    }

    static void show(String label, Step step) {
        try {
            Object result = step.run();
            if (result instanceof String[] a) {
                result = a.length + " " + Arrays.toString(a);
            }
            System.out.println(label + ": " + result);
        } catch (PatternSyntaxException e) {
            System.out.println(label + ": " + e.getMessage());
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException");
        }
    }

    static PatternSyntaxException failure(Step step) {
        try {
            step.run();
            return null;
        } catch (PatternSyntaxException e) {
            return e;
        }
    }

    static void repeat(String label, Step step) {
        show(label, step);
        show(label + " again", step);
    }

    // A constant expression is one written in the call: each helper is expanded by hand, because
    // a parameter is not a constant.
    static void constants(String input) {
        for (int i = 0; i < 3; i++) {
            show("matches", () -> input.matches("a+"));
            show("Pattern.matches", () -> Pattern.matches("[Aa, .b]*", input));
            show("split", () -> input.split("[,\\s]+"));
            show("split one char", () -> input.split(","));
            show("split 2", () -> input.split("a+", 2));
            show("split -1", () -> input.split("x*", -1));
            show("split empty", () -> input.split(""));
            show("delimiters", () -> input.splitWithDelimiters("\\.|,", 0));
            show("replaceAll", () -> input.replaceAll("(?i)a", "<$0>"));
            show("replaceFirst", () -> input.replaceFirst("(?<c>b)", "<${c}>"));
        }
    }

    /** The same calls with an expression the caller chose. */
    static void chosen(String regex, String input) {
        repeat("matches " + regex, () -> input.matches(regex));
        repeat("Pattern.matches " + regex, () -> Pattern.matches(regex, input));
        repeat("split " + regex, () -> input.split(regex));
        repeat("split 2 " + regex, () -> input.split(regex, 2));
        repeat("delimiters " + regex, () -> input.splitWithDelimiters(regex, 0));
        repeat("replaceAll " + regex, () -> input.replaceAll(regex, "<$0>"));
        repeat("replaceFirst " + regex, () -> input.replaceFirst(regex, "<$0>"));
    }

    /** One failing call made twice: a new exception each time, with the same content. */
    static void twice(Step step) {
        PatternSyntaxException first = failure(step);
        PatternSyntaxException second = failure(step);
        System.out.println((first != second) + " " + first.getMessage().equals(second.getMessage())
                + " " + second.getDescription() + " " + second.getIndex());
    }

    static void errors() {
        twice(() -> "a".matches("(a"));
        twice(() -> Pattern.matches("a{2,1}", "a"));
        twice(() -> "a".split("*a"));
        twice(() -> "a".splitWithDelimiters("(a", 0));
        twice(() -> "a".replaceAll("(a", "b"));
        twice(() -> "a".replaceFirst("(a", "b"));
    }

    /** The library's `String` and `Pattern.matches` frames of a failing call. */
    static String trace(Step step) {
        StringBuilder names = new StringBuilder();
        for (StackTraceElement frame : failure(step).getStackTrace()) {
            // What runs below `compile` differs between the two libraries.
            String name = frame.getClassName() + "." + frame.getMethodName();
            if (name.startsWith("java.lang.String.") || name.equals("java.util.regex.Pattern.matches")
                    || name.contains("__")) {
                // The line differs between the two libraries, and not between the two calls.
                names.append(name).append(':').append(frame.getLineNumber()).append(' ');
            }
        }
        return names.toString();
    }

    /** A constant and a chosen expression leave the same methods and lines on the trace. */
    static void traces(String chosen) {
        System.out.println(trace(() -> "a".matches("(a")).equals(trace(() -> "a".matches(chosen))));
        System.out.println(trace(() -> Pattern.matches("(a", "a")).equals(trace(() -> Pattern.matches(chosen, "a"))));
        System.out.println(trace(() -> "a".split("(a")).equals(trace(() -> "a".split(chosen))));
        System.out.println(trace(() -> "a".split("(a", 2)).equals(trace(() -> "a".split(chosen, 2))));
        System.out.println(trace(() -> "a".splitWithDelimiters("(a", 0))
                .equals(trace(() -> "a".splitWithDelimiters(chosen, 0))));
        System.out.println(trace(() -> "a".replaceAll("(a", "b")).equals(trace(() -> "a".replaceAll(chosen, "b"))));
        System.out.println(trace(() -> "a".replaceFirst("(a", "b"))
                .equals(trace(() -> "a".replaceFirst(chosen, "b"))));
    }

    static String said(String label, String value) {
        System.out.print(label + " ");
        return value;
    }

    /** The receiver and the arguments are evaluated before a call fails or answers. */
    static void effects(String none) {
        try {
            said("receiver", none).replaceAll(said("regex", "a"), said("replacement", "b"));
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
        try {
            said("receiver", none).replaceAll("a", said("replacement", "b"));
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
        System.out.println(said("receiver", "aa").replaceFirst("a+", said("replacement", "b")));
        System.out.println(Pattern.matches("a+", said("input", "aa")));
    }

    /** A method reference takes its pattern from its caller, and the lambda beside it has its own. */
    static void references(String input) {
        Predicate<String> reference = input::matches;
        Predicate<String> lambda = ignored -> input.matches("a+");
        System.out.println(reference.test("a+") + " " + lambda.test("unused"));
        BiPredicate<String, CharSequence> both = Pattern::matches;
        System.out.println(both.test("a+", input) + " " + both.test("b+", input));
    }

    static void nulls(String none) {
        try {
            none.matches("a");
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
        try {
            none.split("a+", 2);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
        try {
            none.replaceAll("a", "b");
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }

    static int depth;

    /** Calls `matches` at every depth on the way back from a stack overflow. */
    static void descend() {
        try {
            depth++;
            descend();
        } catch (StackOverflowError e) {
            // The deepest frame: fall through to the call below.
        }
        if (depth > 0) {
            try {
                if (!"abab".matches("(?:(?:(?:a|b)(?:c|b))+)")) {
                    System.out.println("wrong answer");
                }
                depth = 0;
            } catch (StackOverflowError | PatternSyntaxException e) {
                // Too deep for this call (the JVM reports a compile as PatternSyntaxException).
                // A shallower frame tries again.
            }
        }
    }

    /** More constant expressions than are kept, each with its own answer. */
    static void many() {
        int right = 0;
        for (int pass = 0; pass < 3; pass++) {
            right += "k0".matches("k0") && !"k1".matches("k0") ? 1 : 0;
            right += "k1".matches("k1") && !"k2".matches("k1") ? 1 : 0;
            right += "k2".matches("k2") && !"k3".matches("k2") ? 1 : 0;
            right += "k3".matches("k3") && !"k4".matches("k3") ? 1 : 0;
            right += "k4".matches("k4") && !"k5".matches("k4") ? 1 : 0;
            right += "k5".matches("k5") && !"k6".matches("k5") ? 1 : 0;
            right += "k6".matches("k6") && !"k7".matches("k6") ? 1 : 0;
            right += "k7".matches("k7") && !"k8".matches("k7") ? 1 : 0;
            right += "k8".matches("k8") && !"k9".matches("k8") ? 1 : 0;
            right += "k9".matches("k9") && !"k10".matches("k9") ? 1 : 0;
            right += "k10".matches("k10") && !"k11".matches("k10") ? 1 : 0;
            right += "k11".matches("k11") && !"k12".matches("k11") ? 1 : 0;
            right += "k12".matches("k12") && !"k13".matches("k12") ? 1 : 0;
            right += "k13".matches("k13") && !"k14".matches("k13") ? 1 : 0;
            right += "k14".matches("k14") && !"k15".matches("k14") ? 1 : 0;
            right += "k15".matches("k15") && !"k16".matches("k15") ? 1 : 0;
            right += "k16".matches("k16") && !"k17".matches("k16") ? 1 : 0;
            right += "k17".matches("k17") && !"k18".matches("k17") ? 1 : 0;
            right += "k18".matches("k18") && !"k19".matches("k18") ? 1 : 0;
            right += "k19".matches("k19") && !"k20".matches("k19") ? 1 : 0;
            right += "k20".matches("k20") && !"k21".matches("k20") ? 1 : 0;
            right += "k21".matches("k21") && !"k22".matches("k21") ? 1 : 0;
            right += "k22".matches("k22") && !"k23".matches("k22") ? 1 : 0;
            right += "k23".matches("k23") && !"k24".matches("k23") ? 1 : 0;
            right += "k24".matches("k24") && !"k25".matches("k24") ? 1 : 0;
            right += "k25".matches("k25") && !"k26".matches("k25") ? 1 : 0;
            right += "k26".matches("k26") && !"k27".matches("k26") ? 1 : 0;
            right += "k27".matches("k27") && !"k28".matches("k27") ? 1 : 0;
            right += "k28".matches("k28") && !"k29".matches("k28") ? 1 : 0;
            right += "k29".matches("k29") && !"k30".matches("k29") ? 1 : 0;
            right += "k30".matches("k30") && !"k31".matches("k30") ? 1 : 0;
            right += "k31".matches("k31") && !"k32".matches("k31") ? 1 : 0;
            right += "k32".matches("k32") && !"k33".matches("k32") ? 1 : 0;
            right += "k33".matches("k33") && !"k34".matches("k33") ? 1 : 0;
            right += "k34".matches("k34") && !"k35".matches("k34") ? 1 : 0;
            right += "k35".matches("k35") && !"k36".matches("k35") ? 1 : 0;
            right += "k36".matches("k36") && !"k37".matches("k36") ? 1 : 0;
            right += "k37".matches("k37") && !"k38".matches("k37") ? 1 : 0;
            right += "k38".matches("k38") && !"k39".matches("k38") ? 1 : 0;
            right += "k39".matches("k39") && !"k40".matches("k39") ? 1 : 0;
            right += "k40".matches("k40") && !"k41".matches("k40") ? 1 : 0;
            right += "k41".matches("k41") && !"k42".matches("k41") ? 1 : 0;
            right += "k42".matches("k42") && !"k43".matches("k42") ? 1 : 0;
            right += "k43".matches("k43") && !"k44".matches("k43") ? 1 : 0;
            right += "k44".matches("k44") && !"k45".matches("k44") ? 1 : 0;
            right += "k45".matches("k45") && !"k46".matches("k45") ? 1 : 0;
            right += "k46".matches("k46") && !"k47".matches("k46") ? 1 : 0;
            right += "k47".matches("k47") && !"k48".matches("k47") ? 1 : 0;
            right += "k48".matches("k48") && !"k49".matches("k48") ? 1 : 0;
            right += "k49".matches("k49") && !"k50".matches("k49") ? 1 : 0;
            right += "k50".matches("k50") && !"k51".matches("k50") ? 1 : 0;
            right += "k51".matches("k51") && !"k52".matches("k51") ? 1 : 0;
            right += "k52".matches("k52") && !"k53".matches("k52") ? 1 : 0;
            right += "k53".matches("k53") && !"k54".matches("k53") ? 1 : 0;
            right += "k54".matches("k54") && !"k55".matches("k54") ? 1 : 0;
            right += "k55".matches("k55") && !"k56".matches("k55") ? 1 : 0;
            right += "k56".matches("k56") && !"k57".matches("k56") ? 1 : 0;
            right += "k57".matches("k57") && !"k58".matches("k57") ? 1 : 0;
            right += "k58".matches("k58") && !"k59".matches("k58") ? 1 : 0;
            right += "k59".matches("k59") && !"k60".matches("k59") ? 1 : 0;
            right += "k60".matches("k60") && !"k61".matches("k60") ? 1 : 0;
            right += "k61".matches("k61") && !"k62".matches("k61") ? 1 : 0;
            right += "k62".matches("k62") && !"k63".matches("k62") ? 1 : 0;
            right += "k63".matches("k63") && !"k64".matches("k63") ? 1 : 0;
            right += "k64".matches("k64") && !"k65".matches("k64") ? 1 : 0;
            right += "k65".matches("k65") && !"k66".matches("k65") ? 1 : 0;
            right += "k66".matches("k66") && !"k67".matches("k66") ? 1 : 0;
            right += "k67".matches("k67") && !"k68".matches("k67") ? 1 : 0;
            right += "k68".matches("k68") && !"k69".matches("k68") ? 1 : 0;
            right += "k69".matches("k69") && !"k70".matches("k69") ? 1 : 0;
            right += "k70".matches("k70") && !"k71".matches("k70") ? 1 : 0;
            right += "k71".matches("k71") && !"k72".matches("k71") ? 1 : 0;
            right += "k72".matches("k72") && !"k73".matches("k72") ? 1 : 0;
            right += "k73".matches("k73") && !"k74".matches("k73") ? 1 : 0;
            right += "k74".matches("k74") && !"k75".matches("k74") ? 1 : 0;
            right += "k75".matches("k75") && !"k76".matches("k75") ? 1 : 0;
            right += "k76".matches("k76") && !"k77".matches("k76") ? 1 : 0;
            right += "k77".matches("k77") && !"k78".matches("k77") ? 1 : 0;
            right += "k78".matches("k78") && !"k79".matches("k78") ? 1 : 0;
            right += "k79".matches("k79") && !"k80".matches("k79") ? 1 : 0;
            right += "k80".matches("k80") && !"k81".matches("k80") ? 1 : 0;
            right += "k81".matches("k81") && !"k82".matches("k81") ? 1 : 0;
            right += "k82".matches("k82") && !"k83".matches("k82") ? 1 : 0;
            right += "k83".matches("k83") && !"k84".matches("k83") ? 1 : 0;
            right += "k84".matches("k84") && !"k85".matches("k84") ? 1 : 0;
            right += "k85".matches("k85") && !"k86".matches("k85") ? 1 : 0;
            right += "k86".matches("k86") && !"k87".matches("k86") ? 1 : 0;
            right += "k87".matches("k87") && !"k88".matches("k87") ? 1 : 0;
            right += "k88".matches("k88") && !"k89".matches("k88") ? 1 : 0;
            right += "k89".matches("k89") && !"k90".matches("k89") ? 1 : 0;
            right += "k90".matches("k90") && !"k91".matches("k90") ? 1 : 0;
            right += "k91".matches("k91") && !"k92".matches("k91") ? 1 : 0;
            right += "k92".matches("k92") && !"k93".matches("k92") ? 1 : 0;
            right += "k93".matches("k93") && !"k94".matches("k93") ? 1 : 0;
            right += "k94".matches("k94") && !"k95".matches("k94") ? 1 : 0;
            right += "k95".matches("k95") && !"k96".matches("k95") ? 1 : 0;
            right += "k96".matches("k96") && !"k97".matches("k96") ? 1 : 0;
            right += "k97".matches("k97") && !"k98".matches("k97") ? 1 : 0;
            right += "k98".matches("k98") && !"k99".matches("k98") ? 1 : 0;
            right += "k99".matches("k99") && !"k100".matches("k99") ? 1 : 0;
            right += "k100".matches("k100") && !"k101".matches("k100") ? 1 : 0;
            right += "k101".matches("k101") && !"k102".matches("k101") ? 1 : 0;
            right += "k102".matches("k102") && !"k103".matches("k102") ? 1 : 0;
            right += "k103".matches("k103") && !"k104".matches("k103") ? 1 : 0;
            right += "k104".matches("k104") && !"k105".matches("k104") ? 1 : 0;
            right += "k105".matches("k105") && !"k106".matches("k105") ? 1 : 0;
            right += "k106".matches("k106") && !"k107".matches("k106") ? 1 : 0;
            right += "k107".matches("k107") && !"k108".matches("k107") ? 1 : 0;
            right += "k108".matches("k108") && !"k109".matches("k108") ? 1 : 0;
            right += "k109".matches("k109") && !"k110".matches("k109") ? 1 : 0;
            right += "k110".matches("k110") && !"k111".matches("k110") ? 1 : 0;
            right += "k111".matches("k111") && !"k112".matches("k111") ? 1 : 0;
            right += "k112".matches("k112") && !"k113".matches("k112") ? 1 : 0;
            right += "k113".matches("k113") && !"k114".matches("k113") ? 1 : 0;
            right += "k114".matches("k114") && !"k115".matches("k114") ? 1 : 0;
            right += "k115".matches("k115") && !"k116".matches("k115") ? 1 : 0;
            right += "k116".matches("k116") && !"k117".matches("k116") ? 1 : 0;
            right += "k117".matches("k117") && !"k118".matches("k117") ? 1 : 0;
            right += "k118".matches("k118") && !"k119".matches("k118") ? 1 : 0;
            right += "k119".matches("k119") && !"k120".matches("k119") ? 1 : 0;
            right += "k120".matches("k120") && !"k121".matches("k120") ? 1 : 0;
            right += "k121".matches("k121") && !"k122".matches("k121") ? 1 : 0;
            right += "k122".matches("k122") && !"k123".matches("k122") ? 1 : 0;
            right += "k123".matches("k123") && !"k124".matches("k123") ? 1 : 0;
            right += "k124".matches("k124") && !"k125".matches("k124") ? 1 : 0;
            right += "k125".matches("k125") && !"k126".matches("k125") ? 1 : 0;
            right += "k126".matches("k126") && !"k127".matches("k126") ? 1 : 0;
            right += "k127".matches("k127") && !"k128".matches("k127") ? 1 : 0;
            right += "k128".matches("k128") && !"k129".matches("k128") ? 1 : 0;
            right += "k129".matches("k129") && !"k130".matches("k129") ? 1 : 0;
            right += "k130".matches("k130") && !"k131".matches("k130") ? 1 : 0;
            right += "k131".matches("k131") && !"k132".matches("k131") ? 1 : 0;
            right += "k132".matches("k132") && !"k133".matches("k132") ? 1 : 0;
            right += "k133".matches("k133") && !"k134".matches("k133") ? 1 : 0;
            right += "k134".matches("k134") && !"k135".matches("k134") ? 1 : 0;
            right += "k135".matches("k135") && !"k136".matches("k135") ? 1 : 0;
            right += "k136".matches("k136") && !"k137".matches("k136") ? 1 : 0;
            right += "k137".matches("k137") && !"k138".matches("k137") ? 1 : 0;
            right += "k138".matches("k138") && !"k139".matches("k138") ? 1 : 0;
            right += "k139".matches("k139") && !"k140".matches("k139") ? 1 : 0;
            right += "k140".matches("k140") && !"k141".matches("k140") ? 1 : 0;
            right += "k141".matches("k141") && !"k142".matches("k141") ? 1 : 0;
            right += "k142".matches("k142") && !"k143".matches("k142") ? 1 : 0;
            right += "k143".matches("k143") && !"k144".matches("k143") ? 1 : 0;
            right += "k144".matches("k144") && !"k145".matches("k144") ? 1 : 0;
            right += "k145".matches("k145") && !"k146".matches("k145") ? 1 : 0;
            right += "k146".matches("k146") && !"k147".matches("k146") ? 1 : 0;
            right += "k147".matches("k147") && !"k148".matches("k147") ? 1 : 0;
            right += "k148".matches("k148") && !"k149".matches("k148") ? 1 : 0;
            right += "k149".matches("k149") && !"k150".matches("k149") ? 1 : 0;
        }
        System.out.println("right " + right);
    }

    public static void main(String[] args) {
        constants("Aa, aa.b,,");
        constants("");
        for (String regex : new String[] {"a+", "", ",", "(a"}) {
            chosen(regex, "Aa, aa.b,,");
        }
        errors();
        traces(args.length > 0 ? args[0] : "(a");
        String none = args.length > 0 ? args[0] : null;
        repeat("null matches", () -> "a".matches(none));
        repeat("null Pattern.matches", () -> Pattern.matches(none, "a"));
        repeat("null split", () -> "a".split(none));
        repeat("null replaceAll", () -> "a".replaceAll(none, "b"));
        repeat("null input", () -> Pattern.matches("a", null));
        repeat("null input, bad regex", () -> Pattern.matches("(a", null));
        repeat("null replacement", () -> "a".replaceAll("a", (String) null));
        repeat("null replacement, bad regex", () -> "a".replaceFirst("(a", null));
        nulls(none);
        effects(none);
        references("aaa");
        System.out.println("compile twice: " + (Pattern.compile("a+") == Pattern.compile("a+")));

        // Equal hash codes, different patterns.
        for (int i = 0; i < 3; i++) {
            System.out.println("Aa".matches("Aa") + " " + "BB".matches("Aa") + " " + "BB".matches("BB")
                    + " " + "Aa".matches("BB"));
        }

        many();

        descend();
        System.out.println("after overflow: " + "abab".matches("(?:(?:(?:a|b)(?:c|b))+)"));
    }
}
