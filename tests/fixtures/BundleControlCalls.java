import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Every call {@code getBundle} makes on a {@code Control} and on the bundles it returns, in order.
 * Each section uses its own base name, so no section sees another's cache. The calls that load
 * bundle classes are in {@code BundleClassCalls}.
 */
public class BundleControlCalls {
    static final Locale CA = Locale.CANADA_FRENCH;
    static final Locale FR = Locale.FRENCH;
    static final Locale ROOT = Locale.ROOT;
    static final Locale IT = Locale.ITALIAN;
    static final Locale JA = Locale.JAPANESE;

    static int made;

    static String name(Locale locale) {
        return locale == null ? "null" : locale.equals(ROOT) ? "root" : locale.toString();
    }

    static class Bundle extends ResourceBundle {
        final String id;

        Bundle(String id) {
            this.id = id;
        }

        @Override
        protected Object handleGetObject(String key) {
            return null;
        }

        @Override
        public Enumeration<String> getKeys() {
            return Collections.emptyEnumeration();
        }

        @Override
        protected void setParent(ResourceBundle parent) {
            System.out.println("    setParent " + this + " " + getBaseBundleName() + " "
                    + name(getLocale()) + " <- " + parent);
            super.setParent(parent);
        }

        ResourceBundle parent() {
            return parent;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    static class Logging extends ResourceBundle.Control {
        final Set<String> have;
        List<String> formats = List.of("f1", "f2");
        Function<Locale, List<Locale>> candidates;
        Function<Locale, Locale> fallback;
        final Map<String, Supplier<Throwable>> failures = new HashMap<>();
        final Map<String, Long> lives = new HashMap<>();
        long life = TTL_NO_EXPIRATION_CONTROL;
        Throwable timeToLiveFailure;
        Throwable needsReloadFailure;
        boolean reload;
        final Set<String> reloads = new HashSet<>();
        long mark;
        String ownParent;

        Logging(String... have) {
            this.have = new HashSet<>(Arrays.asList(have));
        }

        @SuppressWarnings("unchecked")
        static <T extends Throwable> void rethrow(Throwable thrown) throws T {
            throw (T) thrown;
        }

        @Override
        public List<String> getFormats(String baseName) {
            System.out.println("    getFormats " + baseName);
            return formats;
        }

        @Override
        public List<Locale> getCandidateLocales(String baseName, Locale locale) {
            System.out.println("    getCandidateLocales " + baseName + " " + name(locale));
            return candidates != null ? candidates.apply(locale)
                    : super.getCandidateLocales(baseName, locale);
        }

        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            Locale next = fallback != null ? fallback.apply(locale)
                    : super.getFallbackLocale(baseName, locale);
            System.out.println("    getFallbackLocale " + baseName + " " + name(locale) + " -> " + name(next));
            return next;
        }

        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reloading) {
            System.out.println("    newBundle " + baseName + " " + name(locale) + " " + format + " "
                    + reloading + " " + (loader == ClassLoader.getSystemClassLoader()));
            String key = name(locale) + " " + format;
            Supplier<Throwable> failure = failures.get(key);
            if (failure != null) {
                Logging.<RuntimeException>rethrow(failure.get());
            }
            if (!have.contains(key)) {
                return null;
            }
            Bundle bundle = new Bundle(name(locale) + "#" + (++made));
            if (name(locale).equals(ownParent)) {
                bundle.setParent(new Bundle("own"));
            }
            return bundle;
        }

        @Override
        public long getTimeToLive(String baseName, Locale locale) {
            long millis = lives.getOrDefault(name(locale), life);
            System.out.println("    getTimeToLive " + baseName + " " + name(locale) + " -> " + millis);
            if (timeToLiveFailure != null) {
                Logging.<RuntimeException>rethrow(timeToLiveFailure);
            }
            return millis;
        }

        @Override
        public boolean needsReload(String baseName, Locale locale, String format,
                ClassLoader loader, ResourceBundle bundle, long loadTime) {
            System.out.println("    needsReload " + baseName + " " + name(locale) + " " + format + " "
                    + bundle + " " + (loader == ClassLoader.getSystemClassLoader())
                    + " loaded since mark " + (loadTime >= mark));
            if (needsReloadFailure != null) {
                Logging.<RuntimeException>rethrow(needsReloadFailure);
            }
            return reload || reloads.contains(name(locale));
        }
    }

