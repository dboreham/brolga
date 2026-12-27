import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public class HttpClientHttps {
    public static void main(String[] args) throws InterruptedException {
        try {
            HttpClient.newHttpClient()
                    .send(HttpRequest.newBuilder(URI.create("https://127.0.0.1:1/")).build(),
                            HttpResponse.BodyHandlers.ofString());
        } catch (IOException failed) {
            System.out.println(failed.getClass().getSimpleName() + ": " + failed.getMessage());
        }
    }
}
