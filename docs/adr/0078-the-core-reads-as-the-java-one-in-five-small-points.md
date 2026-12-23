# 0078. The core reads as the Java one in five small points

- **Date:** 2026-12-22
- **Status:** Accepted. Note (2026-12-23): Java's `FormParam.read` now lets the `UnsupportedOperationException` through too, as here; amends [0073](0073-events-are-declared-by-the-scope.md)

## Context

The final comparison of the two frameworks (Kotlin at `34f7fb7d`, Java at its branch `feature/parity-cube-core`) found five places where the cores still differed with nothing of the platform behind it, the Java one better in each, and two in the Store. The user took the Java way in all of them, and, in one, a way that goes past Java's: below.

## Decision

**The Kotlin core and Store do what the Java ones do in these points, save where said.**

- **A bare `%` in an address stands for itself.** `QueryStringParser` reads the query string on its UTF-8 bytes, as in Java: `+` is a space, `%` with two hex digits is a byte, and a `%` not followed by two hex digits, as in an address typed by hand or cut short, stands for itself (`100%`, `50% off`, `%zz%41` is `%zzA`). It was dropped (`100%` was `100`) or read as a zero byte (`%zz`), and a test said so.
- **A listener of an accepted navigation that fails is not swallowed.** `CubeApplication.navigationAccepted` tells the listeners in order, each whatever failed before it, and returns the first failure with the others suppressed in it; the navigation joins it to its own first failure, as it does with the release, the history and the effects, and it reaches the caller. It was logged and dropped.
- **A place name refuses any white space** (`Char.isWhitespace`, which also takes the no-break spaces Java's `Character.isWhitespace` leaves out: stricter, never looser), as well as `?`, `&`, `#` and `=`, which it already refused.
- **An event and an action with three values**: `EventOf3`, `eventOf3`, `ActionOf3`, `actionOf3`, bound like the others. No Store scope needs one yet; Java has them.
- **A ciphered value sent to an application that takes none is the server's mistake** — past Java here. `CubeApplication.decipherClientValue` throws `UnsupportedOperationException` by default, as in Java, but `FormParam.read` lets it through for a ciphered value, as it lets through the missing application: an application with no remote client is never sent one, so the remote host alerts it as an unexpected error instead of dropping it as the client's. Java's `FormParam.read` wraps it as the client's; report section 8.39 asks Java to do the same as here. Any other decoder's failure stays the client's, on both.
- **In the Store**, a renewal gives its roles to the subject only when the session is the subject's (`StoreSession.userId`), and the cart's timer that clears a message schedules nothing once the cart's presenter is released.

## Consequences

- An address with a literal `%` keeps it, as a Java host reads it; nothing the framework writes has one (`QueryStringBuilder` escapes it).
- A listener that throws now fails the navigation's caller, with the composition kept, as an effect that throws does.
- A place named with a space fails when it is declared.
- ADRs 0042, 0061 and 0072 are corrected where they described the Java framework as it no longer is, or a method that no longer exists.