    static void get(String baseName, Locale locale, ResourceBundle.Control control) {
        System.out.println("  get " + baseName + " " + name(locale));
        try {
            ResourceBundle bundle = ResourceBundle.getBundle(baseName, locale, control);
            StringBuilder line = new StringBuilder("  =>");
            for (ResourceBundle b = bundle; b != null; b = b instanceof Bundle own ? own.parent() : null) {
                line.append(' ').append(b).append('[').append(b.getBaseBundleName()).append(' ')
                        .append(name(b.getLocale())).append(']');
            }
            System.out.println(line);
        } catch (Throwable e) {
            System.out.println("  threw " + e.getClass().getName() + ": " + e.getMessage());
            if (e instanceof MissingResourceException missing) {
                System.out.println("    class " + missing.getClassName() + " key '" + missing.getKey() + "'");
            }
            Throwable cause = e.getCause();
            System.out.println("    cause " + (cause == null ? "none"
                    : cause.getClass().getName() + ": " + cause.getMessage()));
        }
    }

    static void pause() throws InterruptedException {
        Thread.sleep(40);
    }

    static Logging control(String... have) {
        return new Logging(have);
    }

    static String section(String title) {
        System.out.println("== " + title);
        return "b" + (made++);
    }

    static void searches() {
        String b = section("found and cached");
        Logging c = control("fr f2", "root f1", "de f1");
        get(b, CA, c);
        get(b, CA, c);
        get(b, FR, c);
        get(b, Locale.FRANCE, c);
        get(b, ROOT, c);
        b = section("nothing");
        c = control();
        get(b, CA, c);
        get(b, CA, c);
        b = section("only the base");
        c = control("root f1");
        get(b, CA, c);
        get(b, CA, c);
        b = section("the default locale's bundle");
        c = control("de f1", "root f2");
        get(b, CA, c);
        get(b, CA, c);
        b = section("the root requested");
        get(b, ROOT, control());
        b = section("cycle");
        c = control();
        int[] turns = {0};
        c.fallback = l -> turns[0]++ > 4 ? null : l.equals(CA) ? IT : CA;
        get(b, CA, c);
    }

    static void answers() {
        List<List<String>> formats = new ArrayList<>();
        formats.add(null);
        formats.add(List.of());
        formats.add(Arrays.asList("f1", null));
        formats.add(List.of("java.other", "f1"));
        for (List<String> answer : formats) {
            String b = section("formats " + answer);
            Logging c = control("root f1");
            c.formats = answer;
            get(b, CA, c);
        }
        List<List<Locale>> candidates = new ArrayList<>();
        candidates.add(null);
        candidates.add(List.of());
        candidates.add(Arrays.asList(CA, null, ROOT));
        candidates.add(List.of(CA, FR));
        candidates.add(List.of(ROOT, FR));
        candidates.add(List.of(CA, CA, ROOT));
        candidates.add(List.of(FR));
        candidates.add(List.of(ROOT));
        for (List<Locale> answer : candidates) {
            String b = section("candidates " + answer);
            Logging c = control("fr f1", "fr_CA f1", "root f1");
            c.candidates = l -> answer;
            get(b, CA, c);
            get(b, CA, c);
        }
        String b = section("null candidates for the fallback");
        Logging c = control("root f1");
        c.candidates = l -> l.equals(CA) ? List.of(CA, ROOT) : null;
        get(b, CA, c);
    }

    /** A first list, then the fallback's, with the base bundle held between them. */
    static void held() {
        Object[][] shapes = {
            {List.of(ROOT, FR), List.of(IT, ROOT), "root f1,fr f1"},
            {List.of(ROOT, FR), List.of(IT, ROOT, FR), "root f1,fr f1"},
            {List.of(CA, ROOT), List.of(IT, ROOT, JA), "root f1"},
            {List.of(CA, ROOT), List.of(IT, ROOT, JA), "root f1,ja f1"},
            {List.of(CA, ROOT), List.of(ROOT, IT), "root f1"},
            {List.of(CA, ROOT), List.of(ROOT, IT), "root f1,it f1"},
            {List.of(CA, ROOT), List.of(ROOT), "root f1"},
            {List.of(CA, ROOT), List.of(ROOT, ROOT), "root f1"},
            {List.of(ROOT, ROOT), List.of(IT, ROOT), "root f1"},
            {List.of(CA, ROOT), List.of(IT), "root f1,it f1"},
        };
        for (Object[] shape : shapes) {
            for (long life : new long[] {-1, -2}) {
                @SuppressWarnings("unchecked")
                List<Locale> first = (List<Locale>) shape[0];
                @SuppressWarnings("unchecked")
                List<Locale> second = (List<Locale>) shape[1];
                String b = section("held " + first + " " + second + " " + shape[2] + " " + life);
                Logging c = control(((String) shape[2]).split(","));
                c.formats = List.of("f1");
                c.life = life;
                c.candidates = l -> l.equals(CA) ? first : second;
                c.fallback = l -> l.equals(CA) ? IT : null;
                get(b, CA, c);
            }
        }
    }

