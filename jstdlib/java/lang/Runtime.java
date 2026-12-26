package java.lang;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import brolga.internal.ShutdownHooks;

/** The running program: its heap and processors, how to end it, and what runs as it ends. */
public class Runtime {
    private static final Runtime CURRENT = new Runtime();

    private Runtime() {
    }

    public static Runtime getRuntime() {
        return CURRENT;
    }

    public static Version version() {
        return VersionHolder.VALUE;
    }

    private static final class VersionHolder {
        private static final Version VALUE = Version.parse(BuildJdk.RUNTIME_VERSION);
    }

    public static final class Version implements Comparable<Version> {
        private final List<Integer> version;
        private final Optional<String> pre;
        private final Optional<Integer> build;
        private final Optional<String> optional;
        private final String text;

        private Version(List<Integer> version, Optional<String> pre,
                Optional<Integer> build, Optional<String> optional, String text) {
            this.version = version;
            this.pre = pre;
            this.build = build;
            this.optional = optional;
            this.text = text;
        }

        public static Version parse(String s) {
            if (s == null) {
                throw new NullPointerException();
            }
            if (s.isEmpty()) {
                throw new NumberFormatException("For input string: \"\"");
            }
            int len = s.length();
            int i = 0;

            if (!isNonZeroDigit(s.charAt(i))) {
                throw invalid(s);
            }
            int segStart = i;
            i++;
            while (i < len && isAsciiDigit(s.charAt(i))) {
                i++;
            }
            List<String> rawVersion = new ArrayList<>();
            rawVersion.add(s.substring(segStart, i));

            while (i < len && s.charAt(i) == '.') {
                while (i < len && s.charAt(i) == '.') {
                    i++;
                    if (i >= len) {
                        throw invalid(s);
                    }
                    char c = s.charAt(i);
                    if (c == '0') {
                        i++;
                        if (i < len && s.charAt(i) != '.' && s.charAt(i) != '-' && s.charAt(i) != '+') {
                            throw invalid(s);
                        }
                        rawVersion.add("0");
                    } else if (isNonZeroDigit(c)) {
                        int start = i;
                        i++;
                        while (i < len && isAsciiDigit(s.charAt(i))) {
                            i++;
                        }
                        rawVersion.add(s.substring(start, i));
                        break;
                    } else {
                        throw invalid(s);
                    }
                }
                if (rawVersion.get(rawVersion.size() - 1).equals("0")) {
                    throw invalid(s);
                }
            }

            String preStr = null;
            if (i < len && s.charAt(i) == '-') {
                i++;
                int preStart = i;
                while (i < len && isPreChar(s.charAt(i))) {
                    i++;
                }
                if (i == preStart) {
                    throw invalid(s);
                }
                preStr = s.substring(preStart, i);
                if (i < len && s.charAt(i) != '+' && s.charAt(i) != '-') {
                    if (allOptChars(s, i)) {
                        throw new IllegalArgumentException(
                                "optional component must be preceded by a pre-release component or '+': '"
                                        + s + "'");
                    }
                    throw invalid(s);
                }
            }

            boolean plus = false;
            String buildStr = null;
            if (i < len && s.charAt(i) == '+') {
                plus = true;
                i++;
                if (i < len && isAsciiDigit(s.charAt(i))) {
                    int bStart = i;
                    if (s.charAt(i) == '0') {
                        i++;
                        if (i < len && isAsciiDigit(s.charAt(i))) {
                            throw invalid(s);
                        }
                    } else {
                        i++;
                        while (i < len && isAsciiDigit(s.charAt(i))) {
                            i++;
                        }
                    }
                    buildStr = s.substring(bStart, i);
                }
            }

            String optStr = null;
            if (i < len && s.charAt(i) == '-') {
                i++;
                int optStart = i;
                while (i < len && isOptChar(s.charAt(i))) {
                    i++;
                }
                if (i == optStart) {
                    throw invalid(s);
                }
                optStr = s.substring(optStart, i);
            }

            if (i != len) {
                throw invalid(s);
            }
            if (plus && buildStr == null && optStr == null) {
                throw new IllegalArgumentException(
                        "'+' found with neither build or optional components: '" + s + "'");
            }
            if (plus && buildStr == null && preStr != null) {
                throw new IllegalArgumentException(
                        "'+' found with pre-release and optional components:'" + s + "'");
            }

            List<Integer> nums = new ArrayList<>(rawVersion.size());
            for (String part : rawVersion) {
                nums.add(Integer.parseInt(part));
            }
            Integer buildNum = buildStr == null ? null : Integer.parseInt(buildStr);
            return new Version(Collections.unmodifiableList(nums),
                    Optional.ofNullable(preStr), Optional.ofNullable(buildNum),
                    Optional.ofNullable(optStr), s);
        }

        private static IllegalArgumentException invalid(String s) {
            return new IllegalArgumentException("Invalid version string: '" + s + "'");
        }

        private static boolean isNonZeroDigit(char c) {
            return c >= '1' && c <= '9';
        }

