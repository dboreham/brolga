import java.security.Security;

/** Missing: the providers. */
public class SecurityProviders {
    public static void main(String[] args) {
        System.out.println(Security.getProviders().length);
    }
}
