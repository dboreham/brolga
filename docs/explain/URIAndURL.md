# URIAndURL

This library has `java.net.URI`, `URLEncoder` and `URLDecoder`, but not `URL`, `IDN` or networking.

To take an address apart, use `URI`. Opening a connection needs a JVM.

```java
static void exampleURIAndURL() throws Exception {
    System.out.println(URI.create("https://example.com/data.bin").getPath());
}
```
