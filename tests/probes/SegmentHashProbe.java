import java.lang.foreign.*;
import java.util.*;
import static java.lang.foreign.ValueLayout.*;

// What a segment's hash code depends on: which segments are equal, whether equal ones hash
// alike, and whether asking needs the segment's thread or a live scope. It prints no hash.
// Run with: java tests/probes/SegmentHashProbe.java
public class SegmentHashProbe {
    static void pair(String name, MemorySegment x, MemorySegment y) {
        System.out.println(name + ": equals=" + x.equals(y) + " sameHash=" + (x.hashCode() == y.hashCode()));
    }

    public static void main(String[] args) throws Exception {
        Arena a = Arena.ofConfined();
        Arena b = Arena.ofShared();
        MemorySegment s = a.allocate(64, 16);
        long at = s.address();
        pair("shorter slice", s, s.asSlice(0, 4));
        pair("empty slice", s, s.asSlice(0, 0));
        pair("later slice", s, s.asSlice(16));
        pair("read only", s, s.asReadOnly());
        pair("other scope", s, s.reinterpret(8, b, null));
        pair("ofAddress", s, MemorySegment.ofAddress(at));
        MemorySegment holder = a.allocate(ADDRESS);
        holder.set(ADDRESS, 0, s);
        pair("read back", s, holder.get(ADDRESS, 0));
        pair("NULL, ofAddress(0)", MemorySegment.NULL, MemorySegment.ofAddress(0));
        pair("NULL, sized zero", MemorySegment.NULL, MemorySegment.NULL.reinterpret(8));

        int before = s.hashCode();
        Thread other = new Thread(() -> System.out.println("other thread: same=" + (s.hashCode() == before)));
        other.start();
        other.join();
        a.close();
        System.out.println("after close: same=" + (s.hashCode() == before) + " equals=" + s.equals(MemorySegment.ofAddress(at)));
        b.close();
    }
}
