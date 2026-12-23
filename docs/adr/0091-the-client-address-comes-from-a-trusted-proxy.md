# 0091. The client's address comes from a trusted proxy

- **Date:** 2026-12-23
- **Status:** Accepted; amended by [0094](0094-the-stores-rest-follows-javas-on-what-is-not-platform.md) (one count of sign-ins per address for the REST and the remote views)

## Context

Behind a proxy, every connection comes from the proxy's address. The proxy tells the client's in `X-Real-IP`, which it overwrites. The two sides of the server read the address differently:

- **The remote view's host** believed `X-Real-IP` from any socket (`JavalinWebSocketConnection`). A client that talks to the host directly, with no proxy in between, sets the header to whatever it likes.
- **The REST** never read the header: `ctx.ip()` was the connection's address. Behind the Docker setup's nginx, every client counted as the proxy in the sign-in's per-address limit (`AddressRateLimit`), and the setup turned that limit off.
- **The sign-in of a remote view** was not counted per address at all: an action run inside the server got no address (ADR 0046).

Java has the same gaps. In its answer to the 8.39 report (item 2.14), it proposed believing the header only when a setting says that a proxy is in front, and counting the remote sign-ins by the session's client address. The project owner decided for both frameworks: the setting is a list of the proxies' addresses, with CIDR ranges, and it applies to the whole server, the REST included.

## Decision

**The header is believed only on a connection from a trusted proxy.** `TrustedProxies` (`framework-commons`, JVM) holds the list: addresses (`10.0.0.5`, `::1`) and CIDR ranges (`172.30.0.0/24`, `fd00::/8`). Host names are refused, because resolving them asks the DNS: an IPv4 address is four decimal octets, parsed by hand, and only text with a `:` goes to `InetAddress`, as an IPv6 literal, and only if it is ASCII hex digits, `:` and `.` and starts with a hex digit or a `:`. `InetAddress` looks up any other start as a host name (`.:1`, or a digit of another script, which `Char.isDigit` takes), and refuses text of that form that is no literal without asking. Nothing in `TrustedProxies` ever asks the DNS. `clientAddress(peer, realIp)` is `realIp` when `peer` is in the list and the header holds a literal address, and `peer` otherwise. Either comes without an IPv6 address's brackets (`[::1]` is `::1`), so a client has the same address over REST and on a socket. An empty list believes no header.

- **The REST:** `ClientAddress.install(config, proxies)` (`framework-rest`) makes `ctx.ip()` the client's address on every route, through Javalin's `contextResolver.ip`. What counts per address (`ApiInvoker`'s `clientAddress`, the sign-in's limit) sees the client.
- **The remote view's host:** `DispatcherController.configure(…, trustedProxies = …)` hands the list to each socket's `JavalinWebSocketConnection`, which reads its `clientIp` with it once, as the socket opens. The default is no proxy, so the header is no longer believed unless the application lists one.
- **The remote sign-in counts per address.** `LocalActionRunner` takes a `clientAddress` (by default `null`), asked at each call. The Store's remote view gives its session's client address (`RemoteApplicationSupport.clientAddress`): the attached socket's, or the last one's after it closed, so a sign-in that ends after its page went away still counts. Its challenge, sign-in, resume and renewal count against the same limit as those over REST. A session that never had a socket with a known address has none, and nothing is counted, as before.
- **The Store:** `server.trustedProxies` in `config/application.toml`, empty by default. The Docker setup fixes its network's range (`172.30.0.0/24`) and nginx's address in it (`172.30.0.10`), and lists only that address (`STORE_TRUSTED_PROXIES`). The range would include its gateway, and the backends' direct ports (8081, 8082) come in through it.

## Consequences

- A client that talks to the server directly cannot pick its address, on the REST or on the remote view. Before, on the remote view, it could.
- Behind a listed proxy, the per-address limit sees each client, and it can stay on. The Docker setup still turns it off and limits at nginx, which sees every instance's traffic.
- An application whose proxy is not listed loses the client's address on the remote view: it sees the proxy's, as the REST already did. This is a breaking change for one that relied on the header, and it lands in 0.6.0, which is not out yet.
- Only nginx may tell an address on the Docker setup. A fixed range can collide with a network of the machine that runs it; the setup's README says what to change together.
- The remote view's sign-ins now meet the per-address limit, its resume and renewal too: many pages behind one NAT, signing in within the same minute, share one count and may get a 429. The REST already had this.
- A link-local IPv6 address with a zone (`fe80::1%eth0`) cannot be listed, nor told in the header: a proxy is listed by an address without one.
- For Java: the same list (`server.trustedProxies`, addresses and CIDR ranges), believed by the REST and the remote host alike, and the remote sign-in counted by the session's client address.

## Status notes

- ADR 0046: the per-address limit counts the remote view's sign-ins too, not only those over REST.
- ADR 0083: the remote host believes `X-Real-IP` only from a trusted proxy.
