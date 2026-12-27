package java.security;

import java.io.Serializable;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** A collection of permissions. The subclass stores them and honours {@link #isReadOnly}. */
public abstract class PermissionCollection implements Serializable {
    private volatile boolean readOnly;

    public PermissionCollection() {}

    public abstract void add(Permission permission);

    public abstract boolean implies(Permission permission);

    public abstract Enumeration<Permission> elements();

    // Asked as the stream is made: isReadOnly(), elements(), asIterator(). The walk is the iterator's,
    // its own forEachRemaining included (fixture SecurityPermissionStreams).
    public Stream<Permission> elementsAsStream() {
        int traits = Spliterator.NONNULL;
        if (isReadOnly()) {
            traits |= Spliterator.IMMUTABLE;
        }
        Iterator<Permission> source = Objects.requireNonNull(elements().asIterator());
        Spliterator<Permission> walk = new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, traits) {
            @Override
            public boolean tryAdvance(Consumer<? super Permission> action) {
                Objects.requireNonNull(action);
                boolean more = source.hasNext();
                if (more) {
                    action.accept(source.next());
                }
                return more;
            }

            @Override
            public void forEachRemaining(Consumer<? super Permission> action) {
                source.forEachRemaining(Objects.requireNonNull(action));
            }
        };
        return StreamSupport.stream(walk, false);
    }

    public void setReadOnly() {
        readOnly = true;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    // elements() is asked before super.toString() asks hashCode() (fixture SecurityPermissions).
    @Override
    public String toString() {
        Enumeration<Permission> permissions = elements();
        StringBuilder text = new StringBuilder(super.toString()).append(" (\n");
        while (permissions.hasMoreElements()) {
            appendNext(text.append(' '), permissions);
        }
        return text.append(")\n").toString();
    }

    // A NoSuchElementException, from the enumeration or the element, leaves the line unfinished and
    // the walk goes on (fixture SecurityPermissions).
    private static void appendNext(StringBuilder text, Enumeration<Permission> from) {
        try {
            text.append(from.nextElement().toString()).append('\n');
        } catch (NoSuchElementException unfinished) {
            // Nothing is added.
        }
    }
}
