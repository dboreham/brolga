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
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import brolga.internal.Threads;
import brolga.internal.StartupProperties;

public class Properties extends Hashtable<Object, Object> {
    /**
     * The default values for keys not found in this {@code Properties}
     * instance.
     */
    protected Properties defaults;

    // A clone compares the keys of a chain no longer than this with each other.
    private static final int LONGEST_COMPARED_CHAIN = 8;

    // The absent keys whose values are being computed, by hash code, in the order begun.
    private transient HashMap<Integer, ArrayList<Guard>> computing;

    // Numbers the mappings and the computations of absent keys in the order they join or begin.
    private transient long joined;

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
        return new PropertiesEntry(key, value, hash, ++joined);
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
            if (first != null && isKeyOf(first, key) && isLinked(first)) {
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

    // The key is looked up again, to be written by name.
    private void findAgain(Object key) {
        find(key, key.hashCode(), false, ANY);
    }

    @Override
    public synchronized Object clone() {
        Properties copy = (Properties) super.clone();
        copy.computing = null;
        copy.findKeysAgain();
        return copy;
    }

    // A String's lookup shows nothing. A long chain's keys are only hashed, as comparing each with
    // the others would take quadratic time (HashtableCallbackDifferences).
    private void findKeysAgain() {
        for (int i = elementData.length; --i >= 0;) {
            int length = 0;
            for (Entry<Object, Object> entry = elementData[i]; entry != null; entry = entry.next) {
                length++;
            }
            for (Entry<Object, Object> entry = elementData[i]; entry != null; entry = entry.next) {
                if (entry.key instanceof String) {
                    continue;
                }
                if (length <= LONGEST_COMPARED_CHAIN) {
                    findAgain(entry.key);
                } else {
                    entry.key.hashCode();
                }
            }
        }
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
        for (Entry<Object, Object> entry : held(false)) {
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

    // The class documentation has a walk visit the mappings that were there when it began and
    // never fail, where a Hashtable's throws. The probe PropertiesWalk settles the rest: one removed
    // before its turn is passed over, though an iterator has its next one lined up already.

    private class Walk<E> implements Enumeration<E> {
        private final MapEntry.Type<E, Object, Object> type;
        private final Iterator<Entry<Object, Object>> entries = held(false).iterator();
        private Entry<Object, Object> upcoming;
        Entry<Object, Object> last;

        Walk(MapEntry.Type<E, Object, Object> type) {
            this.type = type;
            lineUp();
        }

        private void lineUp() {
            upcoming = null;
            while (upcoming == null && entries.hasNext()) {
                Entry<Object, Object> entry = entries.next();
                if (isLinked(entry)) {
                    upcoming = entry;
                }
            }
        }

        @Override
        public boolean hasMoreElements() {
            return upcoming != null;
        }

        @Override
        public E nextElement() {
            if (upcoming == null) {
                throw new NoSuchElementException();
            }
            last = upcoming;
            E result = type.get(last);
            lineUp();
            return result;
        }
    }

    private final class ViewWalk<E> extends Walk<E> implements Iterator<E> {
        ViewWalk(MapEntry.Type<E, Object, Object> type) {
            super(type);
        }

        @Override
        public boolean hasNext() {
            return hasMoreElements();
        }

        @Override
        public E next() {
            return nextElement();
        }

        // Removes whatever the key has now.
        @Override
        public void remove() {
            if (last == null) {
                throw new IllegalStateException();
            }
            removeKey(last.key);
            last = null;
        }
    }

    private synchronized void removeKey(Object key) {
        Entry<Object, Object> entry = find(key, writeHash(key), false, ANY);
        if (entry != null) {
            drop(entry);
        }
    }

    // The mapping is removed only while its value is still the one given (PropertiesWalk).
    private synchronized boolean removeHeld(Object key, Object value) {
        Entry<Object, Object> entry = find(key, key.hashCode(), false, value);
        if (entry == null) {
            return false;
        }
        drop(entry);
        return true;
    }

    @Override
    public Set<Object> keySet() {
        return new SynchronizedCollections.OfSet<>(new PropertiesSet<>(super.keySet()), this);
    }

    @Override
    public Set<Map.Entry<Object, Object>> entrySet() {
        return new SynchronizedCollections.OfSet<>(new PropertiesSet<>(super.entrySet()), this);
    }

    @Override
    public Collection<Object> values() {
        Collection<Object> values = super.values();
        return new SynchronizedCollections.OfCollection<>(new AbstractCollection<Object>() {
            @Override
            public int size() {
                return elementCount;
            }

            @Override
            public boolean contains(Object object) {
                return values.contains(object);
            }

            @Override
            public void clear() {
                values.clear();
            }

            @Override
            public Iterator<Object> iterator() {
                return values.iterator();
            }

            // A value the filter replaced keeps its mapping (PropertiesWalk).
            @Override
            public boolean removeIf(Predicate<? super Object> filter) {
                Objects.requireNonNull(filter);
                boolean removed = false;
                for (ViewWalk<Object> walk = new ViewWalk<>(entry -> entry.getValue()); walk.hasNext();) {
                    Object value = walk.next();
                    if (filter.test(value) && removeHeld(walk.last.key, value)) {
                        removed = true;
                    }
                }
                return removed;
            }
        }, this);
    }

    // The key set or entry set, with the removeAll these two have.
    private static final class PropertiesSet<E> extends AbstractSet<E> {
        private final Set<E> view;

        PropertiesSet(Set<E> view) {
            this.view = view;
        }

        @Override
        public int size() {
            return view.size();
        }

        @Override
        public boolean contains(Object object) {
            return view.contains(object);
        }

        @Override
        public boolean remove(Object object) {
            return view.remove(object);
        }

        @Override
        public void clear() {
            view.clear();
        }

        @Override
        public Iterator<E> iterator() {
            return view.iterator();
        }

        // This set is walked only for a larger set; otherwise the argument is (RemoveAllNull).
        @Override
        public boolean removeAll(Collection<?> c) {
            if (c instanceof Set<?> && c.size() > size()) {
                return super.removeAll(c);
            }
            boolean removed = false;
            for (Object object : c) {
                removed |= view.remove(object);
            }
            return removed;
        }
    }

    // keys() and elements() are not Iterators, as a Hashtable's are.
    @Override
    Enumeration<Object> keyEnumeration() {
        return new Walk<>(entry -> entry.key);
    }

    @Override
    Enumeration<Object> valueEnumeration() {
        return new Walk<>(entry -> entry.getValue());
    }

    @Override
    <E> Iterator<E> viewIterator(MapEntry.Type<E, Object, Object> type) {
        return new ViewWalk<>(type);
    }

    @Override
    public synchronized void forEach(BiConsumer<? super Object, ? super Object> action) {
        Objects.requireNonNull(action);
        for (Entry<Object, Object> entry : held(true)) {
            if (isLinked(entry)) {
                action.accept(entry.key, entry.value);
            }
        }
    }

    // A value the function changed to an unequal one is given to it again (PropertiesWalk).
    @Override
    public synchronized void replaceAll(BiFunction<? super Object, ? super Object, ?> function) {
        Objects.requireNonNull(function);
        for (Entry<Object, Object> entry : held(true)) {
            if (!isLinked(entry)) {
                continue;
            }
            Object given = entry.value;
            while (true) {
                Object result = Objects.requireNonNull(function.apply(entry.key, given));
                // A program's key is looked up again (HashtableCalls). A String's lookup shows nothing.
                Entry<Object, Object> now = entry.key instanceof String && isLinked(entry) ? entry
                        : find(entry.key, entry.key.hashCode(), false, ANY);
                if (now == null) {
                    break;
                }
                if (now.value == given || given.equals(now.value)) {
                    now.value = result;
                    break;
                }
                given = now.value;
            }
        }
    }

    // A function may change the table (PropertiesWalk). A value computed for a mapping that is
    // gone is dropped.
    @Override
    boolean mayStore(Entry<Object, Object> entry, int seen) {
        return seen == modCount || entry == null || isLinked(entry);
    }

    // A null result removes the key's mapping, also one the function put back (PropertiesWalk).
    // The key is not hashed again (ComputeNullOtherKeyHash).
    @Override
    void removeComputed(Entry<Object, Object> entry, Object key) {
        Entry<Object, Object> now = isLinked(entry) ? entry : find(key, entry.hashcode, false, ANY);
        if (now != null) {
            drop(now);
        }
    }

    // While the value of an absent key is computed, every write to that key is refused and reads
    // find nothing. Only keys of its hash code are compared with it (PropertiesComputeGuard). The
    // list is copied, as equals may let a computation end (PropertiesWriteOverlap).
    @Override
    void refuseComputed(Object key, int hash) {
        ArrayList<Guard> guarded = computing == null ? null : computing.get(hash);
        if (guarded != null) {
            for (Object each : guarded.toArray()) {
                Guard guard = (Guard) each;
                if (guard.key == key || key.equals(guard.key)) {
                    throw new IllegalStateException("Recursive update");
                }
            }
        }
    }

    @Override
    long mark() {
        return joined;
    }

    // Whether a mapping of the hash has joined or a computation of it has begun since the mark. It
    // calls nothing of the program's.
    @Override
    boolean overtaken(int hash, long mark) {
        if (joined == mark) {
            return false;
        }
        for (Entry<Object, Object> entry = elementData[(hash & 0x7FFFFFFF) % elementData.length]; entry != null;
                entry = entry.next) {
            if (entry.hashcode == hash && ((PropertiesEntry) entry).number > mark) {
                return true;
            }
        }
        ArrayList<Guard> guarded = computing == null ? null : computing.get(hash);
        // The last begun is the last in the list.
        return guarded != null && guarded.get(guarded.size() - 1).number > mark;
    }

    // A Properties that grows does not ask the key again, as OpenJDK's (PropertiesGrowthCalls).
    @Override
    int hashAfterGrowth(Object key, int hash) {
        return hash;
    }

    @Override
    void guard(Object key, int hash) {
        if (computing == null) {
            computing = new HashMap<>();
        }
        computing.computeIfAbsent(hash, h -> new ArrayList<>()).add(new Guard(key, owner(), ++joined));
    }

    @Override
    void release(int hash) {
        ArrayList<Guard> guarded = computing.get(hash);
        // One thread's computations end innermost first, those of two threads in any order
        // (PropertiesComputeOverlap).
        Thread owner = owner();
        int own = guarded.size() - 1;
        while (guarded.get(own).owner != owner) {
            own--;
        }
        guarded.remove(own);
        if (guarded.isEmpty()) {
            computing.remove(hash);
        }
    }

    private static Thread owner() {
        if (Threads.cooperative()) {
            return Thread.currentThread();
        }
        return null;
    }

    private record Guard(Object key, Thread owner, long number) {
    }

    // The overrides that only call up are the members the JDK declares here.
    @Override
    public synchronized Object put(Object key, Object value) {
        return super.put(key, value);
    }

    @Override
    public synchronized Object putIfAbsent(Object key, Object value) {
        return super.putIfAbsent(key, value);
    }

    @Override
    public synchronized Object remove(Object key) {
        return super.remove(key);
    }

    @Override
    public synchronized Object replace(Object key, Object value) {
        return super.replace(key, value);
    }

    @Override
    public synchronized boolean replace(Object key, Object oldValue, Object newValue) {
        return super.replace(key, oldValue, newValue);
    }

    @Override
    public synchronized Object computeIfAbsent(Object key, Function<? super Object, ?> function) {
        return super.computeIfAbsent(key, function);
    }

    // A null value removes nothing and is no error, and the key is not hashed
    // (PropertiesComputeNulls).
    @Override
    public synchronized boolean remove(Object key, Object value) {
        if (value == null) {
            Objects.requireNonNull(key);
            return false;
        }
        return super.remove(key, value);
    }

    @Override
    public synchronized Object computeIfPresent(Object key,
            BiFunction<? super Object, ? super Object, ?> function) {
        return super.computeIfPresent(key, function);
    }

    @Override
    public synchronized Object compute(Object key, BiFunction<? super Object, ? super Object, ?> function) {
        return super.compute(key, function);
    }

    // Unlike a Hashtable's, a null value is refused, as Map's documentation says.
    @Override
    public synchronized Object merge(Object key, Object value,
            BiFunction<? super Object, ? super Object, ?> function) {
        Objects.requireNonNull(value);
        return super.merge(key, value, function);
    }

    // The table itself is walked, whatever a subclass overrides, and a mapping's key and value are
    // read before either's toString runs (PropertiesText).
    @Override
    public synchronized String toString() {
        StringBuilder text = new StringBuilder("{");
        for (Entry<Object, Object> entry : held(false)) {
            if (!isLinked(entry)) {
                continue;
            }
            Object key = entry.key;
            Object value = entry.value;
            if (text.length() > 1) {
                text.append(", ");
            }
            text.append(key == this ? "(this Map)" : key);
            text.append('=');
            text.append(value == this ? "(this Map)" : value);
        }
        return text.append('}').toString();
    }

    // An entry taken out keeps its value, as the JVM's does (PropertiesEntryRemoved).
    @Override
    void forget(Entry<Object, Object> entry) {
        ((PropertiesEntry) entry).removed = true;
    }

    @Override
    public synchronized void clear() {
        clearMappings();
    }

    // The views and putAll() call no method a subclass can override, as JVM probes show.
    @Override
    synchronized void viewClear() {
        clearMappings();
    }

    @Override
    synchronized Object viewRemove(Object key) {
        return super.remove(key);
    }

    @Override
    public synchronized void putAll(Map<?, ?> map) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            super.put(entry.getKey(), entry.getValue());
        }
    }

    private void clearMappings() {
        for (Entry<Object, Object> head : elementData) {
            for (Entry<Object, Object> entry = head; entry != null; entry = entry.next) {
                forget(entry);
            }
        }
        super.clear();
    }

    // Unlike a Hashtable, a search never answers with an entry that is gone (HashtableEqualsChanges).
    // A value that equals replaced in place is not seen (PropertiesValueReplaced).
    @Override
    boolean stands(Entry<Object, Object> found, int seen) {
        return seen == modCount || isLinked(found);
    }

    // Found without a search, so a walk stays linear.
    @Override
    boolean isLinked(Entry<Object, Object> entry) {
        return !((PropertiesEntry) entry).removed;
    }

    // A nested call is not cut off: a table that holds itself overflows the stack, as on the JVM.
    @Override
    public synchronized int hashCode() {
        return sumHashes(held(false));
    }

    private static boolean agrees(Object theirs, Object mine) {
        return theirs != null && (theirs == mine || theirs.equals(mine));
    }

    // An entry hashes its key again.
    private static final class PropertiesEntry extends Entry<Object, Object> {
        boolean removed;
        final long number;

        PropertiesEntry(Object key, Object value, int hash, long number) {
            super(key, value, hash);
            this.number = number;
        }

        @Override
        public Object setValue(Object newValue) {
            Objects.requireNonNull(newValue);
            key.hashCode();
            return super.setValue(newValue);
        }

        // Its own key and value are asked (PropertiesEntryAsks).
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
    // key or value changes the table inside equals, or switches to a task that does, looks again.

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
        loadFrom(myInputStream);
    }

    /**
     * Loads key-value pairs from the specified {@link TReader}.
     * This method wraps the reader in a {@link MyReader} and delegates to the internal
     * {@link #loadFrom(StreamOrReader)} method.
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
        loadFrom(myReader);
    }

    // What readLine() found: a line with more input after it, the last line, or no further line.
    private static final int LINE = 0;
    private static final int LAST_LINE = 1;
    private static final int END = 2;

    // Parsed as the documentation of load(Reader) describes: logical lines, then key and element,
    // then escapes.
    private synchronized void loadFrom(StreamOrReader source) throws IOException {
        StringBuilder line = new StringBuilder();
        int found;
        do {
            found = readLine(source, line);
            if (found != END) {
                putLine(line);
            }
        } while (found == LINE);
    }

    // The next logical line, without its leading white space and its continuations. Input that ends
    // right after a continuing backslash, or one line end after it, has a line even if it is empty
    // (PropertiesLoadEscapes).
    private static int readLine(StreamOrReader source, StringBuilder line) throws IOException {
        line.setLength(0);
        boolean atStart = true;
        boolean escaping = false;
        boolean continued = false;
        boolean afterReturn = false;
        while (true) {
            int c = source.read();
            if (c == -1) {
                return line.length() > 0 || continued ? LAST_LINE : END;
            }
            if (afterReturn) {
                afterReturn = false;
                if (c == '\n') {
                    continued = false;
                    continue;
                }
            }
            if (c == '\n' || c == '\r') {
                if (escaping) {
                    line.setLength(line.length() - 1);
                    escaping = false;
                    atStart = true;
                    continued = true;
                    afterReturn = c == '\r';
                } else if (line.length() > 0) {
                    return LINE;
                } else {
                    atStart = true;
                    continued = false;
                }
                continue;
            }
            continued = false;
            if (atStart && isSpace((char) c)) {
                continue;
            }
            if (line.length() == 0 && (c == '#' || c == '!')) {
                do {
                    c = source.read();
                } while (c != -1 && c != '\n' && c != '\r');
                if (c == -1) {
                    return END;
                }
                continue;
            }
            atStart = false;
            escaping = c == '\\' && !escaping;
            line.append((char) c);
        }
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\f';
    }

    private static int skipSpaces(CharSequence line, int from) {
        while (from < line.length() && isSpace(line.charAt(from))) {
            from++;
        }
        return from;
    }

    private void putLine(CharSequence line) {
        int length = line.length();
        int end = 0;
        while (end < length) {
            char c = line.charAt(end);
            if (c == '=' || c == ':' || isSpace(c)) {
                break;
            }
            end += c == '\\' ? 2 : 1;
        }
        end = Math.min(end, length);
        int start = skipSpaces(line, end);
        if (start < length && (line.charAt(start) == '=' || line.charAt(start) == ':')) {
            start = skipSpaces(line, start + 1);
        }
        put(unescape(line, 0, end), unescape(line, start, length));
    }

    private static String unescape(CharSequence line, int from, int to) {
        StringBuilder text = new StringBuilder(to - from);
        int i = from;
        while (i < to) {
            char c = line.charAt(i++);
            if (c == '\\') {
                // A backslash that ends the input is dropped.
                if (i == to) {
                    break;
                }
                c = line.charAt(i++);
                switch (c) {
                    case 't' -> c = '\t';
                    case 'n' -> c = '\n';
                    case 'r' -> c = '\r';
                    case 'f' -> c = '\f';
                    case 'u' -> {
                        if (to - i < 4) {
                            throw malformedEscape();
                        }
                        int code = 0;
                        for (int last = i + 4; i < last; i++) {
                            // The hex digits of an escape are the ASCII ones.
                            char hex = line.charAt(i);
                            int digit = hex < 128 ? Character.digit(hex, 16) : -1;
                            if (digit < 0) {
                                throw malformedEscape();
                            }
                            code = code << 4 | digit;
                        }
                        c = (char) code;
                    }
                    default -> { }
                }
            }
            text.append(c);
        }
        return text.toString();
    }

    // The message is the JVM's (PropertiesLoadEscapes).
    private static IllegalArgumentException malformedEscape() {
        return new IllegalArgumentException("Malformed \\uxxxx encoding.");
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

    // A BufferedWriter gets a write and a newLine for each line, so that a subclass sees the
    // lines. Any other writer, and a stream, get the whole text in one write. Then the target is
    // flushed and left open (PropertiesStoreCalls).
    public void store(Writer writer, String comments) throws IOException {
        Objects.requireNonNull(writer);
        List<String> lines = storeLines(comments, false);
        if (writer instanceof BufferedWriter buffered) {
            for (String line : lines) {
                buffered.write(line);
                buffered.newLine();
            }
        } else {
            writer.write(joinLines(lines));
        }
        writer.flush();
    }

    public void store(OutputStream out, String comments) throws IOException {
        Objects.requireNonNull(out);
        out.write(joinLines(storeLines(comments, true)).getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    // The comment, the date and the entries, without line ends. Only the entries are read with
    // the table locked.
    private List<String> storeLines(String comments, boolean escapeUnicode) {
        List<String> lines = new ArrayList<>();
        if (comments != null) {
            writeComments(lines, comments);
        }
        String date = StartupProperties.propertiesDate();
        if (date != null) {
            writeComments(lines, date);
        } else {
            lines.add("#" + new Date());
        }
        synchronized (this) {
            for (Map.Entry<Object, Object> entry : storeOrder()) {
                var line = new StringBuilder();
                escape(line, (String) entry.getKey(), true, escapeUnicode);
                line.append('=');
                escape(line, (String) entry.getValue(), false, escapeUnicode);
                lines.add(line.toString());
            }
        }
        return lines;
    }

    private static String joinLines(List<String> lines) {
        var text = new StringBuilder();
        for (String line : lines) {
            text.append(line).append(System.lineSeparator());
        }
        return text.toString();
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
    private static void writeComments(List<String> lines, String comments) {
        var line = new StringBuilder("#");
        int length = comments.length();
        for (int i = 0; i < length; i++) {
            char c = comments.charAt(i);
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < length && comments.charAt(i + 1) == '\n') {
                    i++;
                }
                lines.add(line.toString());
                line.setLength(0);
                char next = i + 1 < length ? comments.charAt(i + 1) : 0;
                if (next != '#' && next != '!') {
                    line.append('#');
                }
            } else if (c > 0xff) {
                appendUnicode(line, c);
            } else {
                line.append(c);
            }
        }
        lines.add(line.toString());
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
        return Collections.unmodifiableSet(selected);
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
