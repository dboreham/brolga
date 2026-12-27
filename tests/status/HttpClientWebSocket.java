import java.net.http.HttpClient;

public class HttpClientWebSocket {
    public static void main(String[] args) {
        HttpClient.newHttpClient().newWebSocketBuilder();
    }
}