    static void thrown() {
        Throwable[] all = {
            new IllegalStateException("state"), new IOException("io"), new ClassNotFoundException("class"),
            new InstantiationException("instantiation"), new IllegalAccessException("access"),
            new Exception("plain"), new LinkageError("linkage"), new ExceptionInInitializerError("init"),
            new NoClassDefFoundError("definition"), new MissingResourceException("missing", "x", "y"),
            new Error("error"), new AssertionError("assertion"), new Throwable("throwable"),
        };
        for (Throwable t : all) {
            String b = section("throws " + t.getMessage() + ", nothing found");
            Logging c = control();
            c.failures.put("fr_CA f1", () -> t);
            get(b, CA, c);
            c.failures.clear();
            get(b, CA, c);
            b = section("throws " + t.getMessage() + ", another format found");
            c = control("fr_CA f2", "fr f1");
            c.failures.put("fr_CA f1", () -> t);
            get(b, CA, c);
        }
        String b = section("the first is the cause");
        Logging c = control();
        c.failures.put("fr_CA f1", () -> new IllegalStateException("second"));
        c.failures.put("root f2", () -> new IOException("first"));
        c.failures.put("de f1", () -> new IllegalStateException("third"));
        get(b, CA, c);
        b = section("a missing resource first");
        c = control();
        c.failures.put("root f1", () -> new MissingResourceException("missing", "x", "y"));
        c.failures.put("fr f1", () -> new IllegalStateException("later"));
        get(b, CA, c);
    }

    static void parents() {
        for (String own : new String[] {"fr_CA", "fr", "root"}) {
            String b = section("own parent " + own);
            Logging c = control("fr_CA f1", "fr f1", "root f1");
            c.ownParent = own;
            get(b, CA, c);
            get(b, CA, c);
            get(b, Locale.FRANCE, c);
            get(b, Locale.FRANCE, c);
        }
    }

    static void expiry() throws InterruptedException {
        // Two calls in a row stay within the 500 ms on a busy machine.
        for (long life : new long[] {0, 500, 100_000, -1}) {
            for (boolean reload : new boolean[] {false, true}) {
                String b = section("expiry " + life + " " + reload);
                Logging c = control("fr_CA f2", "fr f1", "root f1");
                c.life = life;
                c.reload = reload;
                get(b, CA, c);
                Thread.sleep(life == 500 ? 600 : 40);
                c.mark = System.currentTimeMillis();
                get(b, CA, c);
                // After a revalidation the load time has started over.
                get(b, CA, c);
                Thread.sleep(life == 500 ? 600 : 40);
                c.have.remove("fr_CA f2");
                c.have.add("fr_CA f1");
                get(b, CA, c);
            }
        }
        for (String expiring : new String[] {"root", "fr", "fr_CA"}) {
            for (boolean reload : new boolean[] {false, true}) {
                String b = section("only " + expiring + " expires " + reload);
                Logging c = control("fr_CA f1", "fr f1", "root f1");
                c.lives.put(expiring, 0L);
                c.reload = reload;
                get(b, CA, c);
                get(b, CA, c);
                c.have.remove("fr_CA f1");
                get(b, CA, c);
                get(b, CA, c);
            }
        }
        String b = section("another control expires what one cached");
        get(b, CA, control("fr_CA f1"));
        Logging later = control();
        later.life = 0;
        get(b, CA, later);
        b = section("no longer expiring");
        Logging c = control("fr_CA f1", "root f1");
        c.life = 0;
        get(b, CA, c);
        c.life = -1;
        get(b, CA, c);
        get(b, CA, c);
        b = section("cleared");
        c = control("fr_CA f1");
        get(b, CA, c);
        ResourceBundle.clearCache();
        get(b, CA, c);
    }

