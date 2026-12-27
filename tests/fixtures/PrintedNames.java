import java.text.MessageFormat;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.util.AbstractCollection;
import java.util.Iterator;

/**
 * Traces that the program prints and that end a thread, through each kind of method that the
 * library has of its own: a variant of a call, a helper, a step and a step below a method.
 */
public class PrintedNames {
    static final class Walked extends AbstractCollection<String> {
        public Iterator<String> iterator() {
            throw new IllegalStateException();
        }

        public int size() {
            return 1;
        }
    }

    static void variant() {
        "a".matches("(");
    }

    static void helper() {
        new MessageFormat("{0}").applyPattern("{");
    }

    static void stepBelow() {
        new Walked().stream().forEach(x -> {});
    }

    static final class Temporal implements TemporalAccessor {
        public boolean isSupported(TemporalField field) {
            throw new IllegalStateException();
        }

        public long getLong(TemporalField field) {
            return 0;
        }
    }

    static void step() {
        String.format("%tH", new Temporal());
    }

    public static void main(String[] args) throws InterruptedException {
        Runnable[] calls = {
            PrintedNames::variant, PrintedNames::helper, PrintedNames::stepBelow, PrintedNames::step
        };
        for (Runnable call : calls) {
            try {
                call.run();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }
        for (Runnable call : calls) {
            var thread = new Thread(call, "uncaught");
            thread.start();
            thread.join();
        }
        variant();
    }
}
