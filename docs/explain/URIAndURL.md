# URIAndURL

This library has `java.net.URI`, `URL`, `URLEncoder`, `URLDecoder` and `IDN`, but not connections through a `URL`. So a `URL` can be made and taken apart, and `openConnection`, `openStream` and `getContent` are missing.

Fetching what an address names needs a JVM. A file is read with `Files` from the `Path` of its `file:` URI.

```java
static void exampleURIAndURL() throws Exception {
    System.out.println(java.net.URI.create("https://example.com/data.bin").toURL().getPath());
}
```
