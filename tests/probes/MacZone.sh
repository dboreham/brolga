#!/bin/bash
# How OpenJDK 25 reads `posix/` in a zone name, the environment and the stream encodings on macOS.
#
# - TZ and user.timezone: a leading 'posix/' is not dropped, as it is on Linux. The name is then
#   unknown, and the C library's offset for it is the answer, which is GMT for most.
# - The environment, user.dir and -D options are UTF-8 in every locale.
# - stdout.encoding names the locale's codeset, also where the JVM has no charset for it and writes
#   UTF-8 (the second column says which it writes).
#
# Run: bash tests/probes/MacZone.sh (needs a JDK and nothing else; it changes no setting).
set -u
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
cat > "$W/Zone.java" <<'EOF'
public class Zone {
    public static void main(String[] a) {
        System.out.println(java.time.ZoneId.systemDefault() + " | " + java.util.TimeZone.getDefault().getID());
    }
}
EOF
cat > "$W/Text.java" <<'EOF'
public class Text {
    static String hex(String s) {
        StringBuilder b = new StringBuilder();
        s.chars().forEach(c -> b.append(Integer.toHexString(c)).append(' '));
        return b.toString();
    }
    public static void main(String[] a) {
        System.out.println(System.getProperty("stdout.encoding") + " writes " + System.out.charset()
                + "; getenv " + hex(System.getenv("V")) + "; property " + hex(System.getProperty("x")));
    }
}
EOF
javac -d "$W" "$W/Zone.java" "$W/Text.java"
for tz in posix/Europe/Paris :posix/Europe/Paris posix/posix/Asia/Tokyo posix/UTC posix/EST posix/PST posix/GMT+5 posix/; do
    printf 'TZ=%-26s %s\n' "$tz" "$(TZ=$tz java -cp "$W" Zone 2>&1 | tr '\n' ' ')"
    printf 'the same as user.timezone    %s\n' "$(TZ=UTC0 java -Duser.timezone="$tz" -cp "$W" Zone 2>&1 | tr '\n' ' ')"
done
for locale in '' C $(locale -a | grep '\.' | awk -F. '!seen[$2]++'); do
    printf 'LC_ALL=%-20s %s\n' "$locale" "$(env -u LANG -u LC_CTYPE LC_ALL="$locale" V=$'\xc3\xa9' java -Dx=$'\xc3\xa9' -cp "$W" Text)"
done
