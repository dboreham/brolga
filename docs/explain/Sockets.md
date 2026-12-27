# Sockets

TCP sockets and name lookup work, but channels, `isReachable`, `NetworkInterface`, a `Socket` through a given `Proxy`, SOCKS proxies, `SocketImpl` and socket factories of your own do not exist yet.

To learn whether a host answers, connect to the port of the service with a time limit instead of calling `isReachable`. To change what a socket does, subclass `Socket` or `ServerSocket` instead of writing a `SocketImpl`.

```java
static void exampleSockets() throws Exception {
    InetAddress host = InetAddress.ofLiteral("127.0.0.1");
    System.out.println(new InetSocketAddress(host, 8080));
}
```
