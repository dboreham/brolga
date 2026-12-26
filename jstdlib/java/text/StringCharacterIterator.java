package java.text;

import java.util.Objects;

/** A character iterator over a range of a string. */
public final class StringCharacterIterator implements CharacterIterator {
    private String string;
    private int start;
    private int stop;
    private int cursor;

    public StringCharacterIterator(String string) {
        this(string, 0);
    }

    public StringCharacterIterator(String string, int cursor) {
        this(string, 0, string.length(), cursor);
    }

    public StringCharacterIterator(String string, int start, int stop, int cursor) {
        Objects.requireNonNull(string, "text must not be null");
        if (start < 0 || start > stop || stop > string.length()) {
            throw new IllegalArgumentException("Invalid substring range");
        }
        if (cursor < start || cursor > stop) {
            throw new IllegalArgumentException("Invalid position");
        }
        this.string = string;
        this.start = start;
        this.stop = stop;
        this.cursor = cursor;
    }

    public void setText(String string) {
        this.string = Objects.requireNonNull(string);
        start = 0;
        stop = string.length();
        cursor = 0;
    }

    @Override
    public char first() {
        cursor = start;
        return current();
    }

    @Override
    public char last() {
        cursor = stop > start ? stop - 1 : stop;
        return current();
    }

    @Override
    public char setIndex(int p) {
        if (p < start || p > stop) {
            throw new IllegalArgumentException("Invalid index");
        }
        cursor = p;
        return current();
    }

    @Override
    public char current() {
        return cursor >= start && cursor < stop ? string.charAt(cursor) : DONE;
    }

    @Override
    public char next() {
        // One up, but not past the end, where current() answers DONE.
        cursor = Math.min(cursor + 1, stop);
        return current();
    }

    @Override
    public char previous() {
        // At the first index the step is refused and the index stays.
        if (cursor == start) {
            return DONE;
        }
        cursor--;
        return current();
    }

    @Override
    public int getBeginIndex() {
        return start;
    }

    @Override
    public int getEndIndex() {
        return stop;
    }

    @Override
    public int getIndex() {
        return cursor;
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj || (obj instanceof StringCharacterIterator other && string.equals(other.string)
                && start == other.start && stop == other.stop && cursor == other.cursor);
    }

    @Override
    public int hashCode() {
        return string.hashCode() ^ start ^ stop ^ cursor;
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }
}
