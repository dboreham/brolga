package java.nio.file.attribute;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class PosixFilePermissions {
    private PosixFilePermissions() {
    }

    private static final char[] LETTERS = { 'r', 'w', 'x' };

    /** The nine-character form, such as {@code rwxr-x---}. */
    public static String toString(Set<PosixFilePermission> perms) {
        StringBuilder text = new StringBuilder(9);
        for (int i = 0; i < 9; i++) {
            text.append('-');
        }
        for (PosixFilePermission permission : perms) {
            if (permission != null) {
                text.setCharAt(permission.ordinal(), LETTERS[permission.ordinal() % 3]);
            }
        }
        return text.toString();
    }

    public static Set<PosixFilePermission> fromString(String perms) {
        if (perms.length() != 9) {
            throw new IllegalArgumentException("Invalid mode");
        }
        Set<PosixFilePermission> result = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] all = PosixFilePermission.values();
        for (int i = 0; i < 9; i++) {
            char c = perms.charAt(i);
            if (c == LETTERS[i % 3]) {
                result.add(all[i]);
            } else if (c != '-') {
                throw new IllegalArgumentException("Invalid mode");
            }
        }
        return result;
    }

    /** An attribute named {@code posix:permissions} that holds a copy of {@code perms}. */
    public static FileAttribute<Set<PosixFilePermission>> asFileAttribute(Set<PosixFilePermission> perms) {
        return new PermissionsAttribute(perms);
    }

    private static final class PermissionsAttribute implements FileAttribute<Set<PosixFilePermission>> {
        private final Set<PosixFilePermission> held;

        PermissionsAttribute(Set<PosixFilePermission> source) {
            held = new HashSet<>(source);
            // The lambda's parameter type refuses an element of another class.
            held.forEach((PosixFilePermission permission) -> Objects.requireNonNull(permission));
        }

        @Override
        public String name() {
            return "posix:permissions";
        }

        @Override
        public Set<PosixFilePermission> value() {
            return Collections.unmodifiableSet(held);
        }
    }
}
