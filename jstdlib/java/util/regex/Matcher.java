package java.util.regex;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Spliterator;
import java.util.function.Function;
import java.util.stream.Stream;

/** Matches a Pattern against a character sequence, with the JDK's Matcher state rules. */
public final class Matcher implements MatchResult {
    private Pattern pattern;
    private CharSequence text;
    private final RegexMachine machine;

    /** Group spans of the current match, or null when there is none. */
    private int[] spans;
    /** The array recordMatch writes spans into, allocated by the first match. */
    private int[] spanBuffer;
    /** The bounds of a match whose spans usePattern cleared. */
    private int keptStart;
    private int keptEnd;
    /** Where the next find() starts. */
    private int searchFrom;
    /** Where the last successful match since a reset ended, or 0. */
    private int lastEnd;
    /** Whether a match has been attempted since the last reset. */
    private boolean attempted;
    /** Where appendReplacement copies from next. */
    private int appendFrom;

    Matcher(Pattern pattern, CharSequence text) {
        this.pattern = pattern;
        this.text = Objects.requireNonNull(text);
        this.machine = new RegexMachine(pattern.code, text);
        reset();
    }

    public Pattern pattern() {
        return pattern;
    }

    public MatchResult toMatchResult() {
        String snapshot = spans == null ? null : text.toString();
        return new Snapshot(snapshot, spans == null ? null : spans.clone(), pattern.code.groupCount,
                pattern.names(), spans == null ? 0 : start(), spans == null ? 0 : end());
    }

    public Matcher usePattern(Pattern newPattern) {
        if (newPattern == null) {
            throw new IllegalArgumentException("Pattern cannot be null");
        }
        pattern = newPattern;
        machine.usePattern(newPattern.code);
        if (spans != null) {
            // The match keeps its bounds, and every group, 0 included, forgets what it held.
            keptStart = start();
            keptEnd = end();
            spans = new int[2 * newPattern.code.groupCount + 2];
            Arrays.fill(spans, -1);
        }
        return this;
    }

    public Matcher reset() {
        machine.regionStart = 0;
        machine.regionEnd = text.length();
        spans = null;
        searchFrom = 0;
        lastEnd = 0;
        attempted = false;
        appendFrom = 0;
        return this;
    }

    public Matcher reset(CharSequence input) {
        text = Objects.requireNonNull(input);
        machine.text = input;
        return reset();
    }

    // --- Matching ---

    public boolean matches() {
        return anchored(true);
    }

    public boolean lookingAt() {
        return anchored(false);
    }

    private boolean anchored(boolean wholeRegion) {
        begin(machine.regionStart);
        int end = machine.matchAt(machine.regionStart, wholeRegion);
        if (end < 0) {
            return failed();
        }
        recordMatch();
        return true;
    }

    public boolean find() {
        int from = searchFrom;
        if (from < machine.regionStart) {
            from = machine.regionStart;
        }
        if (from > machine.regionEnd) {
            spans = null;
            return false;
        }
        begin(from);
        if (machine.findFrom(from) < 0) {
            return failed();
        }
        recordMatch();
        return true;
    }

    public boolean find(int start) {
        if (start < 0 || start > text.length()) {
            throw new IndexOutOfBoundsException("Illegal start index");
        }
        reset();
        searchFrom = start;
        return find();
    }

    /**
     * Sets up a match attempt from {@code from}. {@code \G} is where the last match ended; on the
     * first attempt after a reset it is where this one starts (fixture GAnchor).
     */
    private void begin(int from) {
        machine.hitEnd = false;
        machine.requireEnd = false;
        machine.previousEnd = attempted ? lastEnd : from;
        attempted = true;
    }

    /** By probe, the next find() starts where the last match ended, also an empty one (GAnchor). */
    private boolean failed() {
        spans = null;
        searchFrom = lastEnd;
        return false;
    }

    private void recordMatch() {
        int length = 2 * machine.program.groupCount + 2;
        if (spanBuffer == null || spanBuffer.length != length) {
            spanBuffer = new int[length];
        }
        System.arraycopy(machine.registers, 0, spanBuffer, 0, length);
        spans = spanBuffer;
        int start = spans[0];
        int end = spans[1];
        searchFrom = end == start ? end + 1 : end;
        lastEnd = end;
    }

    public boolean hitEnd() {
        return machine.hitEnd;
    }

    public boolean requireEnd() {
        return machine.requireEnd;
    }

