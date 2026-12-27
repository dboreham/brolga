package java.util;

import java.io.IOException;
import java.io.InputStream;
import brolga.internal.BundleFactory;
import brolga.internal.Resources;
import brolga.internal.Threads;

/**
 * Bundles come from what the compiler fixed at build time: class path {@code .properties} files
 * embedded in the binary, and, for a base name that reaches {@code getBundle} as a constant, the
 * bundle classes the compiler found for that name. The compiler sends such a call to a generated
 * method that passes those classes to {@code __jrtGetBundle}. A program that calls
 * {@link Control#newBundle} itself also carries a list of all its classes, in
 * {@link BundleFactory#declared}.
 *
 * <p>The lookup follows the steps the {@link Control} documentation gives, in the order of calls
 * that the fixture BundleControlCalls holds against the JVM. Bundles are cached by base name and
 * locale. The {@code ClassLoader} argument is checked for null and otherwise unused, because
 * every class has the one loader.
 */
public abstract class ResourceBundle {
    protected ResourceBundle parent;

    /** Set by {@code getBundle}; null for a bundle made any other way. */
    private Locale locale;
    private String name;
    private Set<String> keySet;
    /** The cache entry that last stored this bundle; null when it is not cached. */
    private Cached cached;

    private static final Object[] NO_CLASSES = new Object[0];

    private static final Map<CacheKey, Cached> cache = new HashMap<>();

    /**
     * A cache entry's key. Locale equality tells apart locales whose strings coincide, such as
     * the root locale and a locale with only a script.
     */
    private record CacheKey(String baseName, Locale locale) {
    }

    /** A bundle, or null where none was found, and how long it stays valid. */
    private static final class Cached {
        final ResourceBundle bundle;
        /** The format that loaded the bundle, for {@link Control#needsReload}. */
        final String format;
        long loadTime;
        private long timeToLive;
        /** Set once {@code needsReload} has asked for the bundle to be replaced. */
        boolean reloading;

        Cached(ResourceBundle bundle, String format, long timeToLive) {
            this.bundle = bundle;
            this.format = format;
            renew(timeToLive);
        }

        /** Starts a new time to live; a negative one never ends (BundleControlCalls, "expiry"). */
        void renew(long millis) {
            timeToLive = millis;
            if (millis >= 0) {
                loadTime = System.currentTimeMillis();
            }
        }

        boolean expired() {
            return timeToLive >= 0 && System.currentTimeMillis() - loadTime >= timeToLive;
        }
    }

    /**
     * The class bundles the running {@code getBundle} call may create, as {@code BundleFactory}s.
     * A program whose threads take turns keeps one list per thread in {@link PerThread}, because
     * loading a bundle can switch threads.
     */
    private static Object[] classes = NO_CLASSES;

    private static final class PerThread {
        static final ThreadLocal<Object[]> CLASSES = ThreadLocal.withInitial(() -> NO_CLASSES);
    }

    private static Object[] classes() {
        if (Threads.cooperative()) {
            return PerThread.CLASSES.get();
        }
        return classes;
    }

    private static void setClasses(Object[] found) {
        if (Threads.cooperative()) {
            PerThread.CLASSES.set(found);
        } else {
            classes = found;
        }
    }

    public ResourceBundle() {
    }

    public String getBaseBundleName() {
        return name;
    }

    public Locale getLocale() {
        return locale;
    }

    public final String getString(String key) {
        return (String) getObject(key);
    }

    public final String[] getStringArray(String key) {
        return (String[]) getObject(key);
    }

    /**
     * Looks up the parent chain; a missing key names the class of the chain's last bundle. A null
     * key goes to each bundle, which may answer it or throw, by probe
     * (tests/fixtures/BundleNullKey.java).
     */
    public final Object getObject(String key) {
        ResourceBundle bundle = this;
        ResourceBundle last;
        do {
            Object value = bundle.handleGetObject(key);
            if (value != null) {
                return value;
            }
            last = bundle;
            bundle = bundle.parent;
        } while (bundle != null);
        String className = last.getClass().getName();
        throw new MissingResourceException(
                "Can't find resource for bundle " + className + ", key " + key, className, key);
    }

    public boolean containsKey(String key) {
        Objects.requireNonNull(key);
        return traverseKeys(key, null);
    }

