/*
 *  Copyright 2025 Ashera Cordova
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TProperties to java.util.Properties,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 *  Copyright 2015 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package java.util;

import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.function.BiFunction;
import brolga.internal.StartupProperties;

public class Properties extends Hashtable<Object, Object> {
    /**
     * The default values for keys not found in this {@code Properties}
     * instance.
     */
    protected Properties defaults;

    private static final int NONE = 0;
    private static final int SLASH = 1;
    private static final int UNICODE = 2;
    private static final int CONTINUE = 3;
    private static final int KEY_DONE = 4;
    private static final int IGNORE = 5;

    public Properties() {
        super();
    }

    public Properties(Properties properties) {
        defaults = properties;
    }

    // brolgac: unlike a Hashtable, the argument is asked and not the stored key or value, never
    // about itself, the older key first (HashtableCalls).

    @Override
    Entry<Object, Object> newEntry(Object key, Object value, int hash) {
        return new PropertiesEntry(key, value, hash);
    }

    @Override
    Entry<Object, Object> walk(Entry<Object, Object> head, Object key, int hash, boolean identity, Object value) {
        // Which string is asked first is not visible, so the chain's own order serves.
        Entry<Object, Object> found = key instanceof String ? newest(head, key, hash) : oldest(head, key, hash);
        return found != null && (value == ANY || valueMatches(found.value, value)) ? found : null;
    }

    private static boolean isKeyOf(Entry<Object, Object> entry, Object key) {
        return entry.key == key || key.equals(entry.key);
    }

    private static Entry<Object, Object> newest(Entry<Object, Object> entry, Object key, int hash) {
        for (; entry != null; entry = entry.next) {
            if (entry.hashcode == hash && isKeyOf(entry, key)) {
                return entry;
            }
        }
        return null;
    }

    private static Entry<Object, Object> oldest(Entry<Object, Object> entry, Object key, int hash) {
        List<Entry<Object, Object>> same = new ArrayList<>();
        for (; entry != null; entry = entry.next) {
            if (entry.hashcode == hash) {
                same.add(entry);
            }
        }
        for (int i = same.size() - 1; i >= 0; i--) {
            if (isKeyOf(same.get(i), key)) {
                return same.get(i);
            }
        }
        return null;
    }

    // An oldest key of the hash that is not the one is asked twice, as the probe shows.
    @Override
    Entry<Object, Object> findToAdd(Object key, int hash) {
        if (!(key instanceof String)) {
            Entry<Object, Object> first = null;
            for (Entry<Object, Object> entry = elementData[(hash & 0x7FFFFFFF) % elementData.length]; entry != null;
                    entry = entry.next) {
                if (entry.hashcode == hash) {
                    first = entry;
                }
            }
            if (first != null && isKeyOf(first, key)) {
                return first;
            }
        }
        return super.findToAdd(key, hash);
    }

    @Override
    boolean valueMatches(Object held, Object value) {
        return value == held || value != null && value.equals(held);
    }

    // A null finds nothing and throws nothing; a removal does not even ask about the key.
    @Override
    Entry<Object, Object> findMapping(Object object, boolean removing) {
        if (object instanceof Map.Entry<?, ?> other
                && (other.getKey() == null || removing && other.getValue() == null)) {
            return null;
        }
        return super.findMapping(object, removing);
    }

    // The key is looked up again, to be removed or written by name.
    private void findAgain(Object key) {
        find(key, key.hashCode(), false, ANY);
    }

    @Override
    void removingByIterator(Entry<Object, Object> entry) {
        findAgain(entry.key);
    }

    @Override
    public synchronized void replaceAll(BiFunction<? super Object, ? super Object, ?> function) {
        Objects.requireNonNull(function);
        super.replaceAll((key, value) -> {
            Object result = Objects.requireNonNull(function.apply(key, value));
            findAgain(key);
            return result;
        });
    }

    @Override
    public synchronized Object clone() {
        Properties copy = (Properties) super.clone();
        for (Object key : copy.keySet()) {
            copy.findAgain(key);
        }
        return copy;
    }

    // This table's mappings are looked up in the argument and then the argument's entries here,
    // also when the argument is this table. Neither size is asked and nothing a call throws is
    // caught (PropertiesEqualsCalls).
    @Override
    public synchronized boolean equals(Object object) {
        return object instanceof Map<?, ?> map && allFoundIn(map) && allFoundHere(map);
    }

    // The mappings are those held at the start. One that a call removes before its turn is passed
    // over, and a new value is seen (PropertiesEqualsCalls). One that a call adds is not compared,
    // which the class documentation permits of an iteration. The argument's get may change this
    // table, so the value is read first (PropertiesEqualsCalls, "replace self").
    private boolean allFoundIn(Map<?, ?> map) {
        for (Object held : super.entrySet().toArray()) {
            @SuppressWarnings("unchecked")
            Entry<Object, Object> entry = (Entry<Object, Object>) held;
            if (isLinked(entry)) {
                Object value = entry.value;
                if (!agrees(map.get(entry.key), value)) {
                    return false;
                }
            }
        }
        return true;
    }

    // A null key ends this before the value is asked for, and a null value before the key is
    // looked up (PropertiesEqualsEntries).
    private boolean allFoundHere(Map<?, ?> map) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object key = entry.getKey();
            if (key == null) {
                return false;
            }
            Object value = entry.getValue();
            if (value == null) {
                return false;
            }
            Entry<Object, Object> mine = getEntry(key);
            if (mine == null || !agrees(value, mine.value)) {
                return false;
            }
        }
        return true;
    }

    // Whether the entry is still in the table, found without asking its key anything.
    private boolean isLinked(Entry<Object, Object> entry) {
        Entry<Object, Object> at = elementData[(entry.hashcode & 0x7FFFFFFF) % elementData.length];
        while (at != null && at != entry) {
            at = at.next;
        }
        return at != null;
    }

    private static boolean agrees(Object theirs, Object mine) {
        return theirs != null && (theirs == mine || theirs.equals(mine));
    }

    // An entry hashes its key again.
    private static final class PropertiesEntry extends Entry<Object, Object> {
        PropertiesEntry(Object key, Object value, int hash) {
            super(key, value, hash);
        }

        @Override
        public Object setValue(Object newValue) {
            Objects.requireNonNull(newValue);
            key.hashCode();
            return super.setValue(newValue);
        }

        // A removed entry's value is null, which the inherited equals cannot compare
        // (tests/probes/PropertiesEntryRemoved.java).
        @Override
        public boolean equals(Object object) {
            return object instanceof Map.Entry<?, ?> other
                    && key.equals(other.getKey())
                    && Objects.equals(value, other.getValue());
        }

        @Override
        public int hashCode() {
            return key.hashCode() ^ Objects.hashCode(value);
        }
    }

    // brolgac: reads take no lock, as the JVM's lock map shows; writes lock the table. A read whose
    // key or value switches away inside equals starts again when the table changed meanwhile.

    @Override
    public Object get(Object key) {
        Map.Entry<Object, Object> entry = readEntry(key);
        return entry == null ? null : entry.getValue();
    }

    @Override
    public Object getOrDefault(Object key, Object defaultValue) {
        Map.Entry<Object, Object> entry = readEntry(key);
        return entry == null ? defaultValue : entry.getValue();
    }

    @Override
    public boolean containsKey(Object key) {
        return readEntry(key) != null;
    }

    @Override
    public boolean contains(Object value) {
        return readContains(value);
    }

    @Override
    public boolean containsValue(Object value) {
        return readContains(value);
    }

    @Override
    public int size() {
        return elementCount;
    }

    @Override
    public boolean isEmpty() {
        return elementCount == 0;
    }

    @Override
    public Enumeration<Object> keys() {
        return keyEnumeration();
    }

    @Override
    public Enumeration<Object> elements() {
        return valueEnumeration();
    }

    public String getProperty(String name) {
        Object result = get(name);
        String property = result instanceof String ? (String) result : null;
        if (property == null && defaults != null) {
            property = defaults.getProperty(name);
        }
        return property;
    }

    public String getProperty(String name, String defaultValue) {
        Object result = get(name);
        String property = result instanceof String ? (String) result : null;
        if (property == null && defaults != null) {
            property = defaults.getProperty(name);
        }
        if (property == null) {
            return defaultValue;
        }
        return property;
    }

    public void list(PrintStream out) {
        if (out == null) {
            throw new NullPointerException();
        }
        out.println("-- listing properties --");
        for (String line : listLines()) {
            out.println(line);
        }
    }

    // brolgac: list(PrintWriter) takes no lock, as list(PrintStream) and the JVM's lock map show.
    public void list(PrintWriter out) {
        if (out == null) {
            throw new NullPointerException();
        }
        out.println("-- listing properties --");
        for (String line : listLines()) {
            out.println(line);
        }
    }

    // brolgac: the lines are made from one copy of the mappings, defaults below the table's own,
    // before any is printed, so neither a println nor a subclass's get that changes the table
    // changes what is listed.
    private List<String> listLines() {
        Hashtable<Object, Object> selected = new Hashtable<>();
        selectProperties(selected);
        List<String> lines = new ArrayList<>();
        for (Map.Entry<Object, Object> entry : selected.entrySet()) {
            lines.add(listLine((String) entry.getKey(), (String) entry.getValue()));
        }
        return lines;
    }

    private static String listLine(String key, String property) {
        StringBuilder buffer = new StringBuilder(80);
        buffer.append(key);
        buffer.append('=');
        if (property.length() > 40) {
            buffer.append(property.substring(0, 37));
            buffer.append("...");
        } else {
            buffer.append(property);
        }
        return buffer.toString();
    }
    
    /**
     * Represents a unified abstraction for reading data either from an input stream or a reader.
     * This interface provides a common way to handle both binary and character sources.
     */
    interface StreamOrReader {
        /**
         * Reads the next byte or character of data.
         *
         * @return the next byte or character as an integer, or {@code -1} if the end of the stream is reached
         * @throws IOException if an I/O error occurs during reading
         */
        int read() throws IOException;
        
        /**
         * Closes the underlying stream or reader and releases any system resources associated with it.
         *
         * @throws IOException if an I/O error occurs while closing
         */
        void close() throws IOException;
    }
    
    /**
     * Implementation of {@link StreamOrReader} for character-based input using a {@link TReader}.
     * This class wraps the provided reader with a {@link TBufferedReader} for efficient reading.
     */
    class MyReader implements StreamOrReader {
        private final BufferedReader reader;

        MyReader(Reader reader) {
            this.reader = new BufferedReader(reader);
        }

        @Override
        public int read() throws IOException {
            return reader.read();
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }

    /**
     * Implementation of {@link StreamOrReader} for byte-based input using a {@link TInputStream}.
     * This class wraps the provided stream with a {@link TBufferedInputStream} for efficient reading.
     */
    class MyInputStream implements StreamOrReader {
        private final BufferedInputStream in;

        MyInputStream(InputStream in) {
            this.in = new BufferedInputStream(in);
        }

        @Override
        public int read() throws IOException {
            return in.read();
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    public synchronized void load(InputStream in) throws IOException {
        if (in == null) {
            throw new NullPointerException();
        }
        MyInputStream myInputStream = new MyInputStream(in);
        load(myInputStream);
    }

    /**
     * Loads key-value pairs from the specified {@link TReader}.
     * This method wraps the reader in a {@link MyReader} and delegates to the internal
     * {@link #load(StreamOrReader)} method.
     *
     * @param reader the {@link TReader} to read from
     * @throws IOException if an I/O error occurs
     * @throws NullPointerException if {@code reader} is {@code null}
     */
    public synchronized void load(Reader reader) throws IOException {
        if (reader == null) {
            throw new NullPointerException();
        }
        MyReader myReader = new MyReader(reader);
        load(myReader);
    }

    /**
     * Internal method that parses input from a {@link StreamOrReader} and loads key-value pairs.
     */ 
    @SuppressWarnings("fallthrough")
    private synchronized void load(StreamOrReader sr) throws IOException {
        int mode = NONE;
        int unicode = 0;
        int count = 0;
        char nextChar;
        char[] buf = new char[40];
        int offset = 0;
        int keyLength = -1;
        int intVal;
        boolean firstChar = true;

        while (true) {
            intVal = sr.read();
            if (intVal == -1) {
                // if mode is UNICODE but has less than 4 hex digits, should
                // throw an IllegalArgumentException
                if (mode == UNICODE && count < 4) {
                    throw new IllegalArgumentException("Invalid Unicode sequence: expected format \\uxxxx");
                }
                // if mode is SLASH and no data is read, should append '\u0000'
                // to buf
                if (mode == SLASH) {
                    buf[offset++] = '\u0000';
                }
                break;
            }
            nextChar = (char) intVal;

            if (offset == buf.length) {
                char[] newBuf = new char[buf.length * 2];
                System.arraycopy(buf, 0, newBuf, 0, offset);
                buf = newBuf;
            }
            if (mode == UNICODE) {
                int digit = Character.digit(nextChar, 16);
                if (digit >= 0) {
                    unicode = (unicode << 4) + digit;
                    if (++count < 4) {
                        continue;
                    }
                } else if (count <= 4) {
                    throw new IllegalArgumentException("Invalid Unicode sequence: illegal character");
                }
                mode = NONE;
                buf[offset++] = (char) unicode;
                if (nextChar != '\n') {
                    continue;
                }
            }
            if (mode == SLASH) {
                mode = NONE;
                switch (nextChar) {
                case '\r':
                    mode = CONTINUE; // Look for a following \n
                    continue;
                case '\n':
                    mode = IGNORE; // Ignore whitespace on the next line
                    continue;
                case 'b':
                    nextChar = '\b';
                    break;
                case 'f':
                    nextChar = '\f';
                    break;
                case 'n':
                    nextChar = '\n';
                    break;
                case 'r':
                    nextChar = '\r';
                    break;
                case 't':
                    nextChar = '\t';
                    break;
                case 'u':
                    mode = UNICODE;
                    unicode = 0;
                    count = 0;
                    continue;
                }
            } else {
                switch (nextChar) {
                case '#':
                case '!':
                    if (firstChar) {
                        while (true) {
                            intVal = sr.read();
                            if (intVal == -1) {
                                break;
                            }
                            // & 0xff not required
                            nextChar = (char) intVal;
                            if (nextChar == '\r' || nextChar == '\n') {
                                break;
                            }
                        }
                        continue;
                    }
                    break;
                case '\n':
                    if (mode == CONTINUE) { // Part of a \r\n sequence
                        mode = IGNORE; // Ignore whitespace on the next line
                        continue;
                    }
                    // CHECKSTYLE.OFF: FallThrough
                    // fall into the next case
                case '\r':
                    // CHECKSTYLE.ON: FallThrough
                    if (mode == CONTINUE) { // Part of a \r\n sequence
                        mode = IGNORE; // Ignore whitespace on the next line
                        continue;
                    }

                    mode = NONE;
                    firstChar = true;
                    if (offset > 0 || (offset == 0 && keyLength == 0)) {
                        if (keyLength == -1) {
                            keyLength = offset;
                        }
                        String temp = new String(buf, 0, offset);
                        put(temp.substring(0, keyLength), temp
                                .substring(keyLength));
                    }
                    keyLength = -1;
                    offset = 0;
                    continue;
                case '\\':
                    if (mode == KEY_DONE) {
                        keyLength = offset;
                    }
                    mode = SLASH;
                    continue;
                case ':':
                case '=':
                    if (keyLength == -1) { // if parsing the key
                        mode = NONE;
                        keyLength = offset;
                        continue;
                    }
                    break;
                }
                if (nextChar == ' ' || nextChar == '\t' || nextChar == '\f') {
                    if (mode == CONTINUE) {
                        mode = IGNORE;
                    }
                    // if key length == 0 or value length == 0
                    if (offset == 0 || offset == keyLength || mode == IGNORE) {
                        continue;
                    }
                    if (keyLength == -1) { // if parsing the key
                        mode = KEY_DONE;
                        continue;
                    }
                }
                if (mode == IGNORE || mode == CONTINUE) {
                    mode = NONE;
                }
            }
            firstChar = false;
            if (mode == KEY_DONE) {
                keyLength = offset;
                mode = NONE;
            }
            buf[offset++] = nextChar;
        }
        if (keyLength == -1 && offset > 0) {
            keyLength = offset;
        }
        if (keyLength >= 0) {
            String temp = new String(buf, 0, offset);
            put(temp.substring(0, keyLength), temp.substring(keyLength));
        }
    }

    /**
     * Reads a properties document. The table's monitor is held from the first read to the
     * close, as the JVM's lock map shows.
     */
    public synchronized void loadFromXML(InputStream in) throws IOException, InvalidPropertiesFormatException {
        PropertiesXml.load(this, Objects.requireNonNull(in));
    }

    @Deprecated
    public void save(OutputStream out, String comments) {
        try {
            store(out, comments);
        } catch (IOException e) {
            // As documented: save hides the exception, which is why it is deprecated.
        }
    }

    // brolgac: store copies the entries under the table's monitor and writes everything after
    // letting go of it, so no callback of the writer or stream runs while the table is read.
    public void store(Writer writer, String comments) throws IOException {
        Objects.requireNonNull(writer);
        store(writer instanceof BufferedWriter buffered ? buffered : new BufferedWriter(writer), comments,
                false);
    }

    public void store(OutputStream out, String comments) throws IOException {
        Objects.requireNonNull(out);
        store(new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.ISO_8859_1)), comments, true);
    }

    private void store(BufferedWriter out, String comments, boolean escapeUnicode) throws IOException {
        List<String> lines = new ArrayList<>();
        synchronized (this) {
            for (Map.Entry<Object, Object> entry : storeOrder()) {
                StringBuilder line = new StringBuilder();
                escape(line, (String) entry.getKey(), true, escapeUnicode);
                line.append('=');
                escape(line, (String) entry.getValue(), false, escapeUnicode);
                lines.add(line.toString());
            }
        }
        if (comments != null) {
            writeComments(out, comments);
        }
        String date = StartupProperties.propertiesDate();
        if (date != null) {
            writeComments(out, date);
        } else {
            out.write("#" + new Date());
            out.newLine();
        }
        for (String line : lines) {
            out.write(line);
            out.newLine();
        }
        out.flush();
    }

    /**
     * The entries in key order, as the API documentation says, unless a subclass's entrySet gives
     * its own set: then that set's order, as the probe shows.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Iterable<Map.Entry<Object, Object>> storeOrder() {
        Set<Map.Entry<Object, Object>> entries = entrySet();
        if (!(entries instanceof SynchronizedCollections.OfSet<?> view && view.mutex == this)) {
            return entries;
        }
        Map.Entry<Object, Object>[] sorted = entries.toArray(new Map.Entry[0]);
        Arrays.sort(sorted, (a, b) -> ((String) a.getKey()).compareTo((String) b.getKey()));
        return Arrays.asList(sorted);
    }

    /**
     * A comment's lines, each after a '#' unless it starts with '#' or '!', with characters past
     * Latin-1 written as Unicode escapes.
     */
    private static void writeComments(BufferedWriter out, String comments) throws IOException {
        out.write("#");
        StringBuilder run = new StringBuilder();
        int length = comments.length();
        for (int i = 0; i < length; i++) {
            char c = comments.charAt(i);
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < length && comments.charAt(i + 1) == '\n') {
                    i++;
                }
                out.write(run.toString());
                run.setLength(0);
                out.newLine();
                char next = i + 1 < length ? comments.charAt(i + 1) : 0;
                if (next != '#' && next != '!') {
                    out.write("#");
                }
            } else if (c > 0xff) {
                appendUnicode(run, c);
            } else {
                run.append(c);
            }
        }
        out.write(run.toString());
        out.newLine();
    }

    private static void escape(StringBuilder out, String text, boolean key, boolean escapeUnicode) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                // A value's first space is escaped and no other, as the probe shows.
                case ' ' -> out.append(key || i == 0 ? "\\ " : " ");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\f' -> out.append("\\f");
                case '=', ':', '#', '!', '\\' -> out.append('\\').append(c);
                default -> {
                    if (escapeUnicode && (c < 0x20 || c > 0x7e)) {
                        appendUnicode(out, c);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }

    private static void appendUnicode(StringBuilder out, char c) {
        out.append("\\u");
        for (int shift = 12; shift >= 0; shift -= 4) {
            out.append("0123456789ABCDEF".charAt((c >> shift) & 0xf));
        }
    }

    public void storeToXML(OutputStream os, String comment) throws IOException {
        storeToXML(os, comment, StandardCharsets.UTF_8);
    }

    public void storeToXML(OutputStream os, String comment, String encoding) throws IOException {
        Objects.requireNonNull(os);
        Objects.requireNonNull(encoding);
        Charset charset;
        try {
            charset = Charset.forName(encoding);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new UnsupportedEncodingException(encoding);
        }
        storeToXML(os, comment, charset);
    }

    public void storeToXML(OutputStream os, String comment, Charset charset) throws IOException {
        PropertiesXml.store(this, Objects.requireNonNull(os, "OutputStream"), comment,
                Objects.requireNonNull(charset, "Charset"));
    }

    public Enumeration<?> propertyNames() {
        Hashtable<Object, Object> selected = new Hashtable<>();
        selectProperties(selected);
        return selected.keys();
    }

    private void selectProperties(Map<Object, Object> selected) {
        if (defaults != null) {
            defaults.selectProperties(selected);
        }
        selected.putAll(this);
    }

    public Object setProperty(String name, String value) {
        return put(name, value);
    }

    public Set<String> stringPropertyNames() {
        Set<String> selected = new HashSet<>();
        selectPropertyNames(selected);
        return selected;
    }

    private void selectPropertyNames(Set<String> selected) {
        if (defaults != null) {
            defaults.selectPropertyNames(selected);
        }

        Enumeration<Object> e = keys();
        while (e.hasMoreElements()) {
            Object key = e.nextElement();
            // brolgac: a mapping whose value is not a String does not name a property.
            if (key instanceof String && get(key) instanceof String) {
                selected.add((String) key);
            }
        }
    }
}
