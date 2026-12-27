# HttpClient

`HttpClient.send` and `sendAsync` work for `http` addresses, but `WebSocket` does not exist yet. `https` is not supported yet either: the program builds, and `send` and `sendAsync` fail with an `IOException`.

For an `https` address, send to a proxy on the loopback address that adds TLS.

```java
static void exampleHttpClient() throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:8080/")).build();
    HttpClient client = HttpClient.newHttpClient();
    CompletableFuture<Void> printed = client.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
            .thenAccept(response -> response.body().forEach(System.out::println));
    printed.cancel(true);
}
```