    private boolean traverseKeys(String sought, Set<String> collected) {
        ResourceBundle current = this;
        while (current != null) {
            Set<String> local = current.handleKeySet();
            if (collected == null) {
                if (local.contains(sought)) {
                    return true;
                }
            } else {
                collected.addAll(local);
            }
            current = current.parent;
        }
        return false;
    }

    public Set<String> keySet() {
        Set<String> keys = new HashSet<>();
        traverseKeys(null, keys);
        return keys;
    }

    /** The keys of {@link #getKeys} whose {@link #handleGetObject} is not null, computed once. */
    protected Set<String> handleKeySet() {
        if (keySet == null) {
            Set<String> keys = new HashSet<>();
            for (Enumeration<String> e = getKeys(); e.hasMoreElements();) {
                String key = e.nextElement();
                if (handleGetObject(key) != null) {
                    keys.add(key);
                }
            }
            keySet = keys;
        }
        return keySet;
    }

    public abstract Enumeration<String> getKeys();

    protected abstract Object handleGetObject(String key);

    protected void setParent(ResourceBundle parent) {
        this.parent = parent;
    }

    public static ResourceBundle getBundle(String baseName) {
        return find(baseName, Locale.getDefault(), Control.DEFAULT, NO_CLASSES);
    }

    public static ResourceBundle getBundle(String baseName, Locale locale) {
        return find(baseName, locale, Control.DEFAULT, NO_CLASSES);
    }

    public static ResourceBundle getBundle(String baseName, Locale locale, ClassLoader loader) {
        Objects.requireNonNull(loader);
        return find(baseName, locale, Control.DEFAULT, NO_CLASSES);
    }

    public static ResourceBundle getBundle(String baseName, Control control) {
        return find(baseName, Locale.getDefault(), control, NO_CLASSES);
    }

    public static ResourceBundle getBundle(String baseName, Locale locale, Control control) {
        return find(baseName, locale, control, NO_CLASSES);
    }

    public static ResourceBundle getBundle(String baseName, Locale locale, ClassLoader loader,
            Control control) {
        Objects.requireNonNull(loader);
        return find(baseName, locale, control, NO_CLASSES);
    }

    /** {@code getBundle(baseName)} with the bundle classes the compiler found for the name. */
    public static ResourceBundle __jrtGetBundle(String baseName, Object[] found) {
        return find(baseName, Locale.getDefault(), Control.DEFAULT, found);
    }

    public static ResourceBundle __jrtGetBundle(String baseName, Locale locale, Object[] found) {
        return find(baseName, locale, Control.DEFAULT, found);
    }

    public static ResourceBundle __jrtGetBundle(String baseName, Locale locale, ClassLoader loader,
            Object[] found) {
        Objects.requireNonNull(loader);
        return find(baseName, locale, Control.DEFAULT, found);
    }

    public static ResourceBundle __jrtGetBundle(String baseName, Control control, Object[] found) {
        return find(baseName, Locale.getDefault(), control, found);
    }

    public static ResourceBundle __jrtGetBundle(String baseName, Locale locale, Control control,
            Object[] found) {
        return find(baseName, locale, control, found);
    }

    public static ResourceBundle __jrtGetBundle(String baseName, Locale locale, ClassLoader loader,
            Control control, Object[] found) {
        Objects.requireNonNull(loader);
        return find(baseName, locale, control, found);
    }

    public static void clearCache() {
        cache.clear();
    }

    public static void clearCache(ClassLoader loader) {
        Objects.requireNonNull(loader);
        cache.clear();
    }

    private static ResourceBundle find(String baseName, Locale locale, Control control,
            Object[] found) {
        Objects.requireNonNull(baseName);
        Objects.requireNonNull(locale);
        Objects.requireNonNull(control);
        // A bundle cached for the requested locale is returned with no call on the control, while
        // it and its parents are within their time to live.
        Cached hit = cache.get(new CacheKey(baseName, locale));
        if (hit != null && hit.bundle != null && hit.bundle.current()) {
            return hit.bundle;
        }
        Object[] outer = classes();
        setClasses(found);
        try {
            return new Search(baseName, control).run(locale);
        } finally {
            setClasses(outer);
        }
    }

    private boolean current() {
        for (ResourceBundle bundle = this; bundle != null; bundle = bundle.parent) {
            if (bundle.cached != null && bundle.cached.expired()) {
                return false;
            }
        }
        return true;
    }

