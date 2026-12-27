import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

// What clone() of each Cloneable collection calls on a subclass that overrides its methods, and what
// the copy holds after the original changes. Then the two sorted maps with an entrySet() that returns
// other entries, clones of sorted-set views, and views asked for before cloning.
// Not here: the JVM's skip-list copy of a non-empty map whose entrySet() is empty shares the
// original's entries.
public class CloneCalls {
    static List<String> log = new ArrayList<>();
    static void note(String name) { log.add(name); }
    enum Day { MON, TUE, WED }

    static class AL<E> extends ArrayList<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public E get(int i) { note("get"); return super.get(i); }
        @Override public void add(int i, E e) { note("add"); super.add(i, e); }
        @Override public ListIterator<E> listIterator(int i) { note("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { note("addAll"); return super.addAll(i, c); }
    }
    static class LL<E> extends LinkedList<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public E get(int i) { note("get"); return super.get(i); }
        @Override public void add(int i, E e) { note("add"); super.add(i, e); }
        @Override public ListIterator<E> listIterator(int i) { note("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { note("addAll"); return super.addAll(i, c); }
        @Override public void addFirst(E e) { note("addFirst"); super.addFirst(e); }
        @Override public void addLast(E e) { note("addLast"); super.addLast(e); }
        @Override public boolean offer(E e) { note("offer"); return super.offer(e); }
        @Override public boolean offerLast(E e) { note("offerLast"); return super.offerLast(e); }
    }
    static class AD<E> extends ArrayDeque<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public void addFirst(E e) { note("addFirst"); super.addFirst(e); }
        @Override public void addLast(E e) { note("addLast"); super.addLast(e); }
        @Override public boolean offer(E e) { note("offer"); return super.offer(e); }
        @Override public boolean offerLast(E e) { note("offerLast"); return super.offerLast(e); }
    }
    static class VE<E> extends Vector<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public E get(int i) { note("get"); return super.get(i); }
        @Override public void add(int i, E e) { note("add"); super.add(i, e); }
        @Override public ListIterator<E> listIterator(int i) { note("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { note("addAll"); return super.addAll(i, c); }
        @Override public void addElement(E e) { note("addElement"); super.addElement(e); }
        @Override public E elementAt(int i) { note("elementAt"); return super.elementAt(i); }
    }
    static class ST<E> extends Stack<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public E get(int i) { note("get"); return super.get(i); }
        @Override public void add(int i, E e) { note("add"); super.add(i, e); }
        @Override public ListIterator<E> listIterator(int i) { note("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { note("addAll"); return super.addAll(i, c); }
        @Override public E push(E e) { note("push"); return super.push(e); }
        @Override public E elementAt(int i) { note("elementAt"); return super.elementAt(i); }
    }
    static class HM<K, V> extends HashMap<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
    }
    static class LHM<K, V> extends LinkedHashMap<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
        @Override public V putFirst(K k, V v) { note("putFirst"); return super.putFirst(k, v); }
        @Override public V putLast(K k, V v) { note("putLast"); return super.putLast(k, v); }
        @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { note("removeEldestEntry"); return false; }
    }
    static class HS<E> extends HashSet<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
    }
    static class LHS<E> extends LinkedHashSet<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public void addFirst(E e) { note("addFirst"); super.addFirst(e); }
        @Override public void addLast(E e) { note("addLast"); super.addLast(e); }
    }
    static class TM<K, V> extends TreeMap<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
        @Override public Comparator<? super K> comparator() { note("comparator"); return super.comparator(); }
        @Override public K firstKey() { note("firstKey"); return super.firstKey(); }
        @Override public Map.Entry<K, V> firstEntry() { note("firstEntry"); return super.firstEntry(); }
        @Override public NavigableSet<K> navigableKeySet() { note("navigableKeySet"); return super.navigableKeySet(); }
    }
    static class TS<E> extends TreeSet<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public Comparator<? super E> comparator() { note("comparator"); return super.comparator(); }
        @Override public E first() { note("first"); return super.first(); }
    }
    static class IHM<K, V> extends IdentityHashMap<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
    }
    static class HT<K, V> extends Hashtable<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
        @Override protected void rehash() { note("rehash"); super.rehash(); }
    }
    static class CSLM<K, V> extends ConcurrentSkipListMap<K, V> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public V get(Object k) { note("get"); return super.get(k); }
        @Override public V put(K k, V v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends K, ? extends V> m) { note("putAll"); super.putAll(m); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { note("containsValue"); return super.containsValue(v); }
        @Override public Set<Map.Entry<K, V>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public NavigableSet<K> keySet() { note("keySet"); return super.keySet(); }
        @Override public Collection<V> values() { note("values"); return super.values(); }
        @Override public void forEach(BiConsumer<? super K, ? super V> a) { note("forEach"); super.forEach(a); }
        @Override public V remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public V putIfAbsent(K k, V v) { note("putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public V computeIfAbsent(K k, Function<? super K, ? extends V> f) { note("computeIfAbsent"); return super.computeIfAbsent(k, f); }
        @Override public V merge(K k, V v, BiFunction<? super V, ? super V, ? extends V> f) { note("merge"); return super.merge(k, v, f); }
        @Override public Comparator<? super K> comparator() { note("comparator"); return super.comparator(); }
        @Override public K firstKey() { note("firstKey"); return super.firstKey(); }
        @Override public Map.Entry<K, V> firstEntry() { note("firstEntry"); return super.firstEntry(); }
    }
    static class CSLS<E> extends ConcurrentSkipListSet<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public Comparator<? super E> comparator() { note("comparator"); return super.comparator(); }
        @Override public E first() { note("first"); return super.first(); }
    }
    static class COW<E> extends CopyOnWriteArrayList<E> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public boolean add(E e) { note("add"); return super.add(e); }
        @Override public boolean addAll(Collection<? extends E> c) { note("addAll"); return super.addAll(c); }
        @Override public Iterator<E> iterator() { note("iterator"); return super.iterator(); }
        @Override public Spliterator<E> spliterator() { note("spliterator"); return super.spliterator(); }
        @Override public void forEach(Consumer<? super E> a) { note("forEach"); super.forEach(a); }
        @Override public Object[] toArray() { note("toArray"); return super.toArray(); }
        @Override public <T> T[] toArray(T[] a) { note("toArray"); return super.toArray(a); }
        @Override public boolean contains(Object o) { note("contains"); return super.contains(o); }
        @Override public void clear() { note("clear"); super.clear(); }
        @Override public boolean remove(Object o) { note("remove"); return super.remove(o); }
        @Override public boolean removeAll(Collection<?> c) { note("removeAll"); return super.removeAll(c); }
        @Override public boolean removeIf(Predicate<? super E> p) { note("removeIf"); return super.removeIf(p); }
        @Override public E get(int i) { note("get"); return super.get(i); }
        @Override public void add(int i, E e) { note("add"); super.add(i, e); }
        @Override public ListIterator<E> listIterator(int i) { note("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { note("addAll"); return super.addAll(i, c); }
    }
    static class PR extends Properties {
        @Override public int size() { note("size"); return super.size(); }
        @Override public boolean isEmpty() { note("isEmpty"); return super.isEmpty(); }
        @Override public Object get(Object k) { note("get"); return super.get(k); }
        @Override public Object put(Object k, Object v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<?, ?> m) { note("putAll"); super.putAll(m); }
        @Override public Set<Map.Entry<Object, Object>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<Object> keySet() { note("keySet"); return super.keySet(); }
        @Override public Object remove(Object k) { note("remove"); return super.remove(k); }
        @Override public void forEach(BiConsumer<? super Object, ? super Object> a) { note("forEach"); super.forEach(a); }
        @Override protected void rehash() { note("rehash"); super.rehash(); }
    }
    static class EM extends EnumMap<Day, String> {
        @Override public int size() { note("size"); return super.size(); }
        @Override public String get(Object k) { note("get"); return super.get(k); }
        @Override public String put(Day k, String v) { note("put"); return super.put(k, v); }
        @Override public void putAll(Map<? extends Day, ? extends String> m) { note("putAll"); super.putAll(m); }
        @Override public Set<Map.Entry<Day, String>> entrySet() { note("entrySet"); return super.entrySet(); }
        @Override public Set<Day> keySet() { note("keySet"); return super.keySet(); }
        @Override public boolean containsKey(Object k) { note("containsKey"); return super.containsKey(k); }
        @Override public void clear() { note("clear"); super.clear(); }
        EM() { super(Day.class); }
    }

    static <T> Set<T> watched(Set<T> real, int claim) {
        return new AbstractSet<T>() {
            public Iterator<T> iterator() {
                log.add("iterator");
                var it = real.iterator();
                return new Iterator<T>() {
                    public boolean hasNext() { log.add("hasNext"); return it.hasNext(); }
                    public T next() { log.add("next"); return it.next(); }
                };
            }
            public int size() { log.add("size"); return claim < 0 ? real.size() : claim; }
            @Override public Object[] toArray() { log.add("toArray"); return real.toArray(); }
            @Override public <A> A[] toArray(A[] a) { log.add("toArray(a)"); return real.toArray(a); }
            @Override public Spliterator<T> spliterator() { log.add("spliterator"); return real.spliterator(); }
        };
    }

    static Set<Map.Entry<String, String>> entries(String... pairs) {
        var out = new LinkedHashSet<Map.Entry<String, String>>();
        for (int i = 0; i < pairs.length; i += 2) out.add(new AbstractMap.SimpleEntry<>(pairs[i], pairs[i + 1]));
        return out;
    }

    static void otherEntrySets() {
        Map<String, Set<Map.Entry<String, String>>> lies = new LinkedHashMap<>();
        lies.put("fewer", entries("p", "1"));
        lies.put("more", entries("p", "1", "q", "2", "r", "3", "s", "4"));
        lies.put("none", entries());
        lies.put("unsorted", entries("r", "3", "p", "1", "q", "2"));
        lies.put("twice", entries("p", "1", "p", "2", "p", "3"));
        lies.put("null key", entries(null, "1", "q", "2", "r", "3"));
        lies.put("null value", entries("p", null, "q", "2", "r", "3"));
        lies.put("null entry", new LinkedHashSet<>(Arrays.asList((Map.Entry<String, String>) null)));
        for (var held : new String[][] {{"a", "b", "c"}, {}}) {
            lies.forEach((name, lie) -> {
                for (boolean skip : new boolean[] {false, true}) {
                    if (skip && held.length > 0 && name.equals("none")) {
                        continue;
                    }
                    Map<String, String> m = skip
                            ? new ConcurrentSkipListMap<>() { @Override public Set<Map.Entry<String, String>> entrySet() { log.add("entrySet"); return watched(lie, -1); } }
                            : new TreeMap<>() { @Override public Set<Map.Entry<String, String>> entrySet() { log.add("entrySet"); return watched(lie, -1); } };
                    for (var k : held) m.put(k, k);
                    log.clear();
                    var label = (skip ? "skip " : "tree ") + held.length + " " + name;
                    try {
                        Object c = skip ? ((ConcurrentSkipListMap<?, ?>) (Object) clone(m)) : clone(m);
                        var copy = (NavigableMap<?, ?>) c;
                        var during = String.join(",", log);
                        var out = new StringBuilder();
                        Object k = null;
                        @SuppressWarnings("unchecked")
                        var typed = (NavigableMap<String, String>) copy;
                        var first = typed.firstEntry();
                        for (int i = 0; first != null && i < 10; i++) {
                            out.append(first.getKey()).append('=').append(first.getValue()).append(' ');
                            first = first.getKey() == null ? null : typed.higherEntry(first.getKey());
                        }
                        System.out.println(label + " [" + during + "] size " + typed.size() + " walk " + out + (name.equals("unsorted") ? "" : "get q " + typed.get("q")));
                    } catch (RuntimeException e) {
                        System.out.println(label + " [" + String.join(",", log) + "] " + e.getClass().getSimpleName());
                    }
                }
            });
        }
    }

    static Object clone(Map<String, String> m) {
        return m instanceof TreeMap<String, String> t ? t.clone() : ((ConcurrentSkipListMap<String, String>) m).clone();
    }

    static void views() {
        var r = new TreeMap<String, String>(Comparator.reverseOrder());
        r.put("a", "1");
        r.put("b", "2");
        var rc = (TreeMap<String, String>) r.clone();
        rc.put("c", "3");
        System.out.println("reverse " + rc + " " + r + " " + (rc.comparator() == r.comparator()));

        var set = new TreeSet<>(List.of("a", "b", "c", "d"));
        for (var view : List.of(set.headSet("c"), set.tailSet("c"), set.subSet("b", "d"), set.descendingSet(), set.headSet("a"))) {
            var c = (TreeSet<String>) ((TreeSet<String>) view).clone();
            var added = "";
            try {
                c.add("bb");
                c.add("zz");
            } catch (IllegalArgumentException e) {
                added = " IAE";
            }
            System.out.println("tree view clone " + c + added + " original " + set);
            set.remove("bb");
            set.remove("zz");
        }
        var skip = new ConcurrentSkipListSet<>(List.of("a", "b", "c", "d"));
        for (var view : List.of(skip.headSet("c"), skip.tailSet("c"), skip.subSet("b", "d"), skip.descendingSet(), skip.headSet("a"))) {
            var c = (ConcurrentSkipListSet<String>) ((ConcurrentSkipListSet<String>) view).clone();
            var added = "";
            try {
                c.add("bb");
                c.add("zz");
            } catch (IllegalArgumentException e) {
                added = " IAE";
            }
            System.out.println("skip view clone " + c + added + " original " + skip);
            skip.remove("bb");
            skip.remove("zz");
        }
        for (Object view : new Object[] {new LinkedList<>(List.of(1)).reversed(), new ArrayList<>(List.of(1)).subList(0, 1),
                new ArrayDeque<>(List.of(1)).reversed(), new TreeMap<>(Map.of(1, 1)).headMap(2),
                new ConcurrentSkipListMap<>(Map.of(1, 1)).headMap(2), new TreeSet<>(Set.of(1)).reversed(),
                new LinkedHashSet<>(Set.of(1)).reversed(), new Vector<>(List.of(1)).subList(0, 1)}) {
            System.out.println("view cloneable " + (view instanceof Cloneable));
        }
    }

    // A map whose views were asked for before clone() gives the copy views of its own.
    static void cachedViews() {
        for (Map<String, String> m : List.<Map<String, String>>of(new HashMap<>(), new LinkedHashMap<>(), new TreeMap<>(),
                new IdentityHashMap<>(), new Hashtable<>(), new ConcurrentSkipListMap<>())) {
            m.put("a", "1");
            var keys = m.keySet();
            var values = m.values();
            var entries = m.entrySet();
            @SuppressWarnings("unchecked")
            var copy = (Map<String, String>) copyOf(m);
            copy.put("b", "2");
            m.put("c", "3");
            System.out.println(new TreeSet<>(copy.keySet()) + " " + copy.values().size() + " " + copy.entrySet().size()
                    + " " + new TreeSet<>(keys) + " " + values.size() + " " + entries.size());
        }
    }

    static Object copyOf(Map<?, ?> m) {
        return switch (m) {
            case LinkedHashMap<?, ?> x -> x.clone();
            case HashMap<?, ?> x -> x.clone();
            case TreeMap<?, ?> x -> x.clone();
            case IdentityHashMap<?, ?> x -> x.clone();
            case Hashtable<?, ?> x -> x.clone();
            case ConcurrentSkipListMap<?, ?> x -> x.clone();
            default -> throw new AssertionError();
        };
    }

    public static void main(String[] args) {
        otherEntrySets();
        views();
        cachedViews();
        {
            AL<String> x = new AL<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (AL<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("AL two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            AL<String> x = new AL<>();
            
            log.clear();
            var y = (AL<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("AL empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LL<String> x = new LL<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (LL<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("LL two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LL<String> x = new LL<>();
            
            log.clear();
            var y = (LL<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("LL empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            AD<String> x = new AD<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (AD<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("AD two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            AD<String> x = new AD<>();
            
            log.clear();
            var y = (AD<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("AD empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            VE<String> x = new VE<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (VE<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("VE two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            VE<String> x = new VE<>();
            
            log.clear();
            var y = (VE<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("VE empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            ST<String> x = new ST<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (ST<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("ST two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            ST<String> x = new ST<>();
            
            log.clear();
            var y = (ST<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("ST empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            HM<String, String> x = new HM<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (HM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("HM two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            HM<String, String> x = new HM<>();
            
            log.clear();
            var y = (HM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("HM empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LHM<String, String> x = new LHM<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (LHM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("LHM two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LHM<String, String> x = new LHM<>();
            
            log.clear();
            var y = (LHM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("LHM empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            HS<String> x = new HS<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (HS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("HS two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            HS<String> x = new HS<>();
            
            log.clear();
            var y = (HS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("HS empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LHS<String> x = new LHS<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (LHS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("LHS two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            LHS<String> x = new LHS<>();
            
            log.clear();
            var y = (LHS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("LHS empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            TM<String, String> x = new TM<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (TM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("TM two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            TM<String, String> x = new TM<>();
            
            log.clear();
            var y = (TM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("TM empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            TS<String> x = new TS<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (TS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("TS two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            TS<String> x = new TS<>();
            
            log.clear();
            var y = (TS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("TS empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            IHM<String, String> x = new IHM<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (IHM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("IHM two " + during + " " + new TreeMap<>(y) + " " + new TreeMap<>(x) + " " + (y.getClass() == x.getClass()));
        }
        {
            IHM<String, String> x = new IHM<>();
            
            log.clear();
            var y = (IHM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("IHM empty " + during + " " + new TreeMap<>(y) + " " + new TreeMap<>(x) + " " + (y.getClass() == x.getClass()));
        }
        {
            HT<String, String> x = new HT<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (HT<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("HT two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            HT<String, String> x = new HT<>();
            
            log.clear();
            var y = (HT<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("HT empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            CSLM<String, String> x = new CSLM<>();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (CSLM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("CSLM two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            CSLM<String, String> x = new CSLM<>();
            
            log.clear();
            var y = (CSLM<String, String>) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("CSLM empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            CSLS<String> x = new CSLS<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (CSLS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("CSLS two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            CSLS<String> x = new CSLS<>();
            
            log.clear();
            var y = (CSLS<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("CSLS empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            COW<String> x = new COW<>();
            x.add("b"); x.add("a");
            log.clear();
            var y = (COW<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("COW two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            COW<String> x = new COW<>();
            
            log.clear();
            var y = (COW<String>) x.clone();
            var during = List.copyOf(log);
            x.add("c");
            System.out.println("COW empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            PR x = new PR();
            x.put("b", "2"); x.put("a", "1");
            log.clear();
            var y = (PR) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("PR two " + during + " " + new TreeMap<>(y) + " " + new TreeMap<>(x) + " " + (y.getClass() == x.getClass()));
        }
        {
            PR x = new PR();
            
            log.clear();
            var y = (PR) x.clone();
            var during = List.copyOf(log);
            x.put("c", "3");
            System.out.println("PR empty " + during + " " + new TreeMap<>(y) + " " + new TreeMap<>(x) + " " + (y.getClass() == x.getClass()));
        }
        {
            var x = new EM();
            x.put(Day.TUE, "2"); x.put(Day.MON, "1");
            log.clear();
            var y = x.clone();
            var during = List.copyOf(log);
            x.put(Day.WED, "3");
            System.out.println("EM two " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
        {
            var x = new EM();
            
            log.clear();
            var y = x.clone();
            var during = List.copyOf(log);
            x.put(Day.WED, "3");
            System.out.println("EM empty " + during + " " + y + " " + x + " " + (y.getClass() == x.getClass()));
        }
    }
}
