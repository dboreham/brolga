package java.lang;

import java.util.HashMap;
import java.util.Objects;

/**
 * A value for each class, computed when it is first asked for. The documentation of the JDK's
 * class gives the order of {@code get}, {@code computeValue} and {@code remove}.
 */
public abstract class ClassValue<T> {
    // No class is ever unloaded, so only remove takes a value away.
    private final HashMap<Class<?>, Association> associations = new HashMap<>();

    protected ClassValue() {
    }

    protected abstract T computeValue(Class<?> type);

    @SuppressWarnings("unchecked")
    public T get(Class<?> type) {
        Objects.requireNonNull(type);
        while (true) {
            Association association;
            int removalsBefore;
            synchronized (associations) {
                association = associations.computeIfAbsent(type, key -> new Association());
                if (association.present) {
                    return (T) association.value;
                }
                removalsBefore = association.removals;
            }
            T value = computeValue(type);
            synchronized (associations) {
                // A recursive call, or another thread, may have set it first (fixture
                // ClassValues).
                if (association.present) {
                    return (T) association.value;
                }
                // A value computed across another thread's remove is computed again. This
                // thread's own remove is before the end of its computation already.
                if (association.removals == removalsBefore
                        || association.remover == Thread.currentThread()) {
                    association.value = value;
                    association.present = true;
                    return value;
                }
            }
        }
    }

    public void remove(Class<?> type) {
        Objects.requireNonNull(type);
        synchronized (associations) {
            Association association = associations.get(type);
            if (association != null) {
                association.present = false;
                association.value = null;
                association.removals++;
                association.remover = Thread.currentThread();
            }
        }
    }

    /** What is known of one class: its value, and the removals a computation must notice. */
    private static final class Association {
        boolean present;
        Object value;
        int removals;
        Thread remover;
    }
}
