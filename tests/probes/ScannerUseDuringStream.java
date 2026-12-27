import java.io.ByteArrayInputStream;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.regex.MatchResult;

/** What a program sees of a scanner's settings, streams, matches and charset names. */
public class ScannerUseDuringStream {
    static void show(String label, Object value) {
        System.out.println(label + ": " + value);
    }

    static void attempt(String label, Runnable body) {
        try {
            body.run();
            show(label, "returns");
        } catch (RuntimeException e) {
            Throwable c = e.getCause();
            show(label, e.getClass().getName() + " | " + e.getMessage() + " | cause "
                    + (c == null ? null : c.getClass().getName() + " " + c.getMessage()));
        }
    }

    static void during(String label, Consumer<Scanner> use) {
        Scanner s = new Scanner("a b c d");
        Spliterator<String> tokens = s.tokens().spliterator();
        tokens.tryAdvance(t -> {});
        attempt("tokens, then " + label, () -> {
            use.accept(s);
            tokens.tryAdvance(t -> {});
        });
        Scanner f = new Scanner("a b c d");
        Spliterator<MatchResult> found = f.findAll("[a-z]").spliterator();
        found.tryAdvance(t -> {});
        attempt("findAll, then " + label, () -> {
            use.accept(f);
            found.tryAdvance(t -> {});
        });
    }

    public static void main(String[] args) {
        during("nothing", s -> {});
        during("the same locale", s -> s.useLocale(s.locale()));
        during("another locale", s -> s.useLocale(s.locale().equals(Locale.ROOT) ? Locale.US : Locale.ROOT));
        during("the same radix", s -> s.useRadix(10));
        during("another radix", s -> s.useRadix(16));
        during("the same delimiter", s -> s.useDelimiter(s.delimiter()));
        during("another delimiter", s -> s.useDelimiter(","));
        during("hasNext", Scanner::hasNext);
        during("match", Scanner::match);
        during("reset", Scanner::reset);

        Scanner c = new Scanner("a b");
        int bits = c.tokens().spliterator().characteristics();
        show("tokens characteristics", Integer.toHexString(bits));
        show("findAll characteristics",
                Integer.toHexString(new Scanner("a").findAll("a").spliterator().characteristics()));

        for (String name : new String[] {"no-such-charset", "bad name!", ""}) {
            attempt("charset '" + name + "' of a stream",
                    () -> new Scanner(new ByteArrayInputStream(new byte[0]), name));
        }
        attempt("null source, bad charset", () -> new Scanner((java.io.InputStream) null, "bad name!"));
        attempt("null source, null charset", () -> new Scanner((java.io.InputStream) null, (String) null));

        // A remembered number after a find that fails, and after a token that is no number.
        Scanner n = new Scanner("12 x");
        show("hasNextInt", n.hasNextInt());
        show("findInLine of nothing", n.findInLine("zzz"));
        show("nextInt after it", n.nextInt());
        Scanner m = new Scanner("12 x");
        show("hasNextInt", m.hasNextInt());
        show("hasNext(x)", m.hasNext("x"));
        attempt("match", () -> show("group", m.match().group()));
        show("nextInt after it", m.nextInt());
        Scanner k = new Scanner("12 x");
        show("hasNextInt", k.hasNextInt());
        show("hasNextBoolean", k.hasNextBoolean());
        show("nextInt after it", k.nextInt());

        Scanner g = new Scanner("key=value rest");
        g.findInLine("(?<k>\\w+)(;)?=(?<v>\\w+)");
        MatchResult r = g.match();
        show("groups", r.groupCount() + " " + List.of(r.group(), r.group(1), r.group("v")) + " " + r.group(2)
                + " " + r.start(2) + " " + r.start("v") + " " + r.end(3));
        attempt("group(4)", () -> r.group(4));
        attempt("group(-1)", () -> r.group(-1));
        attempt("start(4)", () -> r.start(4));
        attempt("group(nope)", () -> r.group("nope"));
        g.next();
        show("still", r.group() + " " + r.group("k"));
        // A group inside a look-ahead lies past the end of the match.
        Scanner a = new Scanner("abcdef");
        a.findInLine("(?<=a)b(?=(c(d)))");
        MatchResult l = a.match();
        show("look-ahead", l.group() + " " + l.start() + "-" + l.end() + " " + l.group(1) + " " + l.start(1) + "-"
                + l.end(1) + " " + l.group(2));
        Scanner b = new Scanner("abcdef");
        b.findInLine("(?<=(a))b");
        show("look-behind", b.match().group(1) + " " + b.match().start(1));
    }
}
