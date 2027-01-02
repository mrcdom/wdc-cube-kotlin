# 0133. The client tells its language and time zone

- **Date:** 2026-12-26
- **Status:** Accepted; amended by [0154](0154-an-action-run-in-the-process-reads-the-applications-clock.md); amended by [0163](0163-every-implementation-is-an-object-made-for-each-call.md): the call as it goes over the wire is `ActionCall`, no longer `ApiCall`; amended by [0173](0173-one-authenticator-in-the-registry-and-the-session-in-the-transport.md): `SessionTransport` sends both headers, and `BaseHttpTransport` is gone; amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): `setClock(clock)` fixes only the instant, the zone always comes from the client, and `setClock(clock, timeZone)` is gone

## Context

What an application shows depends on its client's language and time zone: a text in the user's language, a date in the user's day, "today". The server knew neither. An action over REST got no `Accept-Language` from the framework's runner, and none in a time zone. A remote view runs its presenters on the server, so the only clock there was the server's, and its zone was the server's too. A user in Tokyo would see the day before after 3 p.m. in São Paulo.

The language and the zone are the client's input. The client may tell anything, so they can shape what is shown, but never what the client may do.

## Decision

- **`ClientLocale`, in `framework-commons`.** It holds a `language` (a BCP 47 tag, or an `Accept-Language` list) and a `timeZone` (an IANA id or an offset such as `-03:00`). Each value is trimmed, and one that is blank or longer than 256 characters (`MAX_LENGTH`) is none. `or(other)` fills what one does not know from another, and `zoneOr(fallback)` gives the zone, or the fallback when it is not one.
- **The application holds its client's.** `CubeApplication.clientLocale` starts as `ClientLocale.UNKNOWN`. `setClientLocale(told)` keeps the previous value of anything `told` leaves out. It compares, changes and tells in one action of the application: when the result changed, it runs `clientLocaleChanged(previous)`, and an action in progress never sees the value change under it. The application's `language` is what the client told, cleaned but not resolved: it may be a whole `Accept-Language` list, or a tag the application does not know, and only the server's resolution below makes it one the server answers in. `clock`, `timeZone` and `today()` give the application's "now" in the client's zone, or in the system's while the client tells none. `setClock(clock, timeZone)` fixes them for a test, and `setClock(null)` takes them away.
- **A remote client tells them in its messages.** Both browser bridges send `locale: {language, timeZone}` in the first message after each handshake, and again in the next message after either changed. A value the page does not know is left out, and so is the field when it knows neither. The handshake never carries it. The page's values are the browser's (`navigator.language`, and the zone of `Intl.DateTimeFormat`), and an option replaces them (`BridgeOptions.locale` in TypeScript, `RemoteBridge.locale` in Kotlin/JS). The TypeScript bridge sends the values as the page has them; the Kotlin/JS bridge sends them cleaned by `ClientLocale`. The host cleans them either way. It gives them to the application before anything else in the message runs, and also from a message sent again after a reconnect, which runs nothing else: the first message on a new socket may carry an id already run, and the new socket still tells its locale. A value can only be replaced, never taken back: one left out is kept. Fixtures `host/11` and `client/25` hold both sides to this.
- **A call to the API carries them.** `ApiCall.locale` is what `HttpActionRunner` is given (`locale`, asked at each call). The transport sends it as `Accept-Language` and `X-Time-Zone` (`Api.TIME_ZONE_HEADER`), as the WDC Store's `BaseHttpTransport` does. The REST route of `framework-rest` reads both headers, and `LocalActionRunner` is given the application's (`locale`, asked at each call).
- **The server resolves them for each call.** `ApiInvoker.locales`, an `ApiLocales`, makes the call's language and zone from what the client told:
  - the language is the first of the client's, by its `q` weights (an entry with `q=0`, a `q` above 1, `*` or a malformed tag is left out), that the server lists: the same tag in any case, or else one of the same base language (`pt-PT` gives `pt-BR`), or else the server's default;
  - a server that lists no languages takes the client's first tag as it is;
  - the zone is the client's when it is one, and otherwise the server's.
  
  The implementation reads the result in its context: `ApiContext.locale`, `language`, `zone`, `today()`, and `clock`, which `ApiLocales.withClock` fixes in a test.
- **The WDC Store uses all of it.**
  - The invoker lists the catalog's languages, with `en-US` as the default.
  - The remote application gives its runner, in the same process, the values its browser told.
  - Each local view tells its application the device's language and the system's zone once, before the first navigation (`StoreApplication.useDeviceLocale`), and its HTTP runner sends them. A change of the device's language or zone while the app runs is not told again.

## Consequences

- The day an application or an action calls "today" (`CubeApplication.today()`, `ApiContext.today()`) is the client's, and a test fixes it with a clock. Code outside them still reads the system's zone, and is not changed by this record: the WDC Store's `Messages.dateTimeText` and the conversions of `CoerceUtils` (`framework-commons`).
- The values are untrusted input. They are bounded at 256 characters. An action gets them resolved: an unknown language or zone falls back to the server's default, and the application's `timeZone` to the system's. They decide what is shown, never what the caller may do or see ([security-architecture.md](../security-architecture.md)).
- A language the server does not list is answered in the nearest one, or in the default. A client cannot ask for a catalog the server does not have.
- `CubeApplication` now has members named `clock`, `timeZone` and `today`. An application that declared its own under those names renames them; the TodoMVC test application's fake clock became `fakeClock`.
- On JS and Wasm, kotlinx-datetime knows only offsets (`-03:00`) unless the application adds a zone database: a named zone is not known there, and `CubeApplication.timeZone` is the system's. A browser app's client is its own browser, whose zone is the system's anyway. The server and the remote host run on the JVM, which knows every zone.
- None of the WDC Store's actions reads the language or the zone yet. They arrive with every call, for the first action that shows a text or a date of its own.

## Alternatives considered

- **The language and zone as parameters of each action.** Every contract would repeat them, and an action that forgot them would answer in the server's language. The client's locale is the same for all of its calls, so it goes with the call, like the caller does.
- **Only the WebSocket upgrade's `Accept-Language`.** The upgrade has no time zone, and its language does not change when the user changes the page's. A message can carry both, and again when they change.
- **The zone from the client's address.** It guesses where the network is, not where the user is, and it is wrong behind a proxy or a VPN.
