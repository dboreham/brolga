package brolga.internal;

import java.util.ArrayList;

/** Cuts text at one char without the regex engine, which {@code String.split} would link. */
public final class Pieces {
    private Pieces() {
    }

    /**
     * What {@code text.split} gives for the literal {@code separator} and no limit: the whole text
     * if it has none, else the stretches between them without the empty ones at the end.
     */
    public static String[] of(String text, char separator) {
        int at = text.indexOf(separator);
        if (at < 0) {
            return new String[] {text};
        }
        ArrayList<String> pieces = new ArrayList<>();
        int start = 0;
        while (at >= 0) {
            pieces.add(text.substring(start, at));
            start = at + 1;
            at = text.indexOf(separator, start);
        }
        pieces.add(text.substring(start));
        int count = pieces.size();
        while (count > 0 && pieces.get(count - 1).isEmpty()) {
            count--;
        }
        return pieces.subList(0, count).toArray(new String[0]);
    }
}