        private static boolean isAsciiDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private static boolean isPreChar(char c) {
            return isAsciiDigit(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        }

        private static boolean isOptChar(char c) {
            return isPreChar(c) || c == '-' || c == '.';
        }

        private static boolean allOptChars(String s, int from) {
            for (int i = from; i < s.length(); i++) {
                if (!isOptChar(s.charAt(i))) {
                    return false;
                }
            }
            return from < s.length();
        }

        private static boolean allDigits(String s) {
            for (int i = 0; i < s.length(); i++) {
                if (!isAsciiDigit(s.charAt(i))) {
                    return false;
                }
            }
            return !s.isEmpty();
        }

        /** Compares two strings of digits as numbers of any size. */
        private static int compareUnsignedDecimal(String a, String b) {
            // From the highest place either has, where a missing digit counts as 0.
            for (int place = Math.max(a.length(), b.length()); place > 0; place--) {
                char x = place <= a.length() ? a.charAt(a.length() - place) : '0';
                char y = place <= b.length() ? b.charAt(b.length() - place) : '0';
                if (x != y) {
                    return x < y ? -1 : 1;
                }
            }
            return 0;
        }

        private int elementAt(int index) {
            return index < version.size() ? version.get(index) : 0;
        }

        public int feature() {
            return version.get(0);
        }

        public int interim() {
            return elementAt(1);
        }

        public int update() {
            return elementAt(2);
        }

        public int patch() {
            return elementAt(3);
        }

        @Deprecated(since = "10")
        public int major() {
            return feature();
        }

        @Deprecated(since = "10")
        public int minor() {
            return interim();
        }

        @Deprecated(since = "10")
        public int security() {
            return update();
        }

        public List<Integer> version() {
            return version;
        }

        public Optional<String> pre() {
            return pre;
        }

        public Optional<Integer> build() {
            return build;
        }

        public Optional<String> optional() {
            return optional;
        }

        @Override
        public int compareTo(Version other) {
            int order = compareToIgnoreOptional(other);
            if (order != 0) {
                return order;
            }
            if (optional.isEmpty()) {
                return other.optional.isEmpty() ? 0 : -1;
            }
            return other.optional.isEmpty() ? 1 : optional.get().compareTo(other.optional.get());
        }

        public int compareToIgnoreOptional(Version other) {
            if (other == null) {
                throw new NullPointerException();
            }
            int aSize = version.size();
            int bSize = other.version.size();
            int shared = Math.min(aSize, bSize);
            for (int i = 0; i < shared; i++) {
                int diff = version.get(i) - other.version.get(i);
                if (diff != 0) {
                    return diff;
                }
            }
            if (aSize != bSize) {
                return aSize - bSize;
            }

            int order = preReleaseOrder(pre, other.pre);
            if (order == 0) {
                // Build numbers are never negative, so a version without one comes first.
                order = Integer.compare(build.orElse(-1), other.build.orElse(-1));
            }
            return order;
        }

        /** A version with no pre-release part comes last, and a number comes before a word. */
        private static int preReleaseOrder(Optional<String> a, Optional<String> b) {
            if (a.isEmpty() || b.isEmpty()) {
                return Boolean.compare(a.isEmpty(), b.isEmpty());
            }
            boolean number = allDigits(a.get());
            if (number != allDigits(b.get())) {
                return number ? -1 : 1;
            }
            return number ? compareUnsignedDecimal(a.get(), b.get()) : a.get().compareTo(b.get());
        }

        @Override
        public String toString() {
            return text;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Version other)) {
                return false;
            }
            return version.equals(other.version)
                    && pre.equals(other.pre)
                    && build.equals(other.build)
                    && optional.equals(other.optional);
        }

        public boolean equalsIgnoreOptional(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Version other)) {
                return false;
            }
            return version.equals(other.version)
                    && pre.equals(other.pre)
                    && build.equals(other.build);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(version, pre, build, optional);
        }
    }

    /** The maximum heap in bytes, or the machine's memory when the program has no maximum. */
    public long maxMemory() {
        return heapMax();
    }

    /** The bytes the heap may reach before the next collection, or holds now when that is more. */
    public long totalMemory() {
        return heapTotal();
    }

    /** The part of {@link #totalMemory} that no object, live or not yet collected, occupies. */
    public long freeMemory() {
        return heapFree();
    }

    private static native long heapMax();

    private static native long heapTotal();

    private static native long heapFree();

    /** Collects garbage now. */
    public void gc() {
        System.gc();
    }

    /** The processors the program may use, at least 1. Java code runs on one at a time. */
    public int availableProcessors() {
        return processors();
    }

    private static native int processors();

    public void exit(int status) {
        System.exit(status);
    }

    public void halt(int status) {
        ShutdownHooks.halt(status);
    }

    public void addShutdownHook(Thread hook) {
        ShutdownHooks.add(hook);
    }

    public boolean removeShutdownHook(Thread hook) {
        return ShutdownHooks.remove(hook);
    }
}
