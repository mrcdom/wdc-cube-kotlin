# 0147. A socket proves its session in the handshake, and the host guards the upgrade

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md) (the protocol version) and [0011](0011-remote-channel-security.md) (what the key protects)

## Context

The remote channel had five weak points:

- **The session id was in the URL.** The socket opened at `/dispatcher/<session id>`, and the id is the session's credential: whoever has it can take the session over. URLs go into the logs of proxies, load balancers and monitoring, where an id stays readable long after the page closed.
- **The host checked no `Origin`.** A page of another site could open a socket to the host in the user's browser.
- **One client could fill the host.** `maxSessions` limits the sessions of everyone together. A single address asking for sessions without end took every place, and a socket that never sent its handshake held its connection open for as long as it liked.
- **The key agreement is not authenticated.** The ECDH exchange of each connection guards against someone who records the traffic, not against someone between the two ends. Nothing said so, and nothing refused a socket that did not come over TLS.
- **The CI ran actions by tag.** A tag can be moved to other code.

## Decision

- **Protocol 3: the handshake carries the session id; the path, only its route.** The route is the id's part before the dot (`RemoteAppSecurity.routeOf`): Base62, at most 64 characters. The id is `route.signature`, and the signature is the secret. The socket opens at `/dispatcher/<route>`, and its handshake carries `"appId"`, the whole id. The host (`RemoteDispatcher`) takes the socket as the session's only when the id is signed by it and its route is the path's; otherwise it closes it with `4001`. A second handshake naming another id is closed the same way. Until its handshake the socket belongs to no session, and one that sends none in 10 s (`RemoteDispatcher.HANDSHAKE_TIMEOUT`) is closed with `1008` (`handshake_timeout`); the wait runs on the registry's scheduler ([0140](0140-the-background-work-gets-its-scheduler.md)). A download's address has the route too, `/dispatcher/<route>/download/<n>?exp=&sig=`, and its own signature authorizes the file. The route keeps the proxy's affinity, since it is still the first segment after `/dispatcher/`. A version 2 client names its session in the path alone, with its dot, and that path is no route: the host closes the socket with `4001` (`reload_required`), not with the version's refusal (`4002`). The client forgets its id and reloads, which brings a page of the new version; it is told it is out of date only when the reloaded page is refused with `4001` again before any of its handshakes is answered.
- **The host guards the upgrade** (`UpgradePolicy`, in `remote.backend.javalin`), before any socket opens, with `403`:
  - an `Origin` that names neither the request's own host (same host and port) nor one the application allows (`DispatcherController.configure(allowedOrigins = …)`; the WDC Store passes its CORS settings, through `Cors.allows`) is refused. A request without `Origin`, from a desktop or mobile client, passes;
  - with `requireTls` (`DispatcherController.configure(requireTls = true)`; the WDC Store reads `[server] requireTls`), an upgrade that came neither with an `https` scheme nor with `X-Forwarded-Proto: https` from a trusted proxy is refused. A loopback client always passes, for local development.
- **Each client address has its share** (`RemoteHosting.withAddressLimits`; the framework's default is no limit). The address is the one `TrustedProxies` resolves ([0091](0091-the-client-address-comes-from-a-trusted-proxy.md)):
  - at most `sessionsPerAddress` live sessions (default 50 in the WDC Store, so an office behind one NAT fits); the next one is closed with `4003` for that address only. The check and the count are one step: a session counts for the address it was made for from the moment it is made, under the same lock as the check, before any connection is attached;
  - at most `sessionInitsPerMinute` session ids a minute (default 60 in the WDC Store); the next request gets `429 {"error":"too_many_requests"}` with `Retry-After` (`SessionInitController`, which is given the `trustedProxies`);
  - `0` turns a limit off. The count per minute is `PerMinuteLimit` of `framework-commons`, which the sign-in's limit per address (`AddressRateLimit`) now uses as well.
- **The documents say what the key protects.** The connection key guards against a passive observer; TLS guards against an active one. `requireTls` is off unless the application turns it on (the WDC Store's `[server] requireTls` defaults to `false`): serving HTTPS only and turning it on is the recommendation for production, not a default.
- **The CI pins every action to the commit of its release**, with the tag in a comment, reads the repository only (`permissions: contents: read`; the npm publication adds only the `id-token` its trusted publishing needs), and Dependabot proposes each new release.

## Consequences

- No access log records a session id: the route in the URL opens nothing without the signature, which never leaves the messages.
- Every client changes together: the TypeScript bridge (and so its React and Solid bindings), the Kotlin/JS bridge and the load test's virtual client send `appId` and connect to the route, and the conformance fixtures speak version 3 (`host/16-a-handshake-proves-its-session.json` refuses a handshake without its id). A page cached from before the change opens its socket at a path with the whole id, which is no route: it is closed with `4001`, forgets its id and reloads, and the reload brings the new page. Only a page refused with `4001` again before any handshake is answered is told it is out of date.
- The options are parameters of `DispatcherController.configure` and `SessionInitController.configure`, which already took the contexts and the trusted proxies; the limits go with the registry's other limits, in `RemoteHosting`.
- Many sessions from one address (a load test, a browser check suite behind one proxy) need the limits raised or turned off. The end-to-end suite's own backend (`start-backend.sh`) and the CI's browser tests through nginx (the docker job sets `STORE_SESSIONS_PER_ADDRESS` and `STORE_SESSION_INITS_PER_MINUTE` to `0` for its compose run) turn both off; the compose setup's own defaults stay 50 and 60. The load test's README tells to set both to `0` for a large run; the load test itself sets nothing.
- **Behind a proxy that is not listed in `trustedProxies`** (empty by default), every client reaches the host from the proxy's address: 50 live sessions or 60 session ids a minute then lock the whole site out. List the proxy in `trustedProxies`, or raise or turn off the limits.
- **`requireTls` passes every loopback peer.** An untrusted proxy on the same machine therefore makes every socket pass, and so does a trusted proxy on loopback that sends no `X-Real-IP` (the peer address is then taken as the client's). With `requireTls` on behind a local proxy, list the proxy in `trustedProxies` and have it send `X-Real-IP` and `X-Forwarded-Proto`.
- **`cors.allowAll` lets every `Origin` through**, `null` included: the `Origin` check then guards nothing.
- The limits per address are each instance's, as the sign-in's are ([0091](0091-the-client-address-comes-from-a-trusted-proxy.md)): a request for a session id carries no route, so a proxy spreads them over the instances, and with N of them an address may make up to N times the limit. Where that matters, the proxy limits `/api/session/init` per address, as the compose setup does for `/api/auth`.
- The compose setup is plain HTTP and keeps `requireTls` off; a deployment behind a TLS proxy turns it on. Its nginx passes the `Host` the browser sent, port included (`$http_host`), and the scheme in `X-Forwarded-Proto`, so that the `Origin` check compares host and port.

## Alternatives considered

- **Keep the id in the path and tell operators to mask it in their logs.** It costs no protocol change, but every proxy, balancer and monitor on the way must be set right, and one left wrong leaks every session that passes.
- **Count only the session ids asked for per minute.** A client that keeps sessions alive could still pile them up over their lifetime; the count of live sessions closes that.
- **Refuse plain HTTP always.** Local development and the test setups run without TLS; the setting keeps them working, and loopback always passes.