    @Override
    public boolean hasMatch() {
        return spans != null;
    }

    // --- Regions ---

    public Matcher region(int start, int end) {
        if (start < 0 || start > text.length()) {
            throw new IndexOutOfBoundsException("start");
        }
        if (end < 0 || end > text.length()) {
            throw new IndexOutOfBoundsException("end");
        }
        if (start > end) {
            throw new IndexOutOfBoundsException("start > end");
        }
        reset();
        machine.regionStart = start;
        machine.regionEnd = end;
        searchFrom = start;
        return this;
    }

    public int regionStart() {
        return machine.regionStart;
    }

    public int regionEnd() {
        return machine.regionEnd;
    }

    public boolean hasTransparentBounds() {
        return machine.transparentBounds;
    }

    public Matcher useTransparentBounds(boolean b) {
        machine.transparentBounds = b;
        return this;
    }

    public boolean hasAnchoringBounds() {
        return machine.anchoringBounds;
    }

    public Matcher useAnchoringBounds(boolean b) {
        machine.anchoringBounds = b;
        return this;
    }

    // --- Groups ---

    private int[] matched() {
        if (spans == null) {
            throw new IllegalStateException("No match found");
        }
        return spans;
    }

    private int[] matchedGroup(int group) {
        int[] s = matched();
        if (group < 0 || group > pattern.code.groupCount) {
            throw new IndexOutOfBoundsException("No group " + group);
        }
        return s;
    }

    private int groupIndex(String name) {
        Objects.requireNonNull(name, "Group name");
        matched();
        Integer index = pattern.names().get(name);
        if (index == null) {
            throw new IllegalArgumentException("No group with name <" + name + ">");
        }
        return index;
    }

    @Override
    public int start() {
        int start = matched()[0];
        return start >= 0 ? start : keptStart;
    }

    @Override
    public int start(int group) {
        return matchedGroup(group)[2 * group];
    }

    @Override
    public int start(String name) {
        return start(groupIndex(name));
    }

    @Override
    public int end() {
        int end = matched()[1];
        return end >= 0 ? end : keptEnd;
    }

    @Override
    public int end(int group) {
        return matchedGroup(group)[2 * group + 1];
    }

    @Override
    public int end(String name) {
        return end(groupIndex(name));
    }

    @Override
    public String group() {
        return group(0);
    }

    @Override
    public String group(int group) {
        int[] s = matchedGroup(group);
        int start = s[2 * group];
        return start < 0 ? null : text.subSequence(start, s[2 * group + 1]).toString();
    }

    @Override
    public String group(String name) {
        return group(groupIndex(name));
    }

    @Override
    public int groupCount() {
        return pattern.code.groupCount;
    }

    @Override
    public Map<String, Integer> namedGroups() {
        return pattern.namedGroups();
    }

    // --- Replacement ---

    public static String quoteReplacement(String s) {
        if (s.indexOf('\\') < 0 && s.indexOf('$') < 0) {
            return s;
        }
        // The backslashes are doubled first, so that those put before a $ stay single.
        return s.replace("\\", "\\\\").replace("$", "\\$");
    }

    public Matcher appendReplacement(StringBuffer sb, String replacement) {
        StringBuilder out = new StringBuilder();
        appendReplacement(out, replacement);
        sb.append(out);
        return this;
    }

    public Matcher appendReplacement(StringBuilder sb, String replacement) {
        int start = start();
        int end = end();
        StringBuilder expanded = new StringBuilder();
        expand(replacement, expanded);
        sb.append(text, appendFrom, start).append(expanded);
        appendFrom = end;
        return this;
    }

    public StringBuffer appendTail(StringBuffer sb) {
        return sb.append(text, appendFrom, text.length());
    }

    public StringBuilder appendTail(StringBuilder sb) {
        return sb.append(text, appendFrom, text.length());
    }

    /** Appends `replacement` with $n, ${name} and backslash escapes resolved against the current match. */
    private void expand(String replacement, StringBuilder out) {
        int length = replacement.length();
        for (int i = 0; i < length; i++) {
            char c = replacement.charAt(i);
            if (c == '$') {
                i = appendReferenced(replacement, i + 1, out) - 1;
                continue;
            }
            if (c == '\\') {
                if (++i == length) {
                    throw new IllegalArgumentException("character to be escaped is missing");
                }
                c = replacement.charAt(i);
            }
            out.append(c);
        }
    }

