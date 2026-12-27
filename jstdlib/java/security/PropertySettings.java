package java.security;

import java.util.Locale;

import brolga.internal.NameCacheSettings;
import brolga.internal.SecuritySettings;

/** Reads the security properties that classes of this library honour. */
final class PropertySettings extends SecuritySettings {
    private static final String SPACES = " \t\n\u000B\f\r";

    private static final String LINE_ENDS = "\n\r\u0085\u2028\u2029";

    /**
     * Entries are {@code algorithm} or {@code algorithm:provider}, between commas, and the first one
     * available wins. A space inside an entry ends the search, and a line end anywhere after the
     * first comma spoils the whole value (fixture SecurityProperties).
     */
    @Override
    public SecureRandom strongRandom() throws NoSuchAlgorithmException {
        String value = Security.getProperty("securerandom.strongAlgorithms");
        if (value == null) {
            return null;
        }
        if (value.isEmpty()) {
            throw new NoSuchAlgorithmException(
                    "Null/empty securerandom.strongAlgorithms Security Property");
        }
        int from = lineEndAfterComma(value) ? value.length() : 0;
        while (from < value.length()) {
            int comma = value.indexOf(',', from);
            int end = comma < 0 ? value.length() : comma;
            String entry = withoutSpaces(value.substring(from, end));
            if (hasSpace(entry)) {
                break;
            }
            SecureRandom random = entry.isEmpty() ? null : available(entry);
            if (random != null) {
                return random;
            }
            from = end + 1;
        }
        throw new NoSuchAlgorithmException("No strong SecureRandom impls available: " + value);
    }

    private static boolean lineEndAfterComma(String value) {
        int comma = value.indexOf(',');
        for (int i = comma + 1; comma >= 0 && i < value.length(); i++) {
            if (LINE_ENDS.indexOf(value.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static String withoutSpaces(String text) {
        int from = 0;
        int to = text.length();
        while (from < to && SPACES.indexOf(text.charAt(from)) >= 0) {
            from++;
        }
        while (to > from && SPACES.indexOf(text.charAt(to - 1)) >= 0) {
            to--;
        }
        return text.substring(from, to);
    }

    private static boolean hasSpace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (SPACES.indexOf(text.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    // An empty provider name is getInstance's own IllegalArgumentException.
    private static SecureRandom available(String entry) {
        int colon = entry.indexOf(':');
        try {
            return colon < 0
                    ? SecureRandom.getInstance(entry)
                    : SecureRandom.getInstance(entry.substring(0, colon), entry.substring(colon + 1));
        } catch (NoSuchAlgorithmException | NoSuchProviderException unavailable) {
            return null;
        }
    }

    /**
     * Words between commas, in any order and case, each kind at most once: a mechanism, an
     * algorithm, a strength, a capability and whether CTR_DRBG uses its derivation function
     * (fixture SecurityProperties).
     */
    @Override
    public String drbg() throws NoSuchAlgorithmException {
        String config = Security.getProperty("securerandom.drbg.config");
        if (config == null) {
            return null;
        }
        String mechanism = null;
        String algorithm = null;
        String capability = null;
        String derivation = null;
        Integer strength = null;
        int from = 0;
        while (from <= config.length()) {
            int comma = config.indexOf(',', from);
            int end = comma < 0 ? config.length() : comma;
            String word = config.substring(from, end).trim();
            from = end + 1;
            if (word.isEmpty()) {
                continue;
            }
            String upper = word.toUpperCase(Locale.ROOT);
            switch (upper) {
                case "HASH_DRBG" -> mechanism = once(mechanism, "Hash_DRBG", "mechanism name");
                case "HMAC_DRBG" -> mechanism = once(mechanism, upper, "mechanism name");
                case "CTR_DRBG" -> mechanism = once(mechanism, upper, "mechanism name");
                case "PR_AND_RESEED" ->
                        capability = once(capability, "pr_and_reseed", "capability");
                // The JVM makes a DRBG that can reseed even when asked for none.
                case "RESEED_ONLY", "NONE" ->
                        capability = once(capability, "reseed_only", "capability");
                case "USE_DF" -> derivation = once(derivation, "use_df", "usedf flag");
                case "NO_DF" -> derivation = once(derivation, "no_df", "usedf flag");
                default -> {
                    Integer number = number(word);
                    if (number == null) {
                        algorithm = once(algorithm, upper, "algorithm name");
                    } else if (number < 0) {
                        throw refused(
                                "strength in securerandom.drbg.config cannot be negative: " + number);
                    } else if (strength != null) {
                        throw twice("strength");
                    } else {
                        strength = number;
                    }
                }
            }
        }
        boolean counter = "CTR_DRBG".equals(mechanism);
        int bits = strength == null ? 128 : strength;
        if (bits > 256) {
            throw refused("strength too big: " + bits);
        }
        if (algorithm == null) {
            algorithm = counter ? "AES-256" : "SHA-256";
        }
        int most = strongest(algorithm, counter);
        if (most == 0) {
            throw refused(algorithm + " not supported in " + (counter ? "CTR_DBRG" : "Hash_DBRG"));
        }
        if (bits > most) {
            throw refused(algorithm + " does not support strength " + bits);
        }
        int level = bits <= 112 ? 112 : bits <= 128 ? 128 : bits <= 192 ? 192 : 256;
        String text = (mechanism == null ? "Hash_DRBG" : mechanism) + "," + algorithm + "," + level
                + "," + (capability == null ? "reseed_only" : capability);
        return counter ? text + "," + (derivation == null ? "use_df" : derivation) : text;
    }

    private static Integer number(String word) {
        try {
            return Integer.parseInt(word);
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** The highest strength of an algorithm in its mechanism, or 0 when it has none there. */
    private static int strongest(String algorithm, boolean counter) {
        if (counter) {
            return switch (algorithm) {
                case "AES-128" -> 128;
                case "AES-192" -> 192;
                case "AES-256" -> 256;
                default -> 0;
            };
        }
        return switch (algorithm) {
            case "SHA-224", "SHA-512/224" -> 192;
            case "SHA-256", "SHA-512/256", "SHA-384", "SHA-512" -> 256;
            default -> 0;
        };
    }

    private static String once(String held, String word, String kind)
            throws NoSuchAlgorithmException {
        if (held != null) {
            throw twice(kind);
        }
        return word;
    }

    private static NoSuchAlgorithmException twice(String kind) {
        return refused(kind + " cannot be provided more than once in securerandom.drbg.config");
    }

    // Both messages are the JVM's, the class name in the first included (fixture SecurityProperties).
    private static NoSuchAlgorithmException refused(String reason) {
        return new NoSuchAlgorithmException(
                "Error constructing implementation (algorithm: DRBG, provider: SUN, "
                        + "class: sun.security.provider.DRBG)",
                new IllegalArgumentException(reason));
    }

    @Override
    public NameCacheSettings nameCache() {
        return new NameCacheProperties();
    }
}
