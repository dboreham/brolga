import java.io.IOException;
import java.net.URI;

public class UrlConnectionHttps {
    public static void main(String[] args) {
        try {
            URI.create("https://127.0.0.1:1/").toURL().openStream();
        } catch (IOException failed) {
            System.out.println(failed.getClass().getSimpleName() + ": " + failed.getMessage());
        }
    }
}
