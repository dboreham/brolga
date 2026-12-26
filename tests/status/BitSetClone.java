import java.util.BitSet;

/** The sizes of a bit set and of its clone, before and after cloning. */
public class BitSetClone {
    public static void main(String[] args) {
        BitSet bits = new BitSet();
        bits.set(640);
        bits.set(1000);
        bits.clear(1000);
        System.out.println("size before " + bits.size());
        BitSet copy = (BitSet) bits.clone();
        System.out.println("original " + bits.size() + " clone " + copy.size() + " equal " + copy.equals(bits));
    }
}
