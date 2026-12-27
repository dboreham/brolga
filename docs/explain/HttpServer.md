# HttpServer

The HTTP server of `com.sun.net.httpserver` works, but `HttpsServer` with its classes and `SimpleFileServer` do not exist yet.

To serve HTTPS, run an `HttpServer` on the loopback address and end TLS in a proxy in front of it. To serve files, write an `HttpHandler` that reads them with `java.nio.file.Files`, and refuse a path that leaves the folder.

```java
static void exampleHttpServer() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.stop(0);
}
```
