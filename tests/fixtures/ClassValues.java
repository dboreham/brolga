public class ClassValues {
    static int calls;
    public static void main(String[] args) throws Exception {
        ClassValue<String> rec = new ClassValue<>() {
            protected String computeValue(Class<?> t) {
                int n = ++calls;
                if (n == 1) { System.out.println("inner " + get(t)); }
                return "v" + n;
            }
        };
        System.out.println("outer " + rec.get(int.class) + " then " + rec.get(int.class) + " calls " + calls);
        calls = 0;
        ClassValue<String> rm = new ClassValue<>() {
            protected String computeValue(Class<?> t) { int n = ++calls; if (n == 1) remove(t); return "v" + n; }
        };
        System.out.println(rm.get(int.class) + " " + rm.get(int.class) + " calls " + calls);
        calls = 0;
        ClassValue<String> th = new ClassValue<>() {
            protected String computeValue(Class<?> t) { int n = ++calls; if (n == 1) throw new IllegalStateException("boom"); return null; }
        };
        try { th.get(int.class); } catch (IllegalStateException e) { System.out.println(e.getMessage()); }
        System.out.println(th.get(int.class) + " " + th.get(int.class) + " calls " + calls);
        calls = 0;
        ClassValue<String> other = new ClassValue<>() {
            protected String computeValue(Class<?> t) {
                int n = ++calls;
                if (n == 1) { Thread x = new Thread(() -> remove(t)); x.start(); try { x.join(); } catch (InterruptedException e) {} }
                return "v" + n;
            }
        };
        System.out.println(other.get(int.class) + " calls " + calls);
        ClassValue<String> names = new ClassValue<>() {
            protected String computeValue(Class<?> t) { System.out.println("computing " + t.getName()); return t.getName(); }
        };
        Class<?>[] types = {String.class, int.class, int[].class, void.class, Runnable.class, ClassValues.class};
        for (int round = 0; round < 2; round++) {
            for (Class<?> type : types) {
                System.out.println(names.get(type));
            }
        }
        names.remove(String.class);
        names.remove(Long.class);
        System.out.println(names.get(String.class) + " " + names.get(Long.class));
        try { rm.get(null); } catch (NullPointerException e) { System.out.println("get NPE"); }
        try { rm.remove(null); } catch (NullPointerException e) { System.out.println("remove NPE"); }
    }
}