    private boolean hasReloadedParent() {
        for (ResourceBundle bundle = parent; bundle != null; bundle = bundle.parent) {
            if (bundle.cached != null && bundle.cached.reloading) {
                return true;
            }
        }
        return false;
    }

    /** One {@code getBundle} call that the cache did not answer. */
    private static final class Search {
        private final String baseName;
        private final Control control;
        private List<String> formats;
        /** The first thing {@code newBundle} threw that the search went on from. */
        private Throwable failure;

        Search(String baseName, Control control) {
            this.baseName = baseName;
            this.control = control;
        }

        /**
         * Searches the locale and then each fallback. A base bundle, found where there were other
         * candidates, is held back until no fallback has anything better.
         */
        ResourceBundle run(Locale locale) {
            formats = control.getFormats(baseName);
            check(formats, "getFormats");
            ResourceBundle held = null;
            // The first base bundle held stands in for later roots; the last one is returned.
            ResourceBundle firstHeld = null;
            // Only null ends the fallbacks: a locale may come back (BundleControlCalls, "cycle").
            for (Locale target = locale; target != null;
                    target = control.getFallbackLocale(baseName, target)) {
                List<Locale> candidates = control.getCandidateLocales(baseName, target);
                check(candidates, "getCandidateLocales");
                int last = candidates.size() - 1;
                // Candidates are taken from the last to the first, so each parent comes first.
                ResourceBundle found = null;
                for (int i = last; i >= 0; i--) {
                    Locale candidate = candidates.get(i);
                    // A held base bundle stands for a root at the end of a later list, with no
                    // lookup (BundleControlCalls, "held").
                    ResourceBundle bundle =
                            i == last && firstHeld != null && Locale.ROOT.equals(candidate)
                                    ? firstHeld : resolve(candidate, found);
                    if (bundle != null) {
                        found = bundle;
                    }
                }
                if (found != null) {
                    if (last == 0 || !Locale.ROOT.equals(found.locale)) {
                        return found;
                    }
                    held = found;
                    if (firstHeld == null) {
                        firstHeld = found;
                    }
                }
            }
            if (held != null) {
                return held;
            }
            MissingResourceException missing = new MissingResourceException(
                    "Can't find bundle for base name " + baseName + ", locale " + locale,
                    baseName + "_" + locale, "");
            // A MissingResourceException that came first leaves no cause (BundleControlCalls).
            if (failure != null && !(failure instanceof MissingResourceException)) {
                missing.initCause(failure);
            }
            throw missing;
        }

        private static void check(List<?> answer, String method) {
            int size = answer == null ? 0 : answer.size();
            boolean valid = size > 0;
            for (int i = 0; i < size; i++) {
                valid &= answer.get(i) != null;
            }
            if (!valid) {
                throw new IllegalArgumentException("Invalid Control: " + method);
            }
        }

        /**
         * The bundle for one candidate, from the cache or newly loaded; null when there is none.
         * An expired bundle is put to {@code needsReload}, and stays cached if that throws. A
         * bundle is loaded again if the answer is yes or its parent is not {@code parent}, and
         * without the question if a parent of it was reloaded (BundleControlCalls, "validated").
         */
        private ResourceBundle resolve(Locale candidate, ResourceBundle parent) {
            CacheKey key = new CacheKey(baseName, candidate);
            Cached entry = cache.get(key);
            boolean reload = false;
            if (entry != null) {
                ResourceBundle bundle = entry.bundle;
                if (bundle == null) {
                    if (!entry.expired()) {
                        return null;
                    }
                } else {
                    if (!bundle.hasReloadedParent()) {
                        if (entry.expired()) {
                            reload = needsReload(candidate, entry);
                            if (reload) {
                                entry.reloading = true;
                            } else {
                                entry.renew(timeToLive(candidate));
                            }
                        }
                        if (!reload && bundle.parent == parent) {
                            return bundle;
                        }
                    }
                    // Only the entry looked at goes; one stored meanwhile stays.
                    if (cache.get(key) == entry) {
                        cache.put(key, null);
                    }
                    entry = null;
                }
            }
            return load(key, parent, reload, entry);
        }

        /** An exception counts as no; an error leaves (BundleControlCalls, "needsReload"). */
        private boolean needsReload(Locale candidate, Cached entry) {
            try {
                return control.needsReload(baseName, candidate, entry.format,
                        ClassLoader.getSystemClassLoader(), entry.bundle, entry.loadTime);
            } catch (Exception e) {
                return false;
            }
        }

