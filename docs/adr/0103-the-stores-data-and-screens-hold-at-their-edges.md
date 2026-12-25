# 0103. The Store's data and screens hold at their edges

- **Date:** 2026-12-23
- **Status:** Accepted; the reset tells the other instances it can reach since [0112](0112-the-stores-reset-tells-every-instance-it-can.md)

## Context

A review of the Store found a few places where it did less than it should at an edge: a reset, a race, a large delete, a rounding, a cancellation.

- A reset of the demo data (`DBReset.run`) deleted the products and wrote new ones, but the images this instance had read stayed in its cache, under the ids the new products take.
- Two instances that start together on an empty database could both create the migration log, and the second failed there. The other tables of a first run still assume one instance at a time: each is created only if it was missing when the run began.
- A delete of purchases named all of them in one statement: the database driver bounds how many parameters a statement holds.
- A price was rounded to the cent half to even (`$0.125` was `$0.12`) by the presentation and by the views of Compose, native web, iOS and Android, while the cart compares totals rounded half up and the React views (`toLocaleString`) round half up.
- The sign-in caught every failure, the coroutine's cancellation included, and showed it as a connection error.
- A quantity taken as asked cancelled the timer that clears the cart's message at once, while the timer that the message sets is swapped only once a running navigation is accepted.
- The cart's line, which no scope carries, still wrote itself as JSON.

## Decision

- **A reset drops the images it read.** `DBReset.run` clears `ProductImageCache` before it writes the demo data again. The other instances are not told: a reset is for one database in development and in the tests.
- **The migration log is created if it does not exist** (`CREATE TABLE IF NOT EXISTS EN_MIGRATION_LOG`). Making the whole first run safe for two instances at once (a lock over it) is left for when the Store runs that way.
- **A delete of purchases goes in parts** of 1000 purchases (`PurchaseRepositoryImpl.DELETE_PART`), the items of each part before the part.
- **A price is rounded half up**, a tie toward the larger amount, through `roundToLong`: the presentation's `priceText` and each Kotlin view's `formatPrice` (Compose, native web, iOS, Android). `$0.125` is `$0.13`, and `-$0.125` is `-$0.12`.
- **The sign-in lets a cancellation through**, as every other broad catch of the presentation already did.
- **A quantity taken as asked cancels the message's timer once the navigation is accepted** (`app.afterCommit`), as the timer is set: a navigation that fails gives both back as they were.
- **`CartItem` is no `ScopeValue`**: its JSON writer is gone.

## Consequences

- A test that resets the data no longer needs to clear the image cache by hand, though the test environments still do.
- The tests cover a delete of more purchases than one part, a price rounded half up, a refusal that arrives after the application was released (nothing happens, and the persistent sign-in stays), and the seed written over a connection of its own, leaving the module's database as it was.
- Two refusals at once that take the user to the login once are not covered: `StoreApplication.sessionLost` is internal to the presentation, which has no tests of its own, and no screen of the tests' module was found to have two actions refused before the first one's way to the login. The guard (no user, nothing to do) is read in the code.
