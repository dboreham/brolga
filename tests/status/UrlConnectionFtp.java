import java.io.IOException;
import java.net.URI;

public class UrlConnectionFtp {
    public static void main(String[] args) throws Exception {
        for (String address : new String[] {"ftp://127.0.0.1:1/file", "jrt:/java.base/java/lang/Object.class"}) {
            try {
                URI.create(address).toURL().openConnection();
                System.out.println(address + " has a connection");
            } catch (IOException failed) {
                System.out.println(failed.getMessage());
            }
        }
    }
}