        /**
         * Asks {@code newBundle} for each format until one gives a bundle. That bundle gets its
         * parent, unless it came with one, and the answer is cached unless its time to live says
         * not to. {@code before} is the entry under the key as loading starts.
         */
        private ResourceBundle load(CacheKey key, ResourceBundle parent, boolean reload,
                Cached before) {
            Locale candidate = key.locale();
            ClassLoader loader = ClassLoader.getSystemClassLoader();
            ResourceBundle bundle = null;
            String format = null;
            for (String each : formats) {
                try {
                    bundle = control.newBundle(baseName, candidate, each, loader, reload);
                } catch (Exception | LinkageError e) {
                    if (failure == null) {
                        failure = e;
                    }
                }
                if (bundle != null) {
                    format = each;
                    bundle.name = baseName;
                    bundle.locale = candidate;
                    if (bundle.parent == null) {
                        bundle.setParent(parent);
                    }
                    break;
                }
            }
            long millis = timeToLive(candidate);
            // -1 caches nothing and drops nothing (BundleControlCalls, "nested").
            if (millis == Control.TTL_DONT_CACHE) {
                return bundle;
            }
            Cached entry = new Cached(bundle, format, millis);
            Cached now = cache.put(key, entry);
            if (now != null && now != before) {
                // A call made meanwhile stored first, and its entry stays.
                cache.put(key, now);
                return bundle == null || now.bundle == null ? bundle : now.bundle;
            }
            if (bundle != null) {
                bundle.cached = entry;
            }
            return bundle;
        }

        private long timeToLive(Locale candidate) {
            long millis = control.getTimeToLive(baseName, candidate);
            if (millis < Control.TTL_NO_EXPIRATION_CONTROL) {
                throw new IllegalArgumentException("Invalid Control: TTL=" + millis);
            }
            return millis;
        }
    }

    /**
     * How {@code getBundle} finds bundles. A compiled program's bundles cannot change, so the
     * methods here set no expiry and never ask for a reload; a subclass may.
     */
    public static class Control {
        public static final List<String> FORMAT_DEFAULT = List.of("java.class", "java.properties");
        public static final List<String> FORMAT_CLASS = List.of("java.class");
        public static final List<String> FORMAT_PROPERTIES = List.of("java.properties");
        public static final long TTL_DONT_CACHE = -1;
        public static final long TTL_NO_EXPIRATION_CONTROL = -2;

        static final Control DEFAULT = new Control(FORMAT_DEFAULT);
        private static final Control CLASS = new Control(FORMAT_CLASS);
        private static final Control PROPERTIES = new Control(FORMAT_PROPERTIES);
        private static final Control NO_FALLBACK_DEFAULT = new NoFallback(FORMAT_DEFAULT);
        private static final Control NO_FALLBACK_CLASS = new NoFallback(FORMAT_CLASS);
        private static final Control NO_FALLBACK_PROPERTIES = new NoFallback(FORMAT_PROPERTIES);

        private final List<String> formats;

        protected Control() {
            this(FORMAT_DEFAULT);
        }

        private Control(List<String> formats) {
            this.formats = formats;
        }

        public static final Control getControl(List<String> formats) {
            return pick(formats, PROPERTIES, CLASS, DEFAULT);
        }

        public static final Control getNoFallbackControl(List<String> formats) {
            return pick(formats, NO_FALLBACK_PROPERTIES, NO_FALLBACK_CLASS, NO_FALLBACK_DEFAULT);
        }

        private static Control pick(List<String> formats, Control properties, Control classes,
                Control both) {
            if (formats.equals(FORMAT_PROPERTIES)) {
                return properties;
            }
            if (formats.equals(FORMAT_CLASS)) {
                return classes;
            }
            if (formats.equals(FORMAT_DEFAULT)) {
                return both;
            }
            throw new IllegalArgumentException();
        }

        public List<String> getFormats(String baseName) {
            Objects.requireNonNull(baseName);
            return formats;
        }