    static void expiryFailures() {
        for (long life : new long[] {-3, -100}) {
            String b = section("time to live " + life);
            Logging c = control("root f1");
            c.life = life;
            get(b, CA, c);
            get(b, CA, c);
        }
        String b = section("a bad time to live on revalidation");
        Logging c = control("fr_CA f1", "root f1");
        c.life = 0;
        get(b, CA, c);
        c.life = -3;
        get(b, CA, c);
        c.life = -2;
        get(b, CA, c);
        for (Throwable t : new Throwable[] {new IllegalStateException("state"), new LinkageError("linkage"),
                new Error("error")}) {
            b = section("getTimeToLive throws " + t.getMessage());
            c = control("fr_CA f1", "root f1");
            c.lives.put("fr", -1L);
            c.timeToLiveFailure = t;
            get(b, CA, c);
            c.timeToLiveFailure = null;
            get(b, CA, c);
            b = section("needsReload throws " + t.getMessage());
            c = control("fr_CA f1", "root f1");
            c.life = 0;
            get(b, CA, c);
            c.needsReloadFailure = t;
            get(b, CA, c);
            c.needsReloadFailure = null;
            get(b, CA, c);
            b = section("a reload throws " + t.getMessage());
            c = control("fr_CA f1");
            c.lives.put("fr_CA", 0L);
            c.reload = true;
            get(b, CA, c);
            c.failures.put("fr_CA f1", () -> t);
            get(b, CA, c);
            c.failures.clear();
            get(b, CA, c);
        }
    }

    /** A {@code newBundle} that looks the same bundle up again before it answers. */
    static class Nesting extends ResourceBundle.Control {
        long life;
        long innerLife;
        long outerLife;
        boolean innerFinds;
        boolean outerFinds;
        boolean inside;

        @Override
        public List<String> getFormats(String baseName) {
            return List.of("f1");
        }

        @Override
        public List<Locale> getCandidateLocales(String baseName, Locale locale) {
            return List.of(FR);
        }

        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }

        @Override
        public long getTimeToLive(String baseName, Locale locale) {
            return life;
        }

