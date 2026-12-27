// Category: every concatenation kind at every position in one through five pieces.
public class ConcatPieces {
    static int effects;
    static final class Piece {
        final int id;
        Piece(int id) { this.id = id; }
        public String toString() { effects = effects * 10 + id; Thread.yield(); if (id == 3) throw new IllegalStateException("piece"); return id == 2 ? null : "object" + id; }
    }
    static void show(String s) { System.out.println(s.length()); System.out.println(s.hashCode()); }
    static void pieces(boolean v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(byte v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(short v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(int v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(long v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(char v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(float v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(double v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(String v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void pieces(Object v) {
        show("" + v);
        show("" + v + "x");
        show("x" + v);
        show("" + v + "x" + "x");
        show("x" + v + "x");
        show("x" + "x" + v);
        show("" + v + "x" + "x" + "x");
        show("x" + v + "x" + "x");
        show("x" + "x" + v + "x");
        show("x" + "x" + "x" + v);
        show("" + v + "x" + "x" + "x" + "x");
        show("x" + v + "x" + "x" + "x");
        show("x" + "x" + v + "x" + "x");
        show("x" + "x" + "x" + v + "x");
        show("x" + "x" + "x" + "x" + v);
    }
    static void arrayPieces(Object v) {
        String text = String.valueOf(v);
        System.out.println(("" + v).equals("" + text));
        System.out.println(("" + v + "x").equals("" + text + "x"));
        System.out.println(("" + "x" + v).equals("" + "x" + text));
        System.out.println(("" + v + "x" + "x").equals("" + text + "x" + "x"));
        System.out.println(("" + "x" + v + "x").equals("" + "x" + text + "x"));
        System.out.println(("" + "x" + "x" + v).equals("" + "x" + "x" + text));
        System.out.println(("" + v + "x" + "x" + "x").equals("" + text + "x" + "x" + "x"));
        System.out.println(("" + "x" + v + "x" + "x").equals("" + "x" + text + "x" + "x"));
        System.out.println(("" + "x" + "x" + v + "x").equals("" + "x" + "x" + text + "x"));
        System.out.println(("" + "x" + "x" + "x" + v).equals("" + "x" + "x" + "x" + text));
        System.out.println(("" + v + "x" + "x" + "x" + "x").equals("" + text + "x" + "x" + "x" + "x"));
        System.out.println(("" + "x" + v + "x" + "x" + "x").equals("" + "x" + text + "x" + "x" + "x"));
        System.out.println(("" + "x" + "x" + v + "x" + "x").equals("" + "x" + "x" + text + "x" + "x"));
        System.out.println(("" + "x" + "x" + "x" + v + "x").equals("" + "x" + "x" + "x" + text + "x"));
        System.out.println(("" + "x" + "x" + "x" + "x" + v).equals("" + "x" + "x" + "x" + "x" + text));
    }
    static String field = "";
    public static void main(String[] args) throws InterruptedException {
        pieces((boolean) (false));
        pieces((boolean) (true));
        pieces((byte) (Byte.MIN_VALUE));
        pieces((byte) (0));
        pieces((byte) (Byte.MAX_VALUE));
        pieces((short) (Short.MIN_VALUE));
        pieces((short) (0));
        pieces((short) (Short.MAX_VALUE));
        pieces((int) (Integer.MIN_VALUE));
        pieces((int) (-1));
        pieces((int) (0));
        pieces((int) (9));
        pieces((int) (10));
        pieces((int) (99999));
        pieces((int) (Integer.MAX_VALUE));
        pieces((long) (Long.MIN_VALUE));
        pieces((long) (-1L));
        pieces((long) (0L));
        pieces((long) (Long.MAX_VALUE));
        pieces((char) ('\0'));
        pieces((char) ('x'));
        pieces((char) ('\u00e9'));
        pieces((char) ('\uD800'));
        pieces((char) ('\uFFFF'));
        pieces((float) (Float.NEGATIVE_INFINITY));
        pieces((float) (-Float.MAX_VALUE));
        pieces((float) (-0.0f));
        pieces((float) (0.0f));
        pieces((float) (Float.MIN_VALUE));
        pieces((float) (Float.MAX_VALUE));
        pieces((float) (Float.POSITIVE_INFINITY));
        pieces((float) (Float.NaN));
        pieces((double) (Double.NEGATIVE_INFINITY));
        pieces((double) (-Double.MAX_VALUE));
        pieces((double) (-0.0));
        pieces((double) (0.0));
        pieces((double) (Double.MIN_VALUE));
        pieces((double) (Double.MAX_VALUE));
        pieces((double) (Double.POSITIVE_INFINITY));
        pieces((double) (Double.NaN));
        pieces((String) (null));
        pieces((String) (""));
        pieces((String) ("ascii"));
        pieces((String) ("\u0100\uD800\uDC00\uDFFF"));
        pieces((Object) (null));
        pieces((Object) ("boxed"));
        pieces((Object) (Integer.valueOf(-42)));
        pieces((Object) (Boolean.TRUE));
        pieces((Object) Byte.valueOf((byte)-128));
        pieces((Object) Short.valueOf((short)-32768));
        pieces((Object) Character.valueOf('\uD800'));
        pieces((Object) Long.valueOf(Long.MIN_VALUE));
        pieces((Object) Float.valueOf(-0.0f));
        pieces((Object) Double.valueOf(Double.NaN));
        pieces((Object) (new Piece(1)));
        pieces((Object) (new Piece(2)));
        Object[] arrays = {new int[1], new char[2], new Object[1], new boolean[1], new byte[1], new short[1], new long[1], new float[1], new double[1]};
        for (Object a : arrays) {
            arrayPieces(a);
            String expected = String.valueOf(a);
            System.out.println(("" + a).equals(expected));
            System.out.println(("p" + a + "q").equals("p" + expected + "q"));
        }
        effects = 0;
        show("p" + new Piece(1) + new Piece(2) + new Piece(1));
        System.out.println(effects);
        effects = 0;
        try { show("p" + new Piece(1) + new Piece(3) + new Piece(2)); }
        catch (IllegalStateException e) { System.out.println(e.getMessage()); }
        System.out.println(effects);
        String local = ""; String[] array = {""};
        for (int i=0;i<30;i++) { local += i; array[0] += i; field += i; }
        System.out.println(local.equals(array[0]) && local.equals(field));
        show(-0.0 + "x" + 42 + true + '\uD800');
        Thread worker = Thread.ofVirtual().start(() -> show("v" + new Piece(1) + new Piece(2) + new Piece(1)));
        worker.join();
        String missing = null;
        String empty = "";
        String wide = "\u0100\uD800";
        long edge = Long.MIN_VALUE;
        int intEdge = Integer.MIN_VALUE;
        show(missing + edge);
        show(missing + intEdge);
        show(empty + edge);
        show(wide + edge);
        String part = "piece";
        show("\u0001" + part + "\u0002");
        show(part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part);
        show(part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part);
        show(part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part + part);
        StringBuilder builder = new StringBuilder();
        builder.append("x").append(42).append((Object)null).append(true).append('c').append(0.5f).append(0.25);
        show(builder.toString());
    }
}
