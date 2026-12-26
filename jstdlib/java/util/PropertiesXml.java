package java.util;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;

/**
 * The XML form of {@link Properties}: {@code storeToXML} and {@code loadFromXML}.
 *
 * <p>The format is the one the API documentation gives, with the DOCTYPE it requires. The text
 * written and the documents refused follow OpenJDK 25 where XML or the documentation leaves a
 * choice ({@code tests/probes/PropertiesStore.java}). How the JDK buffers its writes and decodes
 * its input is not copied: the table is read under its monitor and written after letting go of
 * it, malformed UTF-8 is refused as XML says, and a failed load keeps the entries read before
 * the failure. The reader is a small XML parser of its own because the library has no XML
 * package, and a properties document needs only elements, attributes, text, references, CDATA,
 * comments and processing instructions.
 */
final class PropertiesXml {
    static final String SYSTEM_ID = "http://java.sun.com/dtd/properties.dtd";

    private PropertiesXml() {
    }

    /**
     * Writes the document. The entries are copied under the table's monitor and written after
     * letting go of it, so no callback of the stream runs while the table is read.
     */
    static void store(Properties props, OutputStream os, String comment, Charset charset) throws IOException {
        if (charset.name().equals("UTF-32")) {
            // The JVM's writer refuses this one charset, with this message.
            throw new UnsupportedEncodingException("The basic XMLWriter does not support UTF-32");
        }
        List<String> entries = new ArrayList<>();
        synchronized (props) {
            for (Map.Entry<Object, Object> entry : props.entrySet()) {
                if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String value)) {
                    throw new ClassCastException("Keys and values in Properties must be Strings");
                }
                entries.add(key);
                entries.add(value);
            }
        }
        CharsetEncoder encoder = charset.newEncoder();
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(os, charset));
        out.write("<?xml version=\"1.0\" encoding=\"" + charset.name() + "\"?>\n");
        out.write("<!DOCTYPE properties SYSTEM \"" + SYSTEM_ID + "\">\n");
        out.write("<properties>\n");
        if (comment != null && !comment.isEmpty()) {
            out.write("<comment>" + escape(comment, false, encoder) + "</comment>\n");
        }
        for (int i = 0; i < entries.size(); i += 2) {
            out.write("<entry key=\"" + escape(entries.get(i), true, encoder) + "\">"
                    + escape(entries.get(i + 1), false, encoder) + "</entry>\n");
        }
        out.write("</properties>\n");
        out.flush();
    }

    /**
     * Markup characters as entities, {@code "} too inside an attribute, and as a hexadecimal
     * character reference a code point the charset cannot encode, a lone surrogate, and any code
     * point past the Basic Multilingual Plane, whatever the charset. Other characters, controls
     * included, are written as they are.
     */
    private static String escape(String text, boolean attribute, CharsetEncoder encoder) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            int n = Character.charCount(c);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append(attribute ? "&quot;" : "\"");
                default -> {
                    if (c < 0x80 || (n == 1 && !Character.isSurrogate((char) c) && encoder.canEncode((char) c))) {
                        out.appendCodePoint(c);
                    } else {
                        out.append("&#x").append(Integer.toHexString(c)).append(';');
                    }
                }
            }
            i += n;
        }
        return out.toString();
    }

    /**
     * Reads the document into {@code props}, whose monitor the caller holds. Each entry is set
     * when its end tag is read, so a failed load keeps the entries before the failure and none
     * after it. The stream is closed once, after the last entry is set, whatever happens. When
     * the document failed, that failure escapes, and anything the close throws, unless it is the
     * same object, is added to it as suppressed; after a document read whole, a failed close
     * propagates.
     */
    static void load(Properties props, InputStream in) throws IOException {
        try {
            new Reading(props, in).document();
        } catch (Throwable failure) {
            try {
                in.close();
            } catch (Throwable fromClose) {
                // A stream may throw the very exception its read threw, which cannot suppress itself.
                if (fromClose != failure) {
                    failure.addSuppressed(fromClose);
                }
            }
            throw failure;
        }
        in.close();
    }

    private static final class Reading {
        private static final int UTF_8 = 0;
        private static final int UTF_16BE = 1;
        private static final int UTF_16LE = 2;

        private final Properties props;
        private final InputStream in;
        private int mode = UTF_8;
        /** The reader for a declared charset other than UTF-8 and UTF-16, once it is known. */
        private Reader reader;
        /**
         * Characters read ahead and given back, the last one first, after line ends were made
         * line feeds; a carriage return here is one a reference or CDATA produced.
         */
        private final StringBuilder back = new StringBuilder();
        /** Characters decoded ahead and given back, the last one first, as they are in the document. */
        private final StringBuilder rawBack = new StringBuilder();
        /** A byte read ahead to find the encoding, or -1. */
        private int firstByte = -1;

        private boolean doctype;
        private boolean comment;
        private boolean inEntry;
        private String key;
        private final StringBuilder text = new StringBuilder();

        Reading(Properties props, InputStream in) {
            this.props = props;
            this.in = in;
        }

        private InvalidPropertiesFormatException refuse(String message) {
            return new InvalidPropertiesFormatException(message);
        }

        private InvalidPropertiesFormatException malformed() {
            return refuse("The document is not well-formed XML.");
        }

        // Characters.

        /**
         * The next character, with each line break made a line feed as XML says. Only the
         * character after a carriage return is read ahead to do it, and it is given back as it
         * was, so that a second carriage return is a line break of its own.
         */
        private int read() throws IOException {
            int length = back.length();
            if (length > 0) {
                char c = back.charAt(length - 1);
                back.setLength(length - 1);
                return c;
            }
            int c = rawRead();
            if (c == '\r') {
                int next = rawRead();
                if (next != '\n' && next >= 0) {
                    rawBack.append((char) next);
                }
                return '\n';
            }
            return c;
        }

        /** The next character as it is in the document, which CDATA keeps, carriage returns included. */
        private int rawRead() throws IOException {
            int length = back.length();
            if (length > 0) {
                char c = back.charAt(length - 1);
                back.setLength(length - 1);
                return c;
            }
            length = rawBack.length();
            if (length > 0) {
                char c = rawBack.charAt(length - 1);
                rawBack.setLength(length - 1);
                return c;
            }
            return decode();
        }

        /**
         * The next character as the document's bytes give it, or -1 at their end. UTF-8 that is
         * not well formed is refused, as XML 1.0 (4.3.3) says of an illegal byte sequence. U+FFFF
         * is refused wherever it is, as the JVM refuses it and XML allows it nowhere.
         */
        private int decode() throws IOException {
            int c = decodeChar();
            if (c == 0xffff) {
                throw malformed();
            }
            return c;
        }

        private int decodeChar() throws IOException {
            if (reader != null) {
                return reader.read();
            }
            if (mode != UTF_8) {
                int a = in.read();
                if (a < 0) {
                    return -1;
                }
                int b = in.read();
                if (b < 0) {
                    throw malformed();
                }
                return mode == UTF_16BE ? (a << 8) | b : (b << 8) | a;
            }
            int b = firstByte >= 0 ? firstByte : in.read();
            firstByte = -1;
            if (b < 0x80) {
                return b;
            }
            int extra;
            int c;
            if ((b & 0xe0) == 0xc0) {
                extra = 1;
                c = b & 0x1f;
            } else if ((b & 0xf0) == 0xe0) {
                extra = 2;
                c = b & 0x0f;
            } else if ((b & 0xf8) == 0xf0) {
                extra = 3;
                c = b & 0x07;
            } else {
                throw malformed();
            }
            for (int i = 0; i < extra; i++) {
                int next = in.read();
                if (next < 0 || (next & 0xc0) != 0x80) {
                    throw malformed();
                }
                c = (c << 6) | (next & 0x3f);
            }
            if (c < (extra == 1 ? 0x80 : extra == 2 ? 0x800 : 0x10000) || c > 0x10ffff
                    || (c >= 0xd800 && c <= 0xdfff)) {
                throw malformed();
            }
            if (c >= 0x10000) {
                // XML allows a character past the Basic Multilingual Plane, though the JDK's
                // parser refuses every four-byte sequence; it is read here.
                rawBack.append(Character.lowSurrogate(c));
                return Character.highSurrogate(c);
            }
            return c;
        }

        private void unread(int c) {
            if (c >= 0) {
                back.append((char) c);
            }
        }

        private int peek() throws IOException {
            int c = read();
            unread(c);
            return c;
        }

        /** Whether {@code s} comes next, consuming it if it does. */
        private boolean skip(String s) throws IOException {
            for (int i = 0; i < s.length(); i++) {
                int c = read();
                if (c != s.charAt(i)) {
                    unread(c);
                    for (int j = i - 1; j >= 0; j--) {
                        unread(s.charAt(j));
                    }
                    return false;
                }
            }
            return true;
        }

        private void expect(String s) throws IOException {
            if (!skip(s)) {
                throw malformed();
            }
        }

        private static boolean space(int c) {
            return c == ' ' || c == '\t' || c == '\n' || c == '\r';
        }

        private boolean skipSpace() throws IOException {
            boolean any = false;
            int c;
            while (space(c = read())) {
                any = true;
            }
            unread(c);
            return any;
        }

        private static boolean nameStart(int c) {
            return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c == ':' || c >= 0x80;
        }

        private static boolean namePart(int c) {
            return nameStart(c) || c >= '0' && c <= '9' || c == '-' || c == '.';
        }

        private String name() throws IOException {
            int c = read();
            if (!nameStart(c)) {
                throw malformed();
            }
            StringBuilder name = new StringBuilder();
            while (namePart(c)) {
                name.append((char) c);
                c = read();
            }
            unread(c);
            return name.toString();
        }

        private String quoted() throws IOException {
            int quote = read();
            if (quote != '"' && quote != '\'') {
                throw malformed();
            }
            StringBuilder value = new StringBuilder();
            int c;
            while ((c = read()) != quote) {
                if (c < 0) {
                    throw malformed();
                }
                value.append((char) c);
            }
            return value.toString();
        }

        // The prolog.

        /**
         * The encoding comes from a byte order mark, or without one from {@code <?xml} in
         * UTF-16 of either byte order, which is what {@code storeToXML} writes for UTF-16BE and
         * UTF-16LE; otherwise it is UTF-8 until a declaration names another.
         */
        void document() throws IOException {
            int b = in.read();
            if (b == 0xfe || b == 0xff) {
                if (in.read() != (b ^ 1)) {
                    throw malformed();
                }
                mode = b == 0xfe ? UTF_16BE : UTF_16LE;
            } else if (b == 0xef) {
                if (in.read() != 0xbb || in.read() != 0xbf) {
                    throw malformed();
                }
            } else if (b == 0) {
                if (in.read() != '<' || in.read() != 0 || in.read() != '?') {
                    throw malformed();
                }
                mode = UTF_16BE;
                unread('?');
                unread('<');
            } else if (b == '<') {
                int next = in.read();
                if (next == 0) {
                    if (in.read() != '?' || in.read() != 0) {
                        throw malformed();
                    }
                    mode = UTF_16LE;
                    unread('?');
                    unread('<');
                } else {
                    unread('<');
                    firstByte = next;
                }
            } else if (b >= 0) {
                firstByte = b;
            }
            if (skip("<?xml")) {
                if (space(peek())) {
                    declaration();
                } else {
                    // A processing instruction such as <?xml-stylesheet?>, read below.
                    for (int i = 4; i >= 0; i--) {
                        unread("<?xml".charAt(i));
                    }
                }
            }
            while (true) {
                skipSpace();
                if (skip("<!--")) {
                    xmlComment();
                } else if (skip("<!DOCTYPE")) {
                    doctype();
                } else if (skip("<?")) {
                    instruction();
                } else if (peek() == '<') {
                    break;
                } else {
                    throw malformed();
                }
            }
            if (!doctype) {
                throw refuse("An XML properties document must contain the DOCTYPE declaration as defined by java.util.Properties.");
            }
            read();
            String root = name();
            if (!root.equals("properties")) {
                throw refuse("Document root element \"" + root + "\", must match DOCTYPE root \"properties\"");
            }
            elements(root);
            while (true) {
                skipSpace();
                if (skip("<!--")) {
                    xmlComment();
                } else if (skip("<?")) {
                    instruction();
                } else if (peek() < 0) {
                    return;
                } else {
                    throw malformed();
                }
            }
        }

        /** The XML declaration after {@code <?xml}: version 1.0, then an optional encoding and standalone. */
        private void declaration() throws IOException {
            String version = null;
            String encoding = null;
            while (true) {
                boolean spaced = skipSpace();
                if (skip("?>")) {
                    break;
                }
                if (!spaced) {
                    throw malformed();
                }
                String name = name();
                skipSpace();
                expect("=");
                skipSpace();
                String value = quoted();
                if (name.equals("version") && version == null && encoding == null) {
                    version = value;
                } else if (name.equals("encoding") && version != null && encoding == null) {
                    encoding = value;
                } else if (!name.equals("standalone") || version == null) {
                    throw malformed();
                }
            }
            if (!"1.0".equals(version)) {
                throw malformed();
            }
            if (encoding != null && mode == UTF_8) {
                Charset charset;
                try {
                    charset = Charset.forName(encoding);
                } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                    throw new UnsupportedEncodingException(encoding.toUpperCase(Locale.ROOT));
                }
                String name = charset.name();
                if (name.startsWith("UTF-16") || name.startsWith("UTF-32")) {
                    // Such a document starts with a byte order mark, and this one did not.
                    throw malformed();
                }
                if (!name.equals("UTF-8")) {
                    reader = new InputStreamReader(in, charset);
                }
            }
        }

        private void doctype() throws IOException {
            if (!skipSpace()) {
                throw malformed();
            }
            String name = name();
            skipSpace();
            String system = null;
            if (skip("SYSTEM")) {
                skipSpace();
                system = quoted();
            } else if (skip("PUBLIC")) {
                skipSpace();
                quoted();
                skipSpace();
                system = quoted();
            }
            skipSpace();
            if (peek() == '[') {
                throw refuse("Internal DTD subset is not allowed. The Properties XML document must have the following DOCTYPE declaration: \n<!DOCTYPE properties SYSTEM \"" + SYSTEM_ID + "\">");
            }
            expect(">");
            if (!name.equals("properties") || !SYSTEM_ID.equals(system)) {
                throw refuse("An XML properties document must contain the DOCTYPE declaration as defined by java.util.Properties.");
            }
            doctype = true;
        }

        /** A comment, after {@code <!--}. Two hyphens end it, so they must come before {@code >}. */
        private void xmlComment() throws IOException {
            while (true) {
                int c = read();
                if (c < 0) {
                    throw malformed();
                }
                if (c == '-') {
                    int d = read();
                    if (d == '-') {
                        if (read() != '>') {
                            throw malformed();
                        }
                        return;
                    }
                    unread(d);
                }
            }
        }

        /** A processing instruction, after {@code <?}. Its target may not be {@code xml}. */
        private void instruction() throws IOException {
            if (name().equalsIgnoreCase("xml")) {
                throw refuse("The processing instruction target matching \"[xX][mM][lL]\" is not allowed.");
            }
            while (!skip("?>")) {
                if (read() < 0) {
                    throw malformed();
                }
            }
        }

        // Elements.

        /**
         * The root element, whose name has been read, through its end tag. Nesting is kept in a
         * list rather than on the call stack: the JVM reads a document of 500,000 nested entries,
         * so depth is bounded only by memory, as there.
         */
        private void elements(String root) throws IOException {
            List<String> open = new ArrayList<>();
            String name = root;
            while (name != null) {
                // An element start refuses every name but these three, so the list holds constants.
                String known = startTag(name, open.isEmpty());
                if (known == null) {
                    end(name);
                } else {
                    open.add(known);
                }
                name = open.isEmpty() ? null : content(open);
            }
        }

        /**
         * The rest of a start tag whose name has been read: null when the element is empty, else
         * its name as a constant. Only an entry's first {@code key} attribute is kept, so no
         * table of attributes grows with the tag.
         */
        private String startTag(String name, boolean root) throws IOException {
            String keyAttribute = null;
            boolean empty;
            while (true) {
                boolean spaced = skipSpace();
                if (skip("/>")) {
                    empty = true;
                    break;
                }
                if (skip(">")) {
                    empty = false;
                    break;
                }
                if (!spaced) {
                    throw malformed();
                }
                String attribute = name();
                skipSpace();
                expect("=");
                skipSpace();
                String value = attributeValue();
                if (keyAttribute == null && attribute.equals("key")) {
                    keyAttribute = value;
                }
            }
            String known = start(name, root, keyAttribute);
            return empty ? null : known;
        }

        /** Checks an element's start against the properties DTD and returns its name as a constant. */
        private String start(String name, boolean root, String value) throws IOException {
            switch (name) {
                case "properties" -> {
                    if (!root) {
                        throw undeclared(name);
                    }
                    return "properties";
                }
                case "comment" -> {
                    if (comment) {
                        throw refuse("Only one comment element may be allowed. The content of element type \"properties\" must match \"(comment?,entry*)\"");
                    }
                    comment = true;
                    return "comment";
                }
                case "entry" -> {
                    if (value == null) {
                        throw refuse("Attribute \"key\" is required and must be specified for element type \"entry\"");
                    }
                    key = value;
                    inEntry = true;
                    return "entry";
                }
                default -> throw undeclared(name);
            }
        }

        private InvalidPropertiesFormatException undeclared(String name) {
            return refuse("Element type \"" + name + "\" must be declared.");
        }

        /**
         * An entry's end sets the text read since its start, nested elements' included; the probe
         * shows the JVM does this, and that an outer entry ending after an inner one sets nothing.
         */
        private void end(String name) {
            if (name.equals("entry")) {
                if (key != null) {
                    // setProperty, as on the JVM, so a subclass that overrides it sees each entry.
                    props.setProperty(key, text.toString());
                }
                key = null;
                text.setLength(0);
                inEntry = false;
            }
        }

        /**
         * The content of the innermost open element, up to the start of a child, whose name it
         * returns, or through the end tags of every element it closes until one gets a child
         * or none is left open, when it returns null.
         */
        private String content(List<String> open) throws IOException {
            while (true) {
                int c = read();
                if (c < 0) {
                    throw malformed();
                } else if (c == '<') {
                    if (skip("/")) {
                        String closing = name();
                        skipSpace();
                        expect(">");
                        String name = open.remove(open.size() - 1);
                        if (!closing.equals(name)) {
                            throw malformed();
                        }
                        end(name);
                        if (open.isEmpty()) {
                            return null;
                        }
                    } else if (skip("!--")) {
                        xmlComment();
                    } else if (skip("![CDATA[")) {
                        cdata();
                    } else if (skip("?")) {
                        instruction();
                    } else {
                        return name();
                    }
                } else if (c == '&') {
                    String replaced = reference(false);
                    for (int i = 0; i < replaced.length(); i++) {
                        character(replaced.charAt(i));
                    }
                } else {
                    character(c);
                }
            }
        }

        /** A CDATA section after {@code <![CDATA[}, whose line ends the JVM keeps as they are. */
        private void cdata() throws IOException {
            int brackets = 0;
            while (true) {
                int c = rawRead();
                if (c < 0) {
                    throw malformed();
                } else if (c == ']') {
                    brackets++;
                } else if (c == '>' && brackets >= 2) {
                    for (int i = 2; i < brackets; i++) {
                        character(']');
                    }
                    return;
                } else {
                    for (int i = 0; i < brackets; i++) {
                        character(']');
                    }
                    brackets = 0;
                    character(c);
                }
            }
        }

        private void character(int c) {
            if (inEntry) {
                text.append((char) c);
            }
        }

        /**
         * An attribute's value, its references replaced and each line break or tab made a space,
         * as XML normalizes it.
         */
        private String attributeValue() throws IOException {
            int quote = read();
            if (quote != '"' && quote != '\'') {
                throw malformed();
            }
            StringBuilder value = new StringBuilder();
            while (true) {
                int c = read();
                if (c < 0 || c == '<') {
                    throw malformed();
                } else if (c == quote) {
                    return value.toString();
                } else if (c == '&') {
                    value.append(reference(true));
                } else if (c == '\n' || c == '\t') {
                    value.append(' ');
                } else {
                    value.append((char) c);
                }
            }
        }

        /**
         * A reference after {@code &}. A named entity the document cannot declare is refused in an
         * attribute and stands for nothing in text, as the probe shows.
         */
        private String reference(boolean attribute) throws IOException {
            if (skip("#")) {
                int radix = skip("x") ? 16 : 10;
                long code = 0;
                int digits = 0;
                int c;
                while ((c = read()) != ';') {
                    int digit = Character.digit(c, radix);
                    if (c < 0 || c > 0x7f || digit < 0) {
                        throw malformed();
                    }
                    code = code * radix + digit;
                    if (code > Integer.MAX_VALUE) {
                        throw malformed();
                    }
                    digits++;
                }
                if (digits == 0) {
                    throw malformed();
                }
                if (code > Character.MAX_CODE_POINT) {
                    // A number that fits in an int but is no code point fails as on the JVM.
                    throw new IllegalArgumentException("Not a valid Unicode code point: 0x"
                            + Integer.toHexString((int) code).toUpperCase(Locale.ROOT));
                }
                return new String(Character.toChars((int) code));
            }
            String name = name();
            expect(";");
            return switch (name) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                default -> {
                    if (attribute) {
                        throw malformed();
                    }
                    yield "";
                }
            };
        }
    }
}
