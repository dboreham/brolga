package java.text;

import java.util.ArrayList;
import java.util.List;

/**
 * Part of a message pattern as pieces that stand in quotes or not. Neighbours in the same state are
 * one piece, so two quotations never touch and read as an apostrophe.
 */
final class QuotedPattern {
    /** Not a record, whose equals, hashCode and toString would be linked into every user. */
    private static final class Piece {
        final StringBuilder text;
        final boolean quoted;

        Piece(String text, boolean quoted) {
            this.text = new StringBuilder(text);
            this.quoted = quoted;
        }
    }

    private final List<Piece> pieces = new ArrayList<>();

    /** Adds literal text: braces stand in quotes, and an apostrophe is written as two. */
    void addText(String text) {
        int open = find(text, '{', 0);
        int close = find(text, '}', 0);
        int apostrophe = find(text, '\'', 0);
        int start = 0;
        while (start < text.length()) {
            int at = Math.min(apostrophe, Math.min(open, close));
            add(text.substring(start, at), false);
            if (at == text.length()) {
                return;
            }
            if (at == apostrophe) {
                addApostrophe();
                apostrophe = find(text, '\'', at + 1);
            } else {
                add(text.substring(at, at + 1), true);
                if (at == open) {
                    open = find(text, '{', at + 1);
                } else {
                    close = find(text, '}', at + 1);
                }
            }
            start = at + 1;
        }
    }

    /** Adds a subformat's pattern, which keeps what it quotes and reads the same. */
    void addSubformatPattern(String pattern) {
        boolean quoted = false;
        int start = 0;
        for (int at = pattern.indexOf('\''); at >= 0; at = pattern.indexOf('\'', start)) {
            addPart(pattern.substring(start, at), quoted);
            if (pattern.startsWith("''", at)) {
                addApostrophe();
                start = at + 2;
            } else {
                quoted = !quoted;
                start = at + 1;
            }
        }
        addPart(pattern.substring(start), quoted);
    }

    void writeTo(StringBuffer buffer) {
        for (Piece piece : pieces) {
            if (piece.quoted) {
                buffer.append('\'').append(piece.text).append('\'');
            } else {
                buffer.append(piece.text);
            }
        }
    }

    /** Where {@code c} is next, or the length of {@code text}. */
    private static int find(String text, char c, int from) {
        int at = text.indexOf(c, from);
        return at < 0 ? text.length() : at;
    }

    private void addPart(String part, boolean quoted) {
        if (quoted) {
            add(part, true);
        } else {
            addText(part);
        }
    }

    /** Two apostrophes read as one in quotes and outside, so they join the piece before. */
    private void addApostrophe() {
        if (pieces.isEmpty()) {
            add("''", false);
        } else {
            pieces.get(pieces.size() - 1).text.append("''");
        }
    }

    private void add(String text, boolean quoted) {
        if (text.isEmpty()) {
            return;
        }
        if (!pieces.isEmpty() && pieces.get(pieces.size() - 1).quoted == quoted) {
            pieces.get(pieces.size() - 1).text.append(text);
        } else {
            pieces.add(new Piece(text, quoted));
        }
    }
}
