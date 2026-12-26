import java.util.*;

/** The calls getBundle makes on a Control while it searches, and what it returns or throws. */
public class BundleSearch {
    static class B extends ListResourceBundle {
        final String tag; B(String t) { tag = t; }
        protected Object[][] getContents() { return new Object[][] {{tag, tag}}; }
        ResourceBundle up() { return parent; }
    }
    static class C extends ResourceBundle.Control {
        final Set<String> have;
        final Map<String, List<Locale>> lists = new HashMap<>();
        final Map<String, Locale> fall = new HashMap<>();
        int fallbacks;
        // Printed sorted: the JVM asks for a list's bundles from the root up.
        final Set<String> asked = new TreeSet<>();
        C(String... h) { have = new HashSet<>(List.of(h)); }
        static String n(Locale l) { return l == null ? "null" : "'" + l + "'"; }
        @Override public List<String> getFormats(String b) { return FORMAT_CLASS; }
        @Override public List<Locale> getCandidateLocales(String b, Locale l) {
            System.out.println("  candidates " + b + " " + n(l));
            if (lists.containsKey(l.toString())) return lists.get(l.toString());
            return super.getCandidateLocales(b, l);
        }
        @Override public Locale getFallbackLocale(String b, Locale l) {
            Locale r = ++fallbacks > 5 ? null : fall.get(l.toString());
            System.out.println("  fallback " + b + " " + n(l) + " -> " + n(r));
            return r;
        }
        @Override public ResourceBundle newBundle(String b, Locale l, String f, ClassLoader cl, boolean reload) {
            asked.add(n(l));
            return have.contains(l.toString()) ? new B("b_" + l) : null;
        }
    }
    static void get(String base, Locale l, ResourceBundle.Control c) {
        if (c instanceof C x) x.fallbacks = 0;
        System.out.println(base + " " + C.n(l));
        if (c instanceof C x) x.asked.clear();
        try {
            ResourceBundle r = ResourceBundle.getBundle(base, l, c);
            StringBuilder s = new StringBuilder();
            for (ResourceBundle x = r; x != null; x = ((B) x).up()) s.append(" ").append(((B) x).tag).append(" loc ").append(C.n(x.getLocale()));
            System.out.println(" =" + s);
            if (c instanceof C x) System.out.println(" asked " + x.asked);
        } catch (MissingResourceException e) {
            System.out.println(" missing [" + e.getMessage() + "] class [" + e.getClassName() + "] key [" + e.getKey() + "] cause " + e.getCause());
        } catch (Throwable e) {
            System.out.println(" threw " + e.getClass().getName() + " " + e.getMessage() + " cause " + e.getCause());
        }
    }
    static void refuses(Runnable call) {
        try {
            call.run();
            System.out.println("returned");
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
    }
    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        Locale it = Locale.ITALY, fr = Locale.FRANCE, de = Locale.GERMANY, root = Locale.ROOT;
        C c = new C("fr_FR", ""); c.fall.put("it_IT", fr);
        get("one", it, c); get("one", it, c); get("one", fr, c); get("one", root, c);
        c = new C(""); c.fall.put("it_IT", fr); c.fall.put("fr_FR", de);
        get("two", it, c); get("two", it, c);
        c = new C("de"); c.fall.put("it_IT", fr); c.fall.put("fr_FR", de);
        get("three", it, c);
        c = new C(); c.fall.put("it_IT", fr); c.fall.put("fr_FR", de);
        get("four", it, c);
        c = new C(""); c.lists.put("it_IT", List.of(root)); c.fall.put("it_IT", fr);
        get("only", it, c); get("only", it, c);
        c = new C("fr"); c.lists.put("it_IT", List.of(root)); c.fall.put("it_IT", fr);
        get("onlymissing", it, c);
        c = new C(""); c.fall.put("it_IT", fr); c.lists.put("fr_FR", List.of(root));
        get("laterOnly", it, c);
        c = new C(""); c.fall.put("it_IT", fr); c.lists.put("fr_FR", List.of(fr));
        get("held", it, c);
        c = new C("it"); c.lists.put("it_IT", List.of(it, Locale.ITALIAN)); c.fall.put("it_IT", fr);
        get("noroot", it, c);
        c = new C(""); c.fall.put("it_IT", it);
        get("same", it, c);
        c = new C(); c.fall.put("it_IT", it);
        get("sameMissing", it, c);
        c = new C(""); c.fall.put("it_IT", fr); c.fall.put("fr_FR", it);
        get("cycle", it, c);
        c = new C(""); c.fall.put("", fr);
        get("fromRoot", root, c);
        c = new C(); get("script", Locale.forLanguageTag("sr-Latn-RS"), c);
        c = new C(""); c.lists.put("it_IT", null); get("nulllist", it, c);
        c = new C(""); c.lists.put("it_IT", List.of()); get("emptylist", it, c);
        c = new C(""); c.lists.put("fr_FR", List.of()); c.fall.put("it_IT", fr); get("emptylater", it, c);
        C inner0 = new C("");
        refuses(() -> ResourceBundle.getBundle(null, it, inner0)); refuses(() -> ResourceBundle.getBundle("x", (Locale) null, inner0)); refuses(() -> ResourceBundle.getBundle("x", it, (ResourceBundle.Control) null));
        get("thrown", it, new C("") { @Override public List<Locale> getCandidateLocales(String b, Locale l) { throw new IllegalStateException("cand"); } });
        get("thrownFallback", it, new C() { @Override public Locale getFallbackLocale(String b, Locale l) { throw new IllegalStateException("fall"); } });
        C inner = new C("");
        get("outer", root, new C("") { @Override public List<Locale> getCandidateLocales(String b, Locale l) { get("inner", it, inner); return List.of(root); } });
    }
}
