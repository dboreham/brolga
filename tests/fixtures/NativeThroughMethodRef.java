import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Native methods of `String`, reached only through method references. */
public class NativeThroughMethodRef {
    public static void main(String[] args) {
        String text = "reference";
        Function<String, Integer> find = text::indexOf;
        BiFunction<String, String, Integer> compare = String::compareTo;
        IntFunction<String> from = text::substring;
        Predicate<Object> same = text::equals;
        Object erased = text;
        Supplier<String> string = erased::toString;
        Supplier<Integer> hash = erased::hashCode;
        CharSequence sequence = text;
        IntFunction<Character> at = sequence::charAt;
        Function<String, String> upper = String::toUpperCase;
        System.out.println(find.apply("fer") + " " + compare.apply(text, "referee") + " " + from.apply(5));
        System.out.println(same.test("reference") + " " + string.get() + " " + hash.get());
        System.out.println(at.apply(2) + " " + upper.apply(text));
    }
}
