// A call that is inlined keeps its receiver check as an op of its own. A test marks every check
// in `main` as proven, as a wrong optimizer would, so the trap must abort and name the check.
public class InlinedReceiverTrap {
    static Box box;

    static final class Box {
        int six() {
            return 6;
        }
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            System.out.println(new Box().six());
            return;
        }
        System.out.println(box.six());
    }
}
