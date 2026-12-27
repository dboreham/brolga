interface SlotRoot {
    int alpha(int value);
    long omega(long value);
    private int offset() { return 7; }
    default int middle(int value) { return alpha(value) + offset(); }
}
interface SlotLeft extends SlotRoot {}
interface SlotRight extends SlotRoot {}
interface SlotDiamond extends SlotLeft, SlotRight {}
class SlotFirst implements SlotDiamond, SlotRoot {
    public int alpha(int value) { return value + 1; }
    public long omega(long value) { return value + 100; }
}
class SlotSecond implements SlotDiamond {
    public int alpha(int value) { return SlotLazy.value + value; }
    public long omega(long value) { return value * 3; }
    public int middle(int value) { return value - 4; }
}
class SlotLazy {
    static int value = initialize();
    static int initialize() {
        System.out.println("initialized in call");
        return 11;
    }
}
public class InterfaceMethodSlots {
    static void calls(SlotRoot[] values) {
        for (SlotRoot value : values) {
            System.out.println(value.alpha(3));
            System.out.println(value.middle(5));
            System.out.println(value.omega(9));
        }
    }
    public static void main(String[] args) {
        calls(new SlotRoot[] {new SlotFirst(), new SlotSecond(), new SlotFirst()});
    }
}