        @Override
        public boolean needsReload(String baseName, Locale locale, String format,
                ClassLoader loader, ResourceBundle bundle, long loadTime) {
            System.out.println("    needsReload " + bundle);
            return false;
        }

        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reloading) {
            System.out.println("    newBundle inside " + inside);
            if (inside) {
                return innerFinds ? new Bundle("inner") : null;
            }
            inside = true;
            life = innerLife;
            get(baseName, FR, this);
            life = outerLife;
            boolean finds = outerFinds;
            inside = false;
            return finds ? new Bundle("outer") : null;
        }
    }

    static void nested() {
        long[][] lives = {{-2, -2}, {0, -2}, {-2, 0}, {-2, -1}, {-1, -2}};
        boolean[][] finds = {{true, false}, {false, true}, {true, true}};
        for (boolean[] found : finds) {
            for (long[] life : lives) {
                // Where the inner call caches "nothing" and the outer call finds a bundle,
                // OpenJDK returns a private object of its own; only -1 avoids that.
                if (!found[0] && life[0] != -1 && life[1] != -1) {
                    continue;
                }
                String b = section("nested " + found[0] + " " + found[1] + " " + life[0] + " " + life[1]);
                Nesting c = new Nesting();
                c.innerFinds = found[0];
                c.outerFinds = found[1];
                c.innerLife = life[0];
                c.outerLife = life[1];
                c.life = life[1];
                get(b, FR, c);
                // Looked up again without a further nested call.
                c.inside = true;
                get(b, FR, c);
            }
        }
        String b = section("a dropped entry, then not cached");
        Logging c = control("fr_CA f1", "fr f1", "root f1");
        c.candidates = l -> List.of(CA, ROOT);
        c.fallback = l -> null;
        get(b, CA, c);
        c.life = -1;
        c.candidates = l -> List.of(CA, FR, ROOT);
        get(b, Locale.FRANCE, c);
        get(b, CA, c);
    }

    /** An expired bundle is put to needsReload whatever its parent, unless a parent was reloaded. */
    static void validated() throws InterruptedException {
        for (String answer : new String[] {"no", "yes", "error"}) {
            String b = section("validated, a parent of its own, " + answer);
            Logging c = control("fr f1", "root f1");
            c.ownParent = "fr";
            c.life = 0;
            c.reload = answer.equals("yes");
            c.candidates = l -> List.of(FR);
            get(b, FR, c);
            pause();
            c.needsReloadFailure = answer.equals("error") ? new AssertionError("check") : null;
            get(b, FR, c);
            get(b, FR, c);
            b = section("validated, one candidate twice, " + answer);
            c = control("fr f1");
            c.life = 0;
            c.reload = answer.equals("yes");
            c.needsReloadFailure = answer.equals("error") ? new AssertionError("check") : null;
            c.candidates = l -> List.of(FR, FR);
            get(b, FR, c);
            pause();
            get(b, FR, c);
        }
        for (boolean reload : new boolean[] {false, true}) {
            String b = section("validated, the root reloaded by another lookup " + reload);
            Logging c = control("fr_CA f1", "fr f1", "it f1", "root f1");
            c.life = 0;
            c.candidates = l -> l.equals(IT) ? List.of(IT, ROOT) : List.of(CA, FR, ROOT);
            get(b, CA, c);
            pause();
            c.reloads.add("root");
            get(b, IT, c);
            c.reloads.clear();
            c.reload = reload;
            pause();
            get(b, CA, c);
            b = section("validated, another parent in the list " + reload);
            c = control("fr_CA f1", "fr f1", "root f1");
            c.life = 0;
            c.reload = reload;
            c.candidates = l -> List.of(CA, ROOT);
            get(b, CA, c);
            pause();
            c.candidates = l -> List.of(CA, FR, ROOT);
            get(b, CA, c);
        }
    }

    /** A {@code needsReload} or a {@code newBundle} that stores a newer entry under the same key. */
    static class Refreshing extends ResourceBundle.Control {
        int step;
        int count;
        boolean inside;
        boolean duringLoad;
        String then;

        @Override
        public List<String> getFormats(String baseName) {
            return List.of("f1");
        }

        @Override
        public List<Locale> getCandidateLocales(String baseName, Locale locale) {
            return List.of(locale);
        }

        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }

        @Override
        public long getTimeToLive(String baseName, Locale locale) {
            return step == 0 ? 0 : -2;
        }

        private void nest(String baseName) {
            if (!duringLoad) {
                ResourceBundle.clearCache();
            }
            inside = true;
            get(baseName, FR, this);
            inside = false;
        }

        @Override
        public boolean needsReload(String baseName, Locale locale, String format,
                ClassLoader loader, ResourceBundle bundle, long loadTime) {
            System.out.println("    needsReload " + bundle);
            if (step == 1 && !inside && !duringLoad) {
                nest(baseName);
            }
            return !then.equals("keep");
        }

        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reloading) {
            System.out.println("    newBundle " + reloading + " inside " + inside);
            if (duringLoad && step == 0) {
                return null;
            }
            if (duringLoad && step == 1 && !inside) {
                nest(baseName);
            }
            if (step == 1 && !inside) {
                if (then.equals("throw")) {
                    throw new Error("load");
                }
                if (then.equals("nothing")) {
                    return null;
                }
            }
            return new Bundle("refreshed" + (++count));
        }
    }

    static void refreshed() throws InterruptedException {
        for (boolean duringLoad : new boolean[] {false, true}) {
            for (String then : new String[] {"load", "keep", "throw", "nothing"}) {
                String b = section("refreshed " + duringLoad + " " + then);
                Refreshing c = new Refreshing();
                c.duringLoad = duringLoad;
                c.then = then;
                for (c.step = 0; c.step < 3; c.step++) {
                    get(b, FR, c);
                    pause();
                }
            }
        }
    }

    /** Three passes with a base bundle each: the first held one stands in, the last is returned. */
    static void heldTwice() {
        String b = section("held twice");
        Logging c = control("root f1");
        c.formats = List.of("f1");
        c.life = -1;
        c.candidates = l -> l.equals(JA) ? List.of(JA, ROOT, IT) : List.of(l, ROOT);
        c.fallback = l -> l.equals(CA) ? JA : l.equals(JA) ? IT : null;
        get(b, CA, c);
    }

    public static void main(String[] args) throws InterruptedException {
        Locale.setDefault(Locale.GERMANY);
        searches();
        answers();
        held();
        thrown();
        parents();
        expiry();
        expiryFailures();
        nested();
        validated();
        refreshed();
        heldTwice();
    }
}
