package java.util;

import brolga.internal.LocaleSupport;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.ReadableByteChannel;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Splits text into tokens and lines, parses numbers from them and searches it for patterns. The
 * behaviour follows the JDK API documentation and what the programs {@code Scanner*.java} under
 * {@code tests/probes} and {@code tests/fixtures} print on the JVM.
 *
 * <p>Characters read from the source wait in a buffer until a call takes them. The scanner asks
 * the source for more only when the buffer cannot settle the current call, and then makes one read
 * call, which returns what the source has ready. So a program that prints a prompt and then reads
 * a line from {@code System.in} blocks only for that line, as on the JVM.
 *
 * <p>Numbers use the US English forms, which is this library's only locale: an optional sign,
 * digits with optional groups of three after a comma, a point, an exponent, a hexadecimal
 * floating-point form, {@code NaN} and {@code Infinity}. When the scanner's locale is one the
 * library has no data for, a number written with separators throws, since the locale decides what
 * it means.
 *
 * <p>{@link #match} differs from the JVM's in two ways. The result has no groups after a number
 * method, and positions count from the start of the input, also after the buffer has dropped
 * input.
 */
public final class Scanner implements Iterator<String>, Closeable {
    private static final String WHITESPACE = "\\p{javaWhitespace}+";

    /** Where characters come from, or null for a string source, which starts at end of input. */
    private Readable source;

    /**
     * Characters read and not yet consumed are {@code buf[start..end)}. The ones before them are
     * input already consumed, which a lookbehind can still see.
     */
    private char[] buf;
    private int start;
    private int end;
    private boolean endOfInput;
    private boolean closed;
    private IOException lastException;

    /**
     * The delimiter, or null for the default, Java whitespace. The default is scanned without the
     * regex engine, so a program that never sets a delimiter does not compile it.
     */
    private Pattern delimiter;

    /** How far past {@link #start} the current token search has passed delimiters. */
    private int passed;

    /** The token {@link #findToken} found: {@code buf[tokenStart..tokenEnd)}. */
    private int tokenStart;
    private int tokenEnd;

    /**
     * The default format locale when the scanner was made or last reset, in which the JVM reads
     * numbers.
     */
    private Locale locale = Locale.getDefault(Locale.Category.FORMAT);
    private boolean knowsSeparators = LocaleSupport.hasScannerSeparators(locale);
    private int radix = 10;

    /** Set by {@code useDelimiter((Pattern) null)}, after which no token can be read. */
    private boolean noDelimiter;

    /*
     * What the last successful hasNext with a pattern or a type found, or hasNextLine. A next
     * that asks for the same thing returns it and moves the position to its end, even backwards,
     * and leaves match() as it was. A call that searches the input drops it, and so does a
     * tokens() stream that takes a token. hasNext() with no argument and a findAll() stream keep
     * it, until the buffer has to make room. The positions count from the start of the input.
     */
    private Pattern foundPattern;
    private int foundKind;
    private int foundRadix;
    private String foundNumber;
    private int foundStart;
    private int foundEnd;
    private boolean foundLine;

    /** Where the input goes on after a kept line and its separator. */
    private int foundResume;

    /*
     * The radix of the latest number method, 10 for a decimal type. A remembered integer is
     * returned only to a call that asks for this radix.
     */
    private int lastRadix = 10;

    private static final int BYTE = 1;
    private static final int SHORT = 2;
    private static final int INT = 3;
    private static final int LONG = 4;
    private static final int BIG_INTEGER = 5;
    private static final int FLOAT = 6;
    private static final int DOUBLE = 7;
    private static final int BIG_DECIMAL = 8;

    /** The last pattern compiled for hasNext(String) or next(String), which then share it. */
    private Pattern compiled;

    /** What the findAll streams search for. */
    private Pattern streamPattern;

    /** The number of characters dropped from the front of {@link #buf}. */
    private int dropped;

    /** The pattern match that {@link #match} reports, or null when the last match is not one. */
    private Matcher matched;

    /** The token or line that {@link #match} reports is at {@code buf[matchStart..matchEnd)}. */
    private int matchStart = -1;
    private int matchEnd;

    /** Where a line's separator starts, or -1 for a token, which has no groups. */
    private int matchSeparator;

    /** Counts the calls that a stream of this scanner does not allow while it runs. */
    private int modCount;

    public Scanner(Readable source) {
        this.source = Objects.requireNonNull(source, "source");
        this.buf = new char[1024];
    }

    public Scanner(InputStream source) {
        this(new InputStreamReader(Objects.requireNonNull(source)));
    }

    public Scanner(InputStream source, String charsetName) {
        this(source, charsetFor(Objects.requireNonNull(charsetName, "charsetName")));
    }

    public Scanner(InputStream source, Charset charset) {
        this(new InputStreamReader(Objects.requireNonNull(source), charset));
    }

    public Scanner(String source) {
        this.buf = Objects.requireNonNull(source).toCharArray();
        this.end = buf.length;
        this.endOfInput = true;
    }

    public Scanner(File source) throws FileNotFoundException {
        this(new FileInputStream(source));
    }

    public Scanner(File source, String charsetName) throws FileNotFoundException {
        this(open(Objects.requireNonNull(source), plainCharsetFor(charsetName)));
    }

    public Scanner(File source, Charset charset) throws IOException {
        this(open(Objects.requireNonNull(source), Objects.requireNonNull(charset, "charset")));
    }

    public Scanner(Path source) throws IOException {
        this(Files.newInputStream(source));
    }

    public Scanner(Path source, String charsetName) throws IOException {
        this(open(Objects.requireNonNull(source),
                charsetFor(Objects.requireNonNull(charsetName, "charsetName"))));
    }

    public Scanner(Path source, Charset charset) throws IOException {
        this(open(Objects.requireNonNull(source), Objects.requireNonNull(charset, "charset")));
    }

    public Scanner(ReadableByteChannel source) {
        this(source, Charset.defaultCharset());
    }

    public Scanner(ReadableByteChannel source, String charsetName) {
        this(Objects.requireNonNull(source, "source"), plainCharsetFor(charsetName));
    }

    public Scanner(ReadableByteChannel source, Charset charset) {
        this(new InputStreamReader(new ChannelStream(Objects.requireNonNull(source, "source")),
                Objects.requireNonNull(charset, "charset")));
    }

    private static Reader open(File file, Charset charset) throws FileNotFoundException {
        return new InputStreamReader(new FileInputStream(file), charset);
    }

    private static Reader open(Path file, Charset charset) throws IOException {
        return new InputStreamReader(Files.newInputStream(file), charset);
    }

    private static Charset charsetFor(String name) {
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** As {@link #charsetFor}, for the constructors whose exception carries only the name. */
    private static Charset plainCharsetFor(String name) {
        Objects.requireNonNull(name, "charsetName");
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            // By probe, an illegal name and an unsupported one are both reported by the name alone.
            throw new IllegalArgumentException(name);
        }
    }

    /** A channel as an input stream, with one read of the channel for each read of the stream. */
    private static final class ChannelStream extends InputStream {
        private final ReadableByteChannel channel;

        ChannelStream(ReadableByteChannel channel) {
            this.channel = channel;
        }

        @Override
        public int read(byte[] bytes, int off, int len) throws IOException {
            ByteBuffer target = ByteBuffer.wrap(bytes, off, len);
            int n;
            // A read that transfers nothing is tried again, as the JVM does.
            do {
                n = channel.read(target);
            } while (n == 0 && len > 0);
            return n;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    // --- Configuration ---

    public Pattern delimiter() {
        if (noDelimiter) {
            return null;
        }
        return delimiter != null ? delimiter : Pattern.compile(WHITESPACE);
    }

    public Scanner useDelimiter(Pattern pattern) {
        modCount++;
        delimiter = pattern;
        noDelimiter = pattern == null;
        return this;
    }

    public Scanner useDelimiter(String pattern) {
        return useDelimiter(Pattern.compile(pattern));
    }

    public Scanner reset() {
        forget();
        modCount++;
        delimiter = null;
        noDelimiter = false;
        locale = Locale.getDefault(Locale.Category.FORMAT);
        knowsSeparators = LocaleSupport.hasScannerSeparators(locale);
        radix = 10;
        return this;
    }

    public Locale locale() {
        return locale;
    }

    public Scanner useLocale(Locale newLocale) {
        if (!newLocale.equals(locale)) {
            modCount++;
        }
        locale = newLocale;
        knowsSeparators = LocaleSupport.hasScannerSeparators(locale);
        return this;
    }

    public int radix() {
        return radix;
    }

    public Scanner useRadix(int newRadix) {
        checkRadix(newRadix);
        if (newRadix != radix) {
            modCount++;
        }
        radix = newRadix;
        return this;
    }

    private static int checkRadix(int radix) {
        if (radix < Character.MIN_RADIX || radix > Character.MAX_RADIX) {
            throw new IllegalArgumentException("radix:" + radix);
        }
        return radix;
    }

    public IOException ioException() {
        return lastException;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (source instanceof Closeable c) {
            try {
                c.close();
            } catch (IOException e) {
                lastException = e;
            }
        }
        source = null;
    }

    @Override
    public String toString() {
        // A program links this when it makes a Scanner and calls toString on any object, so it
        // is one concatenation of strings.
        String shown = noDelimiter ? "null" : delimiter == null ? WHITESPACE : delimiter.pattern();
        boolean matchValid = matched != null || matchStart >= 0;
        boolean sourceClosed = closed || source != null && endOfInput;
        String forms = knowsSeparators
                ? "[group separator=\\x{2c}][decimal separator=\\x{2e}][positive prefix=]"
                        + "[negative prefix=\\Q-\\E][positive suffix=][negative suffix=]"
                        + "[NaN string=\\QNaN\\E][infinity string=\\Q\u221e\\E]"
                : "";
        return "java.util.Scanner[delimiters=" + shown
                + "][position=" + Integer.toString(dropped + start)
                + "][match valid=" + (matchValid ? "true" : "false")
                + "][need input=false][source closed=" + (sourceClosed ? "true" : "false")
                + "][skipped=false]" + forms;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Scanner closed");
        }
    }

    /**
     * The check of a next method for a type. On a closed scanner it drops what hasNextLine kept
     * before it throws, as the JDK's does. next() and hasNext() leave that.
     */
    private void ensureOpenForType() {
        if (closed) {
            forget();
        }
        ensureOpen();
    }

    // --- Input ---

    /**
     * Makes one read call on the source and appends what it returns. At end of input, or when the
     * source throws, sets {@link #endOfInput}; the exception is kept for {@link #ioException}.
     */
    private void readMore() {
        if (end == buf.length) {
            makeRoom();
        }
        // What the source put here counts, whatever it returns and even if it then fails.
        CharBuffer space = CharBuffer.wrap(buf, end, buf.length - end);
        try {
            endOfInput = source.read(space) == -1;
        } catch (IOException e) {
            lastException = e;
            endOfInput = true;
        } finally {
            end = Math.max(end, space.position());
        }
    }

    /**
     * Drops the consumed characters when they fill a quarter of the buffer, and grows it otherwise.
     * One consumed character always stays, so {@code ^} does not match where the input goes on.
     */
    private void makeRoom() {
        forget();
        if (start <= buf.length / 4) {
            int twice = buf.length * 2;
            // By probe the JVM's scanner gives up where doubling leaves int, with these words.
            if (twice < 0) {
                throw new IllegalArgumentException("capacity < 0: (" + twice + " < 0)");
            }
            buf = Arrays.copyOf(buf, twice);
            return;
        }
        int gone = start - 1;
        System.arraycopy(buf, gone, buf, 0, end - gone);
        dropped += gone;
        end -= gone;
        tokenStart -= gone;
        tokenEnd -= gone;
        start = 1;
    }

    // --- Matches ---

    private void clearMatch() {
        matched = null;
        matchStart = -1;
    }

    private void markToken() {
        if (tokenStart < 0) {
            return;
        }
        matchStart = tokenStart;
        matchEnd = tokenEnd;
        matchSeparator = -1;
    }

    /** Records the line that starts at {@link #start}, whose separator is at {@code sep} or -1. */
    private void markLine(int sep) {
        matchStart = start;
        matchSeparator = sep < 0 ? end : sep;
        matchEnd = matchSeparator;
        if (sep >= 0) {
            matchEnd = buf[sep] == '\r' && sep + 1 < end && buf[sep + 1] == '\n' ? sep + 2 : sep + 1;
        }
    }

    /**
     * A copy of the last match, which later calls on the scanner leave alone. By the probe
     * {@code ScannerMatchResult}, a token found without a pattern has no groups, and a line has one,
     * for its separator. By the probe {@code ScannerMatchGroups}, a closed scanner with no match
     * reports that and not that it is closed.
     */
    public MatchResult match() {
        if (matched != null) {
            Capture[] captures = new Capture[matched.groupCount() + 1];
            for (int group = 0; group < captures.length; group++) {
                int from = matched.start(group);
                captures[group] = from < 0 ? Capture.NONE : capture(from, matched.end(group));
            }
            return new Snapshot(matched.namedGroups(), captures);
        }
        if (matchStart < 0) {
            throw new IllegalStateException("No match result available");
        }
        Capture whole = capture(matchStart, matchEnd);
        if (matchSeparator < 0) {
            return new Snapshot(Map.of(), whole);
        }
        Capture separator =
                matchSeparator < matchEnd ? capture(matchSeparator, matchEnd) : Capture.NONE;
        return new Snapshot(Map.of(), whole, separator);
    }

    /** Copies {@code buf[from..to)} and notes where in the whole input it starts. */
    private Capture capture(int from, int to) {
        return new Capture(new String(buf, from, to - from), dropped + from);
    }

    /** One group of a match. A group that took no part has no text and starts at -1. */
    private record Capture(String text, int start) {
        static final Capture NONE = new Capture(null, -1);

        int end() {
            return text == null ? -1 : start + text.length();
        }
    }

    /**
     * What {@link Scanner#match} returns: group zero and then the capturing groups. It is not a
     * record, since by the probe {@code ScannerMatchResult} two results of one match are unequal.
     */
    private static final class Snapshot implements MatchResult {
        private final Map<String, Integer> names;
        private final Capture[] captures;

        Snapshot(Map<String, Integer> names, Capture... captures) {
            this.names = names;
            this.captures = captures;
        }

        @Override
        public boolean hasMatch() {
            return true;
        }

        @Override
        public int groupCount() {
            return captures.length - 1;
        }

        /** The words of the refusal are those of the probe {@code ScannerMatchResult}. */
        private Capture at(int group) {
            if (group < 0 || group >= captures.length) {
                throw new IndexOutOfBoundsException("No group " + group);
            }
            return captures[group];
        }

        @Override
        public String group(int group) {
            return at(group).text();
        }

        @Override
        public int start(int group) {
            return at(group).start();
        }

        @Override
        public int end(int group) {
            return at(group).end();
        }

        @Override
        public String group() {
            return group(0);
        }

        @Override
        public int start() {
            return start(0);
        }

        @Override
        public int end() {
            return end(0);
        }

        @Override
        public Map<String, Integer> namedGroups() {
            return names;
        }

        // The methods by name are defined here because the probe ScannerMatchResult has a null
        // name refused as such, which this library's default methods do not do.
        private int number(String name) {
            Objects.requireNonNull(name, "Group name");
            Integer group = names.get(name);
            if (group == null) {
                throw new IllegalArgumentException("No group with name <" + name + ">");
            }
            return group;
        }

        @Override
        public String group(String name) {
            return group(number(name));
        }

        @Override
        public int start(String name) {
            return start(number(name));
        }

        @Override
        public int end(String name) {
            return end(number(name));
        }
    }

    // --- Tokens ---

    /**
     * Finds the next token without consuming it and records it in {@link #tokenStart} and
     * {@link #tokenEnd}. One delimiter before the token is skipped, so a delimiter that can match
     * a single character yields an empty token between two adjacent matches. Returns false at end
     * of input.
     */
    private boolean findToken() {
        startToken();
        return readToken();
    }

    /** What every call that looks for a token does first. */
    private void startToken() {
        ensureOpen();
        if (noDelimiter) {
            throw new IllegalArgumentException("Pattern cannot be null");
        }
        modCount++;
        clearMatch();
        passed = 0;
    }

    /** Reads until the buffer holds the whole next token. Returns false when there is none. */
    private boolean readToken() {
        while (true) {
            boolean found = delimiter == null ? findWhitespaceToken() : findDelimitedToken();
            if (found) {
                return true;
            }
            if (endOfInput) {
                return false;
            }
            readMore();
        }
    }

    /**
     * Finds a token between runs of Java whitespace in the buffer. Returns false when the buffer
     * holds no whole token yet; at end of input, the last token ends where the input does.
     */
    private boolean findWhitespaceToken() {
        int i = start;
        while (i < end && Character.isWhitespace(buf[i])) {
            i++;
        }
        if (i == end) {
            return false;
        }
        int j = i;
        while (j < end && !Character.isWhitespace(buf[j])) {
            j++;
        }
        if (j == end && !endOfInput) {
            return false;
        }
        tokenStart = i;
        tokenEnd = j;
        return true;
    }

    /**
     * Finds a token ended by the delimiter pattern. A match that reaches the end of the buffer
     * before input ends could change with more input, so it does not count yet. The delimiter in
     * front of the token is passed once, and a later read does not match it again.
     */
    private boolean findDelimitedToken() {
        Matcher m = delimiterMatcher();
        if (passed == 0 && !passDelimiter(m)) {
            return false;
        }
        int from = start + passed;
        // No token starts at the end of the buffer, even where the delimiter can match empty.
        if (from == end) {
            return false;
        }
        m.region(from, end);
        boolean ends = m.find();
        // A delimiter may match without consuming the first character of a token.
        while (ends && m.start() == from && m.end() == from) {
            ends = m.find();
        }
        if (ends && (endOfInput || !m.requireEnd())) {
            tokenStart = from;
            tokenEnd = m.start();
            return true;
        }
        if (!endOfInput) {
            return false;
        }
        tokenStart = from;
        tokenEnd = end;
        return true;
    }

    private Matcher delimiterMatcher() {
        return delimiter.matcher(new Chars()).useTransparentBounds(true).useAnchoringBounds(false);
    }

    /**
     * Skips delimiter input that stands {@link #passed} characters into the buffer, and counts it
     * in {@link #passed}. Returns false when more input has to be read first.
     *
     * <p>A match is used once more input could not change it, which {@link Matcher#hitEnd} tells,
     * or input has ended. Where nothing matches there is nothing to wait for, even if a delimiter
     * could still form: by the probe {@code ScannerDelimiterPieces} the JVM, given {@code abc|b}
     * and then {@code ab}, takes {@code a} as a token.
     */
    private boolean passDelimiter(Matcher m) {
        m.region(start + passed, end);
        if (!m.lookingAt()) {
            return true;
        }
        if (m.hitEnd() && !endOfInput) {
            return false;
        }
        passed = m.end() - start;
        return true;
    }

    /**
     * Whether {@link #hasNext()} can answer true from what has been read: a character stands after
     * the delimiter input. With a delimiter pattern, each call skips one more match of it, so
     * {@code hasNext} passes one with each read, as the probe {@code ScannerDelimiterPieces} shows.
     */
    private boolean tokenHasBegun() {
        if (delimiter != null) {
            return passDelimiter(delimiterMatcher()) && start + passed < end;
        }
        for (int i = start; i < end; i++) {
            if (!Character.isWhitespace(buf[i])) {
                return true;
            }
        }
        return false;
    }

    /** The scanner's unconsumed buffer as a char sequence, indexed like {@link #buf}. */
    private final class Chars implements CharSequence {
        @Override
        public int length() {
            return end;
        }

        @Override
        public char charAt(int index) {
            return buf[index];
        }

        @Override
        public CharSequence subSequence(int from, int to) {
            return new String(buf, from, to - from);
        }

        @Override
        public String toString() {
            return new String(buf, 0, end);
        }
    }

    private String token() {
        return new String(buf, tokenStart, tokenEnd - tokenStart);
    }

    /**
     * The next token, not consumed. The delimiters in front of it are consumed, so a caller that
     * rejects the token leaves the scanner at it. At end of input, consumes the delimiters left
     * and throws NoSuchElementException.
     */
    private String peekToken() {
        ensureOpen();
        forget();
        if (!findToken()) {
            start = end;
            throw new NoSuchElementException();
        }
        start = tokenStart;
        return token();
    }

    private void consumeToken() {
        markToken();
        start = tokenEnd;
    }

    /** Answers as soon as a token has begun, so it can return before the token has all arrived. */
    @Override
    public boolean hasNext() {
        startToken();
        while (!tokenHasBegun()) {
            if (endOfInput) {
                return false;
            }
            readMore();
        }
        return true;
    }

    @Override
    public String next() {
        String t = peekToken();
        consumeToken();
        return t;
    }

    private void forget() {
        foundPattern = null;
        foundLine = false;
        foundKind = 0;
    }

    /** Records where the token a hasNext accepted stands. */
    private void found(Pattern pattern) {
        foundPattern = pattern;
        foundLine = false;
        foundStart = dropped + tokenStart;
        foundEnd = dropped + tokenEnd;
    }

    private boolean foundNumber(int kind, int radix, String form) {
        found(null);
        foundKind = kind;
        foundRadix = radix;
        foundNumber = form;
        return true;
    }

    /**
     * A token of the right form whose value does not fit. The JDK takes its position and keeps the
     * value it remembered before.
     */
    private boolean outOfRange() {
        found(null);
        return false;
    }

    private boolean notFound() {
        foundPattern = null;
        foundLine = false;
        return false;
    }

    /**
     * Makes what a hasNext found the current token and returns its text. The token has no start,
     * so that consuming it records no match. Only a pattern or a line counts as a use of the
     * scanner that a stream detects.
     */
    private String takeFound() {
        tokenStart = foundStart - dropped;
        tokenEnd = foundEnd - dropped;
        String text = token();
        tokenStart = -1;
        forget();
        return text;
    }

    private Pattern compile(String pattern) {
        if (compiled == null || !compiled.pattern().equals(pattern)) {
            compiled = Pattern.compile(pattern);
        }
        return compiled;
    }

    public boolean hasNext(String pattern) {
        return hasNext(compile(pattern));
    }

    public String next(String pattern) {
        return next(compile(pattern));
    }

    public boolean hasNext(Pattern pattern) {
        ensureOpen();
        Objects.requireNonNull(pattern);
        if (!findToken() || !matchesToken(pattern)) {
            return notFound();
        }
        found(pattern);
        return true;
    }

    public String next(Pattern pattern) {
        ensureOpen();
        Objects.requireNonNull(pattern);
        String t;
        if (pattern == foundPattern) {
            t = takeFound();
            modCount++;
        } else {
            t = peekToken();
            if (!matchesToken(pattern)) {
                throw new InputMismatchException();
            }
        }
        consumeToken();
        return t;
    }

    private boolean matchesToken(Pattern pattern) {
        Matcher m = matcher(pattern, tokenStart, tokenEnd);
        if (!m.matches()) {
            return false;
        }
        matched = m;
        return true;
    }

    @Override
    public void remove() {
        throw new UnsupportedOperationException();
    }

    // --- Lines ---

    /**
     * The index of the next line separator at or after {@link #start}, or -1 if the buffer holds
     * none yet. A carriage return at the end of the buffer waits for more input, since a line
     * feed may follow it.
     */
    private int findLineEnd() {
        modCount++;
        ensureOpen();
        forget();
        clearMatch();
        while (true) {
            for (int i = start; i < end; i++) {
                char c = buf[i];
                if (c == '\n' || c == '\u2028' || c == '\u2029' || c == '\u0085') {
                    return i;
                }
                if (c == '\r' && (i + 1 < end || endOfInput)) {
                    return i;
                }
            }
            if (endOfInput) {
                return -1;
            }
            readMore();
        }
    }

    public boolean hasNextLine() {
        int sep = findLineEnd();
        if (sep < 0 && start == end) {
            return false;
        }
        markLine(sep);
        foundLine = true;
        foundStart = dropped + start;
        foundEnd = dropped + matchSeparator;
        foundResume = dropped + matchEnd;
        return true;
    }

    public String nextLine() {
        // The line hasNextLine found, which a closed scanner still returns, as the JDK's does.
        if (foundLine) {
            String line = new String(buf, foundStart - dropped, foundEnd - foundStart);
            start = foundResume - dropped;
            forget();
            modCount++;
            return line;
        }
        int sep = findLineEnd();
        if (sep < 0 && start == end) {
            throw new NoSuchElementException("No line found");
        }
        markLine(sep);
        String line = new String(buf, start, matchSeparator - start);
        start = matchEnd;
        return line;
    }

    // --- Searches, which ignore the delimiter ---

    /**
     * A matcher over {@code buf[from..limit)} that lookarounds and {@code \b} see beyond, and that
     * anchors at neither bound.
     */
    private Matcher matcher(Pattern pattern, int from, int limit) {
        return pattern.matcher(new Chars()).region(from, limit)
                .useTransparentBounds(true).useAnchoringBounds(false);
    }

    /** Consumes through the match and returns it. */
    private String take(Matcher m) {
        matched = m;
        start = m.end();
        return m.group();
    }

    public String findInLine(String pattern) {
        return findInLine(Pattern.compile(pattern));
    }

    public String findInLine(Pattern pattern) {
        ensureOpen();
        Objects.requireNonNull(pattern);
        while (true) {
            int sep = findLineEnd();
            int limit = sep < 0 ? end : sep;
            if (limit == start) {
                return null;
            }
            Matcher m = matcher(pattern, start, limit);
            if (!m.find()) {
                return null;
            }
            // A match that more input could undo, such as one ending in $, waits for that input.
            if (endOfInput || !m.requireEnd()) {
                return take(m);
            }
            readMore();
        }
    }

    public String findWithinHorizon(String pattern, int horizon) {
        return findWithinHorizon(Pattern.compile(pattern), horizon);
    }

    public String findWithinHorizon(Pattern pattern, int horizon) {
        ensureOpen();
        Objects.requireNonNull(pattern);
        if (horizon < 0) {
            throw new IllegalArgumentException("horizon < 0");
        }
        forget();
        modCount++;
        clearMatch();
        while (true) {
            boolean reached = horizon > 0 && end - start >= horizon;
            Matcher m = matcher(pattern, start, reached ? start + horizon : end);
            if (m.find()) {
                if (endOfInput || !m.requireEnd() && (reached || !m.hitEnd())) {
                    return take(m);
                }
            } else if (endOfInput || reached) {
                return null;
            }
            readMore();
        }
    }

    public Scanner skip(String pattern) {
        return skip(Pattern.compile(pattern));
    }

    public Scanner skip(Pattern pattern) {
        ensureOpen();
        Objects.requireNonNull(pattern);
        forget();
        modCount++;
        clearMatch();
        while (true) {
            Matcher m = matcher(pattern, start, end);
            if (m.lookingAt()) {
                if (endOfInput || !m.requireEnd() && !m.hitEnd()) {
                    take(m);
                    return this;
                }
            } else if (endOfInput) {
                // The JVM reads on after a failed match, to the end of the input.
                throw new NoSuchElementException();
            }
            readMore();
        }
    }

    // --- Streams ---

    public Stream<String> tokens() {
        ensureOpen();
        return StreamSupport.stream(new Tokens(), false).onClose(this::close);
    }

    public Stream<MatchResult> findAll(String pattern) {
        Objects.requireNonNull(pattern);
        ensureOpen();
        return findAll(Pattern.compile(pattern));
    }

    public Stream<MatchResult> findAll(Pattern pattern) {
        Objects.requireNonNull(pattern);
        ensureOpen();
        return StreamSupport.stream(new Matches(pattern), false).onClose(this::close);
    }

    /**
     * The elements of a stream over this scanner, which throws if the scanner is used between two
     * of them. What a findAll stream takes does not count as such a use.
     */
    private abstract class Elements<T> extends Spliterators.AbstractSpliterator<T> {
        Elements() {
            super(Long.MAX_VALUE, Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }

        /** The next element, taken from the scanner, or null at the end. */
        abstract T take();

        /** What a stream checks before it looks for another use of the scanner. */
        void checkFirst() {}

        /** Whether an element has been asked for, from when on other calls count. */
        private boolean begun;

        /** {@link Scanner#modCount} as this stream's last search left it. */
        private int seen;

        private void checkUnused() {
            if (modCount != seen) {
                throw new ConcurrentModificationException();
            }
        }

        // By the probe ScannerStreamBegins, another call is noticed before an element is looked
        // for and again after the action, and a null action still takes its element.
        @Override
        public boolean tryAdvance(Consumer<? super T> action) {
            checkFirst();
            if (begun) {
                checkUnused();
            }
            T element = take();
            begun = true;
            seen = modCount;
            if (element == null) {
                return false;
            }
            action.accept(element);
            checkUnused();
            return true;
        }
    }

    /** The loop of {@link Scanner#hasNext()} and {@link Scanner#next()}. */
    private final class Tokens extends Elements<String> {
        @Override
        String take() {
            return hasNext() ? next() : null;
        }
    }

    private final class Matches extends Elements<MatchResult> {
        private final Pattern pattern;
        private boolean started;
        private boolean afterEmpty;

        Matches(Pattern pattern) {
            this.pattern = pattern;
        }

        @Override
        void checkFirst() {
            ensureOpen();
        }

        /**
         * The next match, which leaves {@link Scanner#match} with none. Every findAll stream
         * searches for the pattern of the one that started last, as in the JDK. After an empty
         * match the position moves one character on, as {@link Matcher#find} does, even when the
         * search then finds nothing.
         */
        @Override
        MatchResult take() {
            clearMatch();
            if (!started) {
                streamPattern = pattern;
                started = true;
            }
            while (true) {
                if (afterEmpty && start < end) {
                    start++;
                    afterEmpty = false;
                }
                if (!afterEmpty) {
                    Matcher m = matcher(streamPattern, start, end);
                    if (m.find() && (endOfInput || !m.requireEnd() && !m.hitEnd())) {
                        Scanner.this.take(m);
                        afterEmpty = m.start() == m.end();
                        MatchResult result = match();
                        clearMatch();
                        return result;
                    }
                }
                if (endOfInput) {
                    return null;
                }
                readMore();
            }
        }
    }

    // --- Numbers ---

    public boolean hasNextBoolean() {
        if (!findToken() || !isBoolean(token())) {
            return notFound();
        }
        markToken();
        found(null);
        return true;
    }

    public boolean nextBoolean() {
        ensureOpenForType();
        String t = peekToken();
        if (!isBoolean(t)) {
            throw new InputMismatchException();
        }
        consumeToken();
        return t.equalsIgnoreCase("true");
    }

    private static boolean isBoolean(String t) {
        return t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false");
    }

    public boolean hasNextByte() {
        return hasNextByte(radix);
    }

    public boolean hasNextByte(int radix) {
        return hasInteger(BYTE, radix, Byte.MIN_VALUE, Byte.MAX_VALUE);
    }

    public boolean hasNextShort() {
        return hasNextShort(radix);
    }

    public boolean hasNextShort(int radix) {
        return hasInteger(SHORT, radix, Short.MIN_VALUE, Short.MAX_VALUE);
    }

    public boolean hasNextInt() {
        return hasNextInt(radix);
    }

    public boolean hasNextInt(int radix) {
        return hasInteger(INT, radix, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    public boolean hasNextLong() {
        return hasNextLong(radix);
    }

    public boolean hasNextLong(int radix) {
        return hasInteger(LONG, radix, Long.MIN_VALUE, Long.MAX_VALUE);
    }

    /** The next token's {@link #integerForm}, matched and not consumed, or null. */
    private String peekInteger(int radix) {
        checkRadix(radix);
        lastRadix = radix;
        if (!findToken()) {
            return null;
        }
        String digits = integerForm(token(), radix);
        if (digits != null) {
            markToken();
        }
        return digits;
    }

    private boolean hasInteger(int kind, int radix, long min, long max) {
        String digits = peekInteger(radix);
        if (digits == null) {
            return notFound();
        }
        try {
            long v = Long.parseLong(digits, radix);
            return v >= min && v <= max ? foundNumber(kind, radix, digits) : outOfRange();
        } catch (NumberFormatException e) {
            return outOfRange();
        }
    }

    public byte nextByte() {
        return nextByte(radix);
    }

    public byte nextByte(int radix) {
        String digits = nextIntegerForm(BYTE, radix);
        byte v;
        try {
            v = Byte.parseByte(digits, foundRadix);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    public short nextShort() {
        return nextShort(radix);
    }

    public short nextShort(int radix) {
        String digits = nextIntegerForm(SHORT, radix);
        short v;
        try {
            v = Short.parseShort(digits, foundRadix);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    public int nextInt() {
        return nextInt(radix);
    }

    public int nextInt(int radix) {
        String digits = nextIntegerForm(INT, radix);
        int v;
        try {
            v = Integer.parseInt(digits, foundRadix);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    public long nextLong() {
        return nextLong(radix);
    }

    public long nextLong(int radix) {
        String digits = nextIntegerForm(LONG, radix);
        long v;
        try {
            v = Long.parseLong(digits, foundRadix);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    /**
     * The next token's {@link #integerForm}, matched and not consumed. {@link #foundRadix} is the
     * radix to read it in.
     */
    private String nextIntegerForm(int kind, int radix) {
        checkRadix(radix);
        boolean remembered = foundKind == kind && lastRadix == radix;
        lastRadix = radix;
        ensureOpenForType();
        String digits;
        if (remembered) {
            takeFound();
            digits = foundNumber;
        } else {
            foundRadix = radix;
            digits = integerForm(peekToken(), radix);
            if (digits == null) {
                throw new InputMismatchException();
            }
        }
        markToken();
        return digits;
    }

    public boolean hasNextBigInteger() {
        return hasNextBigInteger(radix);
    }

    public boolean hasNextBigInteger(int radix) {
        String digits = peekInteger(radix);
        if (digits == null) {
            return notFound();
        }
        try {
            new BigInteger(digits, radix);
            return foundNumber(BIG_INTEGER, radix, digits);
        } catch (NumberFormatException e) {
            return outOfRange();
        }
    }

    public BigInteger nextBigInteger() {
        return nextBigInteger(radix);
    }

    public BigInteger nextBigInteger(int radix) {
        String digits = nextIntegerForm(BIG_INTEGER, radix);
        BigInteger v;
        try {
            v = new BigInteger(digits, foundRadix);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    // A radix does not apply to the forms with a fraction or an exponent, which are decimal.

    public boolean hasNextFloat() {
        return hasDecimal(FLOAT);
    }

    public float nextFloat() {
        float v;
        try {
            v = Float.parseFloat(nextDecimalForm(FLOAT));
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    public boolean hasNextDouble() {
        return hasDecimal(DOUBLE);
    }

    private boolean hasDecimal(int kind) {
        lastRadix = 10;
        if (!findToken()) {
            return notFound();
        }
        String s = decimalForm(token());
        if (s == null) {
            return notFound();
        }
        markToken();
        try {
            Double.parseDouble(s);
            return foundNumber(kind, 0, s);
        } catch (NumberFormatException e) {
            return outOfRange();
        }
    }

    public double nextDouble() {
        double v;
        try {
            v = Double.parseDouble(nextDecimalForm(DOUBLE));
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    /** The next token's {@link #decimalForm}, matched and not consumed. */
    private String nextDecimalForm(int kind) {
        ensureOpenForType();
        String s;
        if (foundKind == kind) {
            takeFound();
            s = foundNumber;
        } else {
            s = decimalForm(peekToken());
            if (s == null) {
                throw new InputMismatchException();
            }
        }
        markToken();
        return s;
    }

    public boolean hasNextBigDecimal() {
        lastRadix = 10;
        if (!findToken()) {
            return notFound();
        }
        String s = finiteForm(token());
        if (s == null) {
            return notFound();
        }
        markToken();
        try {
            new BigDecimal(s);
            return foundNumber(BIG_DECIMAL, 0, s);
        } catch (NumberFormatException e) {
            return outOfRange();
        }
    }

    public BigDecimal nextBigDecimal() {
        ensureOpenForType();
        String s;
        if (foundKind == BIG_DECIMAL) {
            takeFound();
            s = foundNumber;
        } else {
            s = finiteForm(peekToken());
            if (s == null) {
                throw new InputMismatchException();
            }
        }
        markToken();
        BigDecimal v;
        try {
            v = new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new InputMismatchException(e.getMessage());
        }
        consumeToken();
        return v;
    }

    /**
     * The token as a sign and digits for the parse methods of the integer classes, with group
     * commas removed and the digits left in their own script, or null if the token is not an
     * integer. The digits are either a plain run or a nonzero digit followed by up to two more
     * and then groups of a comma and three digits. A decimal digit that the radix does not have
     * belongs to the form, and fails to parse.
     */
    private String integerForm(String t, int radix) {
        checkSeparators(t, radix);
        int i = t.startsWith("+") || t.startsWith("-") ? 1 : 0;
        int after = numeral(t, i, radix);
        if (after != t.length() || after == i) {
            return null;
        }
        return t.replace(",", "");
    }

    /** Whether {@code c} is a digit of a numeral: any decimal digit, or a letter of the radix. */
    private static boolean isDigit(char c, int radix) {
        return Character.isDigit(c) || c < 128 && Character.digit(c, radix) >= 0;
    }

    /**
     * The index after the numeral that starts at {@code i}, or {@code i} if none does. A numeral
     * is a run of digits, or a grouped form: one to three digits, the first a nonzero decimal
     * digit, then groups of a comma and exactly three digits.
     */
    private static int numeral(String t, int i, int radix) {
        int j = i;
        while (j < t.length() && isDigit(t.charAt(j), radix)) {
            j++;
        }
        if (j == t.length() || t.charAt(j) != ',') {
            return j;
        }
        if (j == i || j - i > 3 || Character.digit(t.charAt(i), 10) <= 0) {
            return i;
        }
        while (j < t.length() && t.charAt(j) == ',') {
            int k = j + 1;
            while (k < t.length() && k - j <= 3 && isDigit(t.charAt(k), radix)) {
                k++;
            }
            if (k - j != 4) {
                return i;
            }
            j = k;
        }
        return j < t.length() && isDigit(t.charAt(j), radix) ? i : j;
    }

    /**
     * The token as text for {@link Double#parseDouble}, or null if the token is not a
     * floating-point number. Besides a {@link #finiteForm}, it can be an optional sign then
     * {@code NaN} or {@code Infinity}, or a hexadecimal form with a point. The locale's infinity
     * sign, U+221E, is a form too, but does not parse, so a token that is one is a mismatch with
     * the parse error's message.
     */
    private String decimalForm(String t) {
        int i = t.startsWith("+") || t.startsWith("-") ? 1 : 0;
        String rest = t.substring(i);
        if (rest.equals("NaN") || rest.equals("Infinity") || rest.equals("\u221e")
                || isHexForm(rest)) {
            return t;
        }
        return finiteForm(t);
    }

    /** Whether {@code s} is {@code 0x}, hex digits, a point, more digits and maybe an exponent. */
    private static boolean isHexForm(String s) {
        if (s.length() < 2 || s.charAt(0) != '0' || s.charAt(1) != 'x' && s.charAt(1) != 'X') {
            return false;
        }
        int point = hexDigits(s, 2);
        if (point == s.length() || s.charAt(point) != '.') {
            return false;
        }
        int j = hexDigits(s, point + 1);
        if (j == point + 1) {
            return false;
        }
        if (j < s.length() && (s.charAt(j) == 'p' || s.charAt(j) == 'P')) {
            int k = j + 1;
            if (k < s.length() && (s.charAt(k) == '+' || s.charAt(k) == '-')) {
                k++;
            }
            int e = k;
            while (e < s.length() && s.charAt(e) >= '0' && s.charAt(e) <= '9') {
                e++;
            }
            j = e == k ? j : e;
        }
        return j == s.length();
    }

    private static int hexDigits(String s, int i) {
        while (i < s.length() && s.charAt(i) < 128 && Character.digit(s.charAt(i), 16) >= 0) {
            i++;
        }
        return i;
    }

    /**
     * The token as text for the parse methods, or null if the token is not a decimal number: an
     * optional sign, then a numeral with an optional point and fraction (or a point and a fraction
     * alone), and an optional exponent. Group commas are removed and digits of every script become
     * ASCII digits.
     */
    private String finiteForm(String t) {
        checkSeparators(t, 10);
        int i = t.startsWith("+") || t.startsWith("-") ? 1 : 0;
        int j = numeral(t, i, 10);
        boolean whole = j > i;
        boolean fraction = false;
        if (j < t.length() && t.charAt(j) == '.') {
            int k = digits(t, j + 1);
            fraction = k > j + 1;
            j = k;
        }
        if (!whole && !fraction) {
            return null;
        }
        if (j < t.length() && (t.charAt(j) == 'e' || t.charAt(j) == 'E')) {
            int k = j + 1;
            if (k < t.length() && (t.charAt(k) == '+' || t.charAt(k) == '-')) {
                k++;
            }
            int e = digits(t, k);
            if (e == k) {
                return null;
            }
            j = e;
        }
        if (j != t.length()) {
            return null;
        }
        StringBuilder b = new StringBuilder(t.length());
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            int d = Character.digit(c, 10);
            if (d >= 0) {
                b.append((char) ('0' + d));
            } else if (c != ',') {
                b.append(c);
            }
        }
        return b.toString();
    }

    /**
     * The characters that some locale uses to group digits, to separate a fraction, or to mark a
     * sign, across the JDK's locales: the comma, the point, the Arabic comma and decimal and
     * thousands separators, the no-break and narrow no-break spaces, the right single quote, the
     * minus sign, and the bidirectional marks that precede a sign.
     */
    private static final String SEPARATORS =
            ",.\u00a0\u202f\u2019\u060c\u066b\u066c\u2212\u200e\u200f\u061c";

    /**
     * Throws if the token may be a number whose meaning depends on the locale. A sign, digits
     * and an exponent read alike in every locale, as do {@code NaN} and {@code Infinity}. A
     * token with a letter other than the exponent's is not a number in any locale this library
     * could read, and neither is one with two separators in a row between digits.
     */
    private void checkSeparators(String t, int radix) {
        if (knowsSeparators) {
            return;
        }
        boolean digit = false;
        boolean separator = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (isDigit(c, radix)) {
                digit = true;
            } else if (SEPARATORS.indexOf(c) >= 0) {
                if (digit && i + 1 < t.length() && SEPARATORS.indexOf(t.charAt(i + 1)) >= 0
                        && separatorsEndAtDigit(t, i + 1)) {
                    return;
                }
                separator = true;
            } else if (c != 'e' && c != 'E' && c != '+' && c != '-') {
                return;
            }
        }
        if (digit && separator) {
            LocaleSupport.requireNumberData(locale);
            throw LocaleSupport.missing("number formatting data for locale " + locale
                    + ", which reading \"" + t + "\" needs", locale);
        }
    }

    /** Whether the run of separators that includes index {@code i} is followed by a digit. */
    private static boolean separatorsEndAtDigit(String t, int i) {
        while (i < t.length() && SEPARATORS.indexOf(t.charAt(i)) >= 0) {
            i++;
        }
        return i < t.length() && Character.digit(t.charAt(i), 10) >= 0;
    }

    /** The index after the run of decimal digits that starts at {@code i}. */
    private static int digits(String t, int i) {
        while (i < t.length() && Character.digit(t.charAt(i), 10) >= 0) {
            i++;
        }
        return i;
    }
}
