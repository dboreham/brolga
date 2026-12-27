import java.lang.ref.WeakReference;

public class LiteralIdentity {
    static final String CONSTANT = "literal constant";
    static class Other {
        static String same() { return "equal across classes"; }
        static String constant() { return "literal " + "constant"; }
        static String late() { return "late literal"; }
    }
    static class Prepared {
        static final String VALUE = "prepared constant";
        static void touch(String held) { System.out.println(held.length()); }
    }
    static String made(char[] units) { return new String(units); }
    public static void main(String[] args) {
        System.out.println("equal across classes" == Other.same());
        System.out.println(CONSTANT == Other.constant());
        String early = made(new char[] {'l','a','t','e',' ','l','i','t','e','r','a','l'}).intern();
        System.out.println(early == Other.late());
        WeakReference<String> weak = new WeakReference<>(early);
        early = null;
        for (int i = 0; i < 100; i++) { byte[] noise = new byte[16384]; noise[0] = (byte)i; }
        System.gc();
        System.out.println(weak.get() == Other.late());
        System.out.println(Other.late().intern() == Other.late());
        System.out.println(LiteralIdentity.class.getName().intern() == "LiteralIdentity");
        System.out.println("\u0000\ud800\udfff" == made(new char[] {0, 0xd800, 0xdfff}).intern());
        String prepared = made(new char[] {
            'p','r','e','p','a','r','e','d',' ','c','o','n','s','t','a','n','t'}).intern();
        WeakReference<String> preparedWeak = new WeakReference<>(prepared);
        Prepared.touch(prepared);
        prepared = null;
        System.gc();
        System.out.println(preparedWeak.get() != null);
        System.out.println(preparedWeak.get() == Prepared.VALUE);
        String kept = Other.late();
        System.gc();
        System.out.println(kept == Other.late());
    }
}
