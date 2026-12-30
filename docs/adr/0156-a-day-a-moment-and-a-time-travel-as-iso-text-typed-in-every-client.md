# 0156. A day, a moment and a time travel as ISO text, typed in every client

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0152](0152-a-form-field-is-one-declaration-of-the-scope.md) and [0153](0153-a-fields-writer-keeps-the-views-state-of-the-field.md)

## Context

A scope had no way to carry a day. The Store's purchases and receipt sent their date as epoch milliseconds (`Long`), and each view made a day of it on its own: in UTC, because the views did not know the client's zone. A purchase made at 10 p.m. in New York showed the next day. The generated contract typed the value as a number, so nothing told a view that it was a date at all; and a form could not hold a day (a field of `LocalDate` was refused), nor an address name one.

## Decision

**A day, a moment of a day and a time of day are values of a scope, of an event and of an address: `LocalDate`, `LocalDateTime` and `LocalTime` (kotlinx-datetime), written as one ISO 8601 text each, the seconds always written.** `2026-12-29`, `2026-12-29T09:30:00`, `09:30:00`; a fraction of a second only when there is one, without trailing zeros.

- **One text, one reading.** `IsoText` (`framework-commons`) writes them (`of`) and reads them strictly (`date`, `dateTime`, `time`): the digits of the pattern, a real day (`2026-02-30` is none), the seconds optional when read; anything else is none (`null`).
- **The scope** writes them as that text (`Scope.writeValue`). A form field may hold one (`field(FormParam.asDate("movesOn"), null)`), as it holds a text or a number.
- **An event or a form field reads them** with `FormParam.asDate`, `asDateTime` and `asTime`: no value, or an empty one, is none; a text that is no day is the client's mistake (`ClientInputException`), so that view's form data and events of the message are not taken, as for a number that does not convert.
- **An address** writes them with `CubeIntent.setParameter(name, day)` and reads them with `getParameterAsDate(name, default)` (`…DateTime`, `…Time`): a text that is no day gives the default. An address is the user's to type, as with a page ([0155](0155-pages-count-from-1-where-a-person-reads-them.md)).
- **Typed in every client.** `GenerateViewContract` writes them in TypeScript as `IsoDate`, `IsoDateTime` and `IsoTime`, branded strings declared in a generated `iso.ts` at the root of the contract, with `IsoDate.of(text)` (and the other two) to make one from an input's text, `null` for one that is no day. In Kotlin/JS the state reads `LocalDate?` (`scope.date("x")`, `dateTime`, `time` of `RemoteScope`, which read a text that is no day as none), and a sender or a field's writer takes `LocalDate?` and sends `IsoText.of(day)`. A structure's day is optional in the TypeScript state, as its texts are.
- **An instant is not a day.** A presenter that holds one (the moment a purchase was made, epoch milliseconds in the API) gives the view its day in the application's zone (`CubeApplication.timeZone`, [0133](0133-the-client-tells-its-language-and-time-zone.md)): the client's once it told one, the system's (for a remote view, the server's) until then. The Store's `PurchaseInfo.date` and `ReceiptForm.date` are `LocalDate?`, made in the presenter from the API's instant and that zone; the receipt's text file says the same day.
- **A zone told later makes the days again.** A remote page tells its zone in its first message, which may come after the Home loaded. `StoreApplication.clientLocaleChanged` reads the purchases on screen and the receipt again when the zone changed, so the days shown are the client's from then on.

## Consequences

- Every view shows the purchase's day where the client is, the same in each; none converts an instant any more, and none needs the zone. The days shown move for a client far from UTC: that is the fix. `ClientDayTest` shows a purchase made at 10 p.m. in New York on the day it was there, and `HomePurchasesPanelTest` the days made again when the zone is told later.
- The wire changes for these values only: a text where a number was. The Store's contract is regenerated; the conformance fixtures carry none of these values and do not change.
- The API keeps its instants (epoch milliseconds): an instant is the same everywhere, and the day is the client's to make.
- A field's types ([0152](0152-a-form-field-is-one-declaration-of-the-scope.md), [0153](0153-a-fields-writer-keeps-the-views-state-of-the-field.md)) are now a text, a number, a boolean, an enum, a day, a moment or a time; the writer sends the ISO text, which the view's state holds.

## Alternatives considered

- **Epoch milliseconds, with the zone sent to the views.** Each view would convert it, in four languages, and a day picked in a form has no instant at all.
- **A structure `{year, month, day}`.** Nothing reads it but the generated code, and an `<input type="date">` gives and takes the ISO text already.
- **Instants as ISO text with an offset.** Not needed by any scope yet; the presenter that has one gives the day or the moment it means for the client.
