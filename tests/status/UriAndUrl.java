import java.net.URI;

/** Missing: {@code java.net.URL} and networking. */
public class UriAndUrl {
    public static void main(String[] args) throws Exception {
        System.out.println(URI.create("https://example.com").toURL());
    }
}