        /**
         * With a script, the steps that keep it come first, then the steps without it. Each
         * pass shortens the variant one {@code _} segment at a time, then tries the country,
         * then neither; the root locale comes last. Chinese and Norwegian follow the documented
         * special cases, checked by probe: a Chinese locale takes its script from the country,
         * and one with a script and no country has the script's country in the steps without
         * a script; {@code no} and {@code nb} alternate at each step;
         * {@code nn} (and {@code no_NO_NY}, which is read as {@code nn_NO}) ends with
         * {@code no_NO_NY}, {@code no_NO}, {@code no}.
         */
        public List<Locale> getCandidateLocales(String baseName, Locale locale) {
            Objects.requireNonNull(baseName);
            String language = locale.getLanguage();
            String script = locale.getScript();
            String country = locale.getCountry();
            String variant = locale.getVariant();
            if (language.equals("no") && country.equals("NO") && variant.equals("NY")) {
                language = "nn";
                variant = "";
            }
            // The country a script implies is used only by the candidates that have no script.
            String plainCountry = country;
            if (language.equals("zh")) {
                if (script.isEmpty()) {
                    script = switch (country) {
                        case "CN", "SG" -> "Hans";
                        case "HK", "MO", "TW" -> "Hant";
                        default -> "";
                    };
                } else if (country.isEmpty()) {
                    plainCountry = switch (script) {
                        case "Hans" -> "CN";
                        case "Hant" -> "TW";
                        default -> "";
                    };
                }
            }
            String[] languages = switch (language) {
                case "no" -> new String[] {"no", "nb"};
                case "nb" -> new String[] {"nb", "no"};
                default -> new String[] {language};
            };
            List<Locale> candidates = new ArrayList<>();
            if (!script.isEmpty()) {
                addSteps(candidates, languages, script, country, variant);
            }
            addSteps(candidates, languages, "", plainCountry, variant);
            if (language.equals("nn")) {
                candidates.add(new Locale("no", "", "NO", "NY"));
                candidates.add(new Locale("no", "", "NO", ""));
                candidates.add(new Locale("no", "", "", ""));
            }
            candidates.add(Locale.ROOT);
            return candidates;
        }

        /**
         * Adds the candidates that keep this script, longest first: the variant and each shorter
         * form of it, the country, and the language. Every step is added for each language.
         */
        private static void addSteps(List<Locale> candidates, String[] languages, String script,
                String country, String variant) {
            // The whole variant, then what stands before each '_' from the right, even if empty.
            for (int end = variant.isEmpty() ? -1 : variant.length(); end >= 0;
                    end = variant.lastIndexOf('_', end - 1)) {
                String shortened = variant.substring(0, end);
                for (String language : languages) {
                    candidates.add(new Locale(language, script, country, shortened));
                }
            }
            if (!country.isEmpty()) {
                for (String language : languages) {
                    candidates.add(new Locale(language, script, country, ""));
                }
            }
            for (String language : languages) {
                if (!language.isEmpty() || !script.isEmpty()) {
                    candidates.add(new Locale(language, script, "", ""));
                }
            }
        }

        public Locale getFallbackLocale(String baseName, Locale locale) {
            Objects.requireNonNull(baseName);
            Locale fallback = Locale.getDefault();
            return locale.equals(fallback) ? null : fallback;
        }

        /**
         * A {@code java.class} bundle is one of the program's classes; a {@code java.properties}
         * bundle is an embedded resource. The order of the argument checks is the fixture
         * BundleDirect's. Where the name of a Hebrew,
         * Indonesian or Yiddish bundle finds nothing, the legacy code is tried
         * (BundleLegacyCalls, "names").
         */
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reload)
                throws IllegalAccessException, InstantiationException, IOException {
            String bundleName = toBundleName(baseName, locale);
            boolean fromClass = format.equals("java.class");
            if (!fromClass && !format.equals("java.properties")) {
                throw new IllegalArgumentException("unknown format: " + format);
            }
            Objects.requireNonNull(loader);
            Objects.requireNonNull(bundleName);
            ResourceBundle bundle = fromClass ? instantiate(bundleName) : read(bundleName);
            if (bundle == null) {
                String legacyName = legacyName(bundleName, baseName, locale.getLanguage());
                if (legacyName != null) {
                    bundle = fromClass ? instantiate(legacyName) : read(legacyName);
                }
            }
            return bundle;
        }

