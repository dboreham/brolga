import java.security.SecureRandom;

/** Missing: the provider of a {@code SecureRandom}. */
public class SecureRandomUse {
    public static void main(String[] args) {
        System.out.println(new SecureRandom().getProvider().getName());
    }
}
