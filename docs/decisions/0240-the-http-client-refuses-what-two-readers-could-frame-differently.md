# 0240: The HTTP client refuses what two readers could frame differently

- Status: adopted
- Date: 2026-12-26

## Decision

`HttpClient` reads where an answer begins and ends strictly by RFC 9112. A head or a chunk that two readers could divide in different ways ends the connection with an `IOException`.

- Bytes that arrive on a kept connection before a request takes it are never that request's answer. The connection is closed.
- When a server answers before it has read the whole request body, the program gets the answer. The rest of the body isn't sent, and the connection is closed.
- Cookies follow RFC 6265.

## Evidence

The rules come from RFC 9110, RFC 9112 and RFC 6265. The fixtures `HttpClientStrict` and `HttpClientLimits` walk what is refused, `HttpClientAnswers` what is read as on the JVM, and `HttpClientStray` sends 5,000 requests to a server that writes more than it was asked for.

## What is given up

- Servers that frame their answers loosely.
- The end of a request body that a server answered early.

## What would reopen it

A server in real use that this client refuses.