        /**
         * {@code bundleName} with the legacy code in place of the language that follows the base
         * name; null if the language has none or the name is not of that form, as an overridden
         * {@code toBundleName} may give (BundleLegacyCalls, "shapes").
         */
        private static String legacyName(String bundleName, String baseName, String language) {
            String legacy = switch (language) {
                case "he" -> "iw";
                case "id" -> "in";
                case "yi" -> "ji";
                default -> null;
            };
            if (legacy == null) {
                return null;
            }
            String head = baseName + "_" + language;
            int end = head.length();
            if (!bundleName.startsWith(head)
                    || bundleName.length() > end && bundleName.charAt(end) != '_') {
                return null;
            }
            return baseName + "_" + legacy + bundleName.substring(end);
        }

        /**
         * A new instance of the class bundle of this name; null if there is no class of the name.
         * A class that cannot be a bundle throws, uninitialized (BundleDirect, "classes"). What
         * the constructor throws is the cause of an {@code InstantiationException}; a failure to
         * initialize the class is thrown as it is (BundleLegacyCalls, "failures").
         */
        private static ResourceBundle instantiate(String bundleName)
                throws IllegalAccessException, InstantiationException {
            // The declared list, when there is one, holds every class of a getBundle call's list.
            Object[] known = BundleFactory.declared();
            if (known.length == 0) {
                known = classes();
            }
            for (Object entry : known) {
                if (entry instanceof String others) {
                    refuse(others, bundleName);
                    continue;
                }
                BundleFactory factory = (BundleFactory) entry;
                if (factory.type().getName().equals(bundleName)) {
                    factory.initialize();
                    try {
                        return (ResourceBundle) factory.create();
                    } catch (Throwable thrown) {
                        InstantiationException failed = new InstantiationException();
                        failed.initCause(thrown);
                        throw failed;
                    }
                }
            }
            return null;
        }

        /** Throws what a direct call does for a class {@link BundleFactory#declared} lists by name. */
        private static void refuse(String others, String name)
                throws IllegalAccessException, InstantiationException {
            // A line break separates the names, so a name that has one is none of them.
            if (name.indexOf('\n') >= 0) {
                return;
            }
            if (others.contains("\nn" + name + "\n")) {
                throw new NoClassDefFoundError(name);
            }
            if (others.contains("\nc" + name + "\n")) {
                throw new ClassCastException(name + " cannot be cast to ResourceBundle");
            }
            if (others.contains("\ni" + name + "\n")) {
                throw new InstantiationException(name);
            }
            if (others.contains("\na" + name + "\n")) {
                throw new IllegalAccessException(name);
            }
        }

        private ResourceBundle read(String bundleName) throws IOException {
            InputStream stream = Resources.open(toResourceName(bundleName, "properties"));
            if (stream == null) {
                return null;
            }
            try (stream) {
                return new PropertyResourceBundle(stream);
            }
        }

        public long getTimeToLive(String baseName, Locale locale) {
            Objects.requireNonNull(baseName);
            Objects.requireNonNull(locale);
            return TTL_NO_EXPIRATION_CONTROL;
        }

        public boolean needsReload(String baseName, Locale locale, String format,
                ClassLoader loader, ResourceBundle bundle, long loadTime) {
            Objects.requireNonNull(bundle);
            return false;
        }

        /**
         * {@code baseName_language_script_country_variant}, with an empty script and trailing
         * empty parts left out. With no language, country or variant it is the base name.
         */
        public String toBundleName(String baseName, Locale locale) {
            String[] parts = {locale.getLanguage(), locale.getScript(), locale.getCountry(), locale.getVariant()};
            // A script alone names no bundle.
            if (parts[0].isEmpty() && parts[2].isEmpty() && parts[3].isEmpty()) {
                return baseName;
            }
            int last = parts.length - 1;
            while (parts[last].isEmpty()) {
                last--;
            }
            StringBuilder name = new StringBuilder(Objects.requireNonNull(baseName));
            for (int i = 0; i <= last; i++) {
                // An empty script, the second part, leaves no separator behind.
                if (i != 1 || !parts[i].isEmpty()) {
                    name.append('_').append(parts[i]);
                }
            }
            return name.toString();
        }

        public final String toResourceName(String bundleName, String suffix) {
            return bundleName.replace('.', '/') + '.' + Objects.requireNonNull(suffix);
        }

        private static final class NoFallback extends Control {
            NoFallback(List<String> formats) {
                super(formats);
            }

            @Override
            public Locale getFallbackLocale(String baseName, Locale locale) {
                Objects.requireNonNull(baseName);
                Objects.requireNonNull(locale);
                return null;
            }
        }
    }
}