    /**
     * Appends what the group referenced at {@code at}, just after a $, captured, and returns the
     * index after the reference.
     */
    private int appendReferenced(String replacement, int at, StringBuilder out) {
        int length = replacement.length();
        if (at == length) {
            throw new IllegalArgumentException("Illegal group reference: group index is missing");
        }
        String captured;
        int end = at + 1;
        if (replacement.charAt(at) == '{') {
            while (end < length && isNameChar(replacement.charAt(end))) {
                end++;
            }
            if (end == at + 1) {
                throw new IllegalArgumentException("named capturing group has 0 length name");
            }
            if (end == length || replacement.charAt(end) != '}') {
                throw new IllegalArgumentException("named capturing group is missing trailing '}'");
            }
            String name = replacement.substring(at + 1, end++);
            if (name.charAt(0) <= '9') {
                throw new IllegalArgumentException(
                        "capturing group name {" + name + "} starts with digit character");
            }
            if (!pattern.names().containsKey(name)) {
                // In braces, as it is written in a replacement; group(String) uses angle brackets.
                throw new IllegalArgumentException("No group with name {" + name + "}");
            }
            captured = group(name);
        } else {
            int number = replacement.charAt(at) - '0';
            if (number < 0 || number > 9) {
                throw new IllegalArgumentException("Illegal group reference");
            }
            // Further digits belong to the number while it still names a group.
            for (; end < length; end++) {
                int digit = replacement.charAt(end) - '0';
                if (digit < 0 || digit > 9 || 10 * number + digit > groupCount()) {
                    break;
                }
                number = 10 * number + digit;
            }
            captured = group(number);
        }
        if (captured != null) {
            out.append(captured);
        }
        return end;
    }

    private static boolean isNameChar(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
    }

    public String replaceAll(String replacement) {
        // Only a match reads the replacement, so null passes without one (fixture PlainSplit).
        return replaceAll(r -> replacement);
    }

    public String replaceAll(Function<MatchResult, String> replacer) {
        Objects.requireNonNull(replacer);
        reset();
        if (!find()) {
            return text.toString();
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        do {
            appendReplacement(sb, replacer.apply(this));
        } while (find());
        return appendTail(sb).toString();
    }

    public String replaceFirst(String replacement) {
        Objects.requireNonNull(replacement);
        return replaceFirst(r -> replacement);
    }

    public String replaceFirst(Function<MatchResult, String> replacer) {
        Objects.requireNonNull(replacer);
        reset();
        if (!find()) {
            return text.toString();
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        appendReplacement(sb, replacer.apply(this));
        return appendTail(sb).toString();
    }

    public Stream<MatchResult> results() {
        List<MatchResult> all = new ArrayList<>();
        while (find()) {
            all.add(toMatchResult());
        }
        return Stream.__jrtFromIterator(all::iterator, Spliterator.ORDERED | Spliterator.NONNULL);
    }

    @Override
    public String toString() {
        // By probe, nothing after usePattern, which forgets group 0 (fixture MatcherState).
        String last = spans == null ? null : group();
        return "java.util.regex.Matcher[pattern=" + pattern + " region=" + regionStart() + "," + regionEnd()
                + " lastmatch=" + (last == null ? "" : last) + "]";
    }

    /** What toMatchResult returns: the match frozen over a copy of the text. */
    private record Snapshot(String text, int[] spans, int groupCount, Map<String, Integer> names,
            int from, int to) implements MatchResult {
        private int[] matched(int group) {
            if (spans == null) {
                throw new IllegalStateException("No match found");
            }
            if (group < 0 || group > groupCount) {
                throw new IndexOutOfBoundsException("No group " + group);
            }
            return spans;
        }

        @Override
        public int start() {
            matched(0);
            return from;
        }

        @Override
        public int start(int group) {
            return matched(group)[2 * group];
        }

        @Override
        public int end() {
            matched(0);
            return to;
        }

        @Override
        public int end(int group) {
            return matched(group)[2 * group + 1];
        }

        @Override
        public String group() {
            return group(0);
        }

        @Override
        public String group(int group) {
            int start = matched(group)[2 * group];
            return start < 0 ? null : text.substring(start, spans[2 * group + 1]);
        }

        @Override
        public int groupCount() {
            return groupCount;
        }

        @Override
        public Map<String, Integer> namedGroups() {
            return java.util.Collections.unmodifiableMap(names);
        }

        @Override
        public boolean hasMatch() {
            return spans != null;
        }
    }
}
