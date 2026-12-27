# URIAndURL

`URL.openConnection`, `openStream` and `getContent` work for `file` and `http` addresses. `JarURLConnection`, `HttpsURLConnection`, `ResponseCache` and `URLConnection.getPermission` do not exist. `https` is not supported yet either: the program builds, and connecting fails with an `IOException`.

Use a connection as a `URLConnection` or a `HttpURLConnection`. For an `https` address, send to a proxy on the loopback address that adds TLS.

```java
static void exampleURIAndURL() throws Exception {
    java.net.URLConnection connection = java.net.URI.create("http://localhost:8080/").toURL().openConnection();
    connection.setUseCaches(false);
}
```
