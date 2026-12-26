import java.text.StringCharacterIterator;
import java.util.*;

/** Which combination of text hash, position, begin and end is the hash of a StringCharacterIterator? */
public class IteratorHash {
    public static void main(String[] args) {
        String[] texts = {"", "a", "abcd", "hello world"};
        Map<String, Integer> fits = new TreeMap<>();
        int total = 0;
        for (String t : texts) for (int b = 0; b <= t.length(); b++) for (int e = b; e <= t.length(); e++) for (int p = b; p <= e; p++) {
            int h = new StringCharacterIterator(t, b, e, p).hashCode(), s = t.hashCode();
            total++;
            if (h == (s ^ p ^ b ^ e)) fits.merge("text ^ pos ^ begin ^ end", 1, Integer::sum);
            if (h == s + p + b + e) fits.merge("text + pos + begin + end", 1, Integer::sum);
            if (h == Objects.hash(t, b, e, p)) fits.merge("Objects.hash(text, begin, end, pos)", 1, Integer::sum);
            if (h == Objects.hash(t, p, b, e)) fits.merge("Objects.hash(text, pos, begin, end)", 1, Integer::sum);
            if (h == s) fits.merge("text alone", 1, Integer::sum);
            if (total % 97 == 1) System.out.println("\"" + t + "\" " + b + ".." + e + " at " + p + " hash " + h);
        }
        System.out.println("of " + total + " iterators " + fits);
    }
}
