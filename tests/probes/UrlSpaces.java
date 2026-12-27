import java.net.URL;

/** Which spaces of an authority the refusals of the JVM leave in their messages. */
public class UrlSpaces {
    public static void main(String[] args) {
        for (String a : new String[] {
            "  u@[a", "u@h:  8  x", "  @[zz]", "[a  b", "[a   b", "[a    b", "[  a", "  [a", "[a  ", "[a b  c  d", "[a \t b", "[a\t\tb",
            "[a \u00a0 b", "[::1]x  y", "u  v@[a", "[zz  ]", "[a  ]x", "a  b:x", "[::1%a  [", "[a  :1",
        }) {
            try {
                new URL("http://" + a + "/");
                System.out.println("[" + a + "] taken");
            } catch (Exception e) {
                System.out.println("[" + a + "] [" + e.getMessage() + "]");
            }
        }
    }
}
