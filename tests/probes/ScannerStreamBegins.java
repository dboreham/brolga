import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** When a stream of a scanner has begun, and when it notices another call. */
public class ScannerStreamBegins {
    static final List<String> got = new ArrayList<>();

    static void attempt(String label, Runnable body) {
        got.clear();
        String end;
        try {
            body.run();
            end = "returns";
        } catch (RuntimeException e) {
            end = e.getClass().getSimpleName();
        }
        System.out.println(label + ": " + got + " " + end);
    }

    static Stream<?> stream(Scanner s, boolean tokens) {
        return tokens ? s.tokens() : s.findAll("[a-z0-9]+");
    }

    static void add(Object o) {
        got.add(o instanceof java.util.regex.MatchResult m ? m.group() : String.valueOf(o));
    }

    public static void main(String[] args) {
        for (boolean tokens : new boolean[] {true, false}) {
            System.out.println(tokens ? "tokens" : "findAll");
            attempt("call before the terminal operation", () -> {
                Scanner s = new Scanner("a b c d");
                Stream<?> all = stream(s, tokens);
                s.next();
                all.forEach(ScannerStreamBegins::add);
            });
            attempt("call between spliterator and first element", () -> {
                Scanner s = new Scanner("a b c d");
                Spliterator<?> it = stream(s, tokens).spliterator();
                s.next();
                got.add("advanced " + it.tryAdvance(ScannerStreamBegins::add));
            });
            attempt("call in the action, tryAdvance", () -> {
                Scanner s = new Scanner("a b c d");
                Spliterator<?> it = stream(s, tokens).spliterator();
                got.add("advanced " + it.tryAdvance(t -> s.hasNext()));
                it.tryAdvance(ScannerStreamBegins::add);
            });
            attempt("call in the action, forEach", () -> {
                Scanner s = new Scanner("a b c d");
                stream(s, tokens).forEach(t -> {
                    add(t);
                    s.hasNext();
                });
            });
            attempt("call in the action, forEachRemaining", () -> {
                Scanner s = new Scanner("a b c d");
                stream(s, tokens).spliterator().forEachRemaining(t -> {
                    add(t);
                    s.useRadix(16);
                });
            });
            attempt("call in the only action", () -> {
                Scanner s = new Scanner("a");
                stream(s, tokens).forEach(t -> {
                    add(t);
                    s.hasNext();
                });
            });
            attempt("close in the action", () -> {
                Scanner s = new Scanner("a b c d");
                stream(s, tokens).forEach(t -> {
                    add(t);
                    s.close();
                });
            });
            for (String done : new String[] {"close", "use and close"}) {
                attempt(done + " in the action, tryAdvance", () -> {
                    Scanner s = new Scanner("a b c d");
                    Spliterator<?> it = stream(s, tokens).spliterator();
                    got.add("advanced " + it.tryAdvance(t -> {
                        if (done.startsWith("use")) {
                            s.useRadix(16);
                        }
                        s.close();
                    }));
                });
            }
            attempt("call after the end", () -> {
                Scanner s = new Scanner("a");
                Spliterator<?> it = stream(s, tokens).spliterator();
                got.add("" + it.tryAdvance(ScannerStreamBegins::add));
                got.add("" + it.tryAdvance(ScannerStreamBegins::add));
                s.hasNext();
                got.add("" + it.tryAdvance(ScannerStreamBegins::add));
            });
            attempt("call after an empty first answer", () -> {
                Scanner s = new Scanner("");
                Spliterator<?> it = stream(s, tokens).spliterator();
                got.add("" + it.tryAdvance(ScannerStreamBegins::add));
                s.hasNext();
                got.add("" + it.tryAdvance(ScannerStreamBegins::add));
            });
            attempt("closed before the first element", () -> {
                Scanner s = new Scanner("a");
                Stream<?> all = stream(s, tokens);
                s.close();
                all.forEach(ScannerStreamBegins::add);
            });
            attempt("null action", () -> {
                Scanner s = new Scanner("a b");
                Spliterator<?> it = stream(s, tokens).spliterator();
                try {
                    it.tryAdvance((Consumer<Object>) null);
                } finally {
                    got.add("next " + s.next());
                }
            });
            attempt("null action, closed", () -> {
                Scanner s = new Scanner("a b");
                Spliterator<?> it = stream(s, tokens).spliterator();
                s.close();
                it.tryAdvance((Consumer<Object>) null);
            });
            attempt("null action, after another call", () -> {
                Scanner s = new Scanner("a b");
                Spliterator<?> it = stream(s, tokens).spliterator();
                it.tryAdvance(ScannerStreamBegins::add);
                s.hasNext();
                it.tryAdvance((Consumer<Object>) null);
            });
            attempt("two streams by turns", () -> {
                Scanner s = new Scanner("a b c d");
                Spliterator<?> one = stream(s, tokens).spliterator();
                Spliterator<?> two = stream(s, tokens).spliterator();
                one.tryAdvance(ScannerStreamBegins::add);
                two.tryAdvance(ScannerStreamBegins::add);
                one.tryAdvance(ScannerStreamBegins::add);
            });
            attempt("action throws, then another element", () -> {
                Scanner s = new Scanner("a b c d");
                Spliterator<?> it = stream(s, tokens).spliterator();
                try {
                    it.tryAdvance(t -> {
                        throw new IllegalArgumentException();
                    });
                } catch (IllegalArgumentException e) {
                    got.add("thrown");
                }
                it.tryAdvance(ScannerStreamBegins::add);
            });
        }
    }
}
