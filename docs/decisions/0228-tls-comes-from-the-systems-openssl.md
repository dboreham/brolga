# 0228: TLS comes from the system's OpenSSL

- Status: adopted by the owner on 2026-12-25
- Date: 2026-12-25
- Issue: #798

## Decision

- **The library calls the OpenSSL installed on the machine.** It loads `libssl` and `libcrypto` when a program first uses TLS. A program that can't reach TLS doesn't change.
- **The binding is library Java code** on `java.lang.foreign`. The runtime's linked dependencies stay `libc` and `libm`.
- **OpenSSL never touches a socket.** It reads and writes memory buffers, and our sockets move the bytes, so a thread that waits parks as in decision 0182.
- **The binding uses no callbacks from C.** They work only on x86-64 and can't switch threads (decision 0202).
- **OpenSSL 3 and 4 are accepted** (`libssl.so.3`, `libssl.so.4`), from 3.0 on. Where a machine has both, the program loads the newest major version we accept.
- **3.0 is accepted although its upstream support ended** in September 2026. Keeping an installed copy patched is the distribution's job.
- **A missing or unusable OpenSSL is an exception** that names the library. Nothing weaker takes its place.
- **OpenSSL checks the certificate chain and the host name.** Both checks are always on for the default context.
- **Trusted roots are OpenSSL's defaults** for the machine, which `SSL_CERT_FILE` and `SSL_CERT_DIR` can change.
- **The first version is a client with the default settings:** `https` in `HttpClient` (#797), and the default `SSLSocketFactory`. `SSLContext.init` stays a build error until it works for every trust manager (principle 15). Server-side TLS comes later.

## Context

A server can leave TLS to a proxy, but a client can't. The JDK brings its own TLS code and root certificates. A compiled program has neither, so they have to come from somewhere.

| Source | How a security fix reaches a built program | Main problem |
| --- | --- | --- |
| System OpenSSL | The system updates it and the program restarts | The machine must have it |
| C or Rust library linked in | We release, and every user rebuilds | Its security fixes become our job |
| Bouncy Castle built in | We release, and every user rebuilds | Table-based AES, below |
| Our own Java | We release, and every user rebuilds | We would write a TLS implementation |

## Evidence

- The 22 OpenSSL functions that a client needs were looked up in the export lists of 3.0.0, 3.5.0 and 4.0.0. All three have all of them.
- A minimum above 3.0 would shut out current systems. On 2026-12-25 Ubuntu 24.04 had 3.0.13 with its own patches, Debian 12 had 3.0.22, Debian 13 had 3.5.10 and Debian unstable had 3.6.5. None had 4.0.
- TeaVM has no `javax.net` or `javax.crypto` class at the pinned commit `96bc6bd`.
- Bouncy Castle's `AESEngine`, which its lightweight TLS code uses, looks up tables at positions that depend on the key. Other code on the same CPU can sometimes recover a key from that.
- Our optimizer makes no promise that code takes the same time for every secret.
- `libssl.so.3` and `libcrypto.so.3` take 7.2 MB on Ubuntu x86-64.
- Nothing was timed, and no binding has been written. The choice between the system's copy and a linked one rests on reasoning about who ships security fixes.

## What is given up

- **One-file deployment.** An empty container image needs the two libraries and a root certificate file.
- **macOS without an install.** Apple supplies no OpenSSL to link against (not checked against Apple's documentation), so users would install one. Sockets don't work there yet either (decision 0182).
- **OpenJDK's list of roots.** The machine's list can differ, so a server can be trusted on one and refused on the other. The status page has to list this once the client exists.

## For a program that must carry its own TLS

Bouncy Castle's `bctls` jar with its lightweight API, over our sockets.

**It doesn't build yet.** Two small clients on Bouncy Castle 1.87 were checked with `brolgac --check` on `main` at `3abaeb44`. One pins a certificate and the other verifies a chain. Each has the same 7 findings, in 6 of about 7,300 to 7,700 reachable methods, and all come from four missing JDK classes:

| Missing | Where Bouncy Castle uses it |
| --- | --- |
| `java.util.WeakHashMap` (#127) | A cache in `BigIntegers` |
| `java.security.Permission` (#803) | The superclass of `CryptoServicesPermission` |
| `java.security.AccessControlException` (#803) | `Properties.isOverrideSet` and `isOverrideSetTo` |
| `java.security.Security.getProperty` (#803) | `Properties` |

Neither client has been run, here or on a JVM, so that they work is still to be shown.

With that API **the program has to check the server's certificate itself**. A program that skips the check still connects, to any server. The table-based AES above applies too.

## What would reopen it

- Static binaries, which can't load the system's copy.
- A target that has no OpenSSL and where users can't add one.
- Bouncy Castle or a Java library whose ciphers use the CPU's AES instructions here.
