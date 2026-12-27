# 0244: The HTTP client asks a proxy selector once for each request

- Status: adopted
- Date: 2026-12-26
- Issue: #797

## Decision

- `HttpClient` takes `ProxySelector.getDefault()` when it is built, unless its builder got a selector.
- It calls `select` once for each request, with the request's address, on the thread that sends. A redirect keeps the answer, also when it leads to another host.
- Only the first proxy of the answer counts. An `HTTP` proxy is used. An empty list, `DIRECT` and a `SOCKS` proxy all mean a direct connection.
- A proxy that can't be reached fails the request. No second proxy is tried, and `connectFailed` is never called.
- What `select` throws comes out of `send`, and out of `sendAsync` itself. A null list is a `NullPointerException`.
- The default selector reads the proxy system properties at each call, so a later change counts.
- Kept connections are kept for each proxy. `Proxy-` fields are sent only to a proxy.

## Evidence

The documentation of `HttpClient.Builder.proxy` and `ProxySelector` leaves most of this open. A probe with a selector that writes down its calls settled each point on OpenJDK 25, and the fixture `HttpClientProxy` compares it.

## What is given up

- A second proxy as a fallback, and a program's `connectFailed`.
- A request that a `SOCKS` proxy was meant to carry goes out directly, as on OpenJDK. A plain `Socket` throws there instead, because it has no SOCKS yet.

## What would reopen it

SOCKS in `Socket`, or a JVM that tries further proxies.
