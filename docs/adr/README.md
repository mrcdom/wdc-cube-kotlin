# Architecture decision records

Each record states one decision that shapes this reference architecture: the problem it answered, what was decided, and what follows from it — including what it costs. They are written for engineers who adopt the architecture, or who wonder why the code is the way it is before changing it.

A record is not edited once accepted, except to fix a mistake or a link. A decision that changes gets a new record, and the statuses say so on both sides: which record supersedes or amends which.

| # | Decision | Status |
|---|---|---|
| [0001](0001-record-architecture-decisions.md) | Record architecture decisions | Accepted |
| [0002](0002-the-cube-knows-only-scopes.md) | The Cube knows only scopes; each rendering technology owns its views | Accepted |
| [0003](0003-places-declared-by-keys-classes.md) | Places are declared by keys classes, in a tree | Accepted |
| [0004](0004-actions-are-guarded-scope-fields.md) | Actions are guarded fields of the scope, run one at a time | Accepted; waiting for the user without the turn in [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md) |
| [0005](0005-computed-state-once-per-paint.md) | Computed state is committed once per paint cycle | Accepted |
| [0006](0006-access-control-at-the-rest-boundary.md) | Access control lives at the REST boundary, as data policies | Accepted |
| [0007](0007-repositories-and-resource-calls.md) | Read-only and read-write repositories; the presentation uses resource calls | Accepted |
| [0008](0008-remote-transactions-over-rest.md) | Remote transactions over REST | Accepted; its `begin` superseded by [0024](0024-a-call-is-carried-out-once.md), its limits by [0025](0025-one-remote-transaction-per-user-at-a-time.md) |
| [0009](0009-suspending-http-on-every-client.md) | HTTP suspends on every client; the remote transaction goes with the coroutine | Accepted |
| [0010](0010-server-driven-remote-views.md) | Server-driven remote views, independent of UI and server technology | Accepted |
| [0011](0011-remote-channel-security.md) | The remote channel: a key agreed per connection, signatures by HMAC | Accepted |
| [0012](0012-scram-sign-in.md) | Sign-in with SCRAM-SHA-256 | Accepted; amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) |
| [0013](0013-the-server-prices-items.md) | The server decides the price of an item | Accepted; the update's rule moved into the item repository |
| [0014](0014-explicit-work-directory.md) | The backend runs from an explicit work directory | Accepted |
| [0015](0015-action-handlers-carry-the-action-name.md) | The method an action runs carries the action's name | Accepted |
| [0016](0016-versioned-remote-protocol.md) | The remote protocol is versioned, and specified by shared fixtures | Accepted |
| [0017](0017-mesh-between-instances.md) | The backend instances tell each other over a WebSocket mesh | Accepted |
| [0018](0018-failed-sign-ins-in-the-database.md) | Failed sign-ins are counted in the database; the per-address limit stays per instance | Accepted; amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) |
| [0019](0019-metrics-and-health.md) | Metrics with Micrometer in Prometheus format, behind a token; live and ready health checks | Accepted |
| [0020](0020-design-tokens.md) | One set of design tokens, generated for every view technology | Accepted |
| [0021](0021-ui-texts-in-one-catalog.md) | The UI texts in one catalog per language, translated by the views from keys | Accepted |
| [0022](0022-remote-alerts-in-the-users-language.md) | The remote views' alerts in the user's language too | Accepted; amends [0021](0021-ui-texts-in-one-catalog.md); what causes the alert changed with [0026](0026-what-a-remote-client-gets-wrong-is-discarded.md); the unexpected error moved to [0041](0041-an-unexpected-error-is-a-counted-toast.md) |
| [0023](0023-docker-compose-from-gradle-artifacts.md) | A compose setup with two instances, its image made from what Gradle built | Accepted |
| [0024](0024-a-call-is-carried-out-once.md) | A call is carried out once: the client names its transactions and its writes | Accepted; supersedes the `begin` of [0008](0008-remote-transactions-over-rest.md) |
| [0025](0025-one-remote-transaction-per-user-at-a-time.md) | One remote transaction per user at a time: the other begins wait their turn | Accepted; supersedes the limits of [0008](0008-remote-transactions-over-rest.md) |
| [0026](0026-what-a-remote-client-gets-wrong-is-discarded.md) | What a remote client gets wrong is discarded, not shown to its user | Accepted |
| [0027](0027-the-outcome-of-a-remote-commit-is-asked-about.md) | The outcome of a remote commit is asked about whenever it is in doubt | Accepted; amends [0024](0024-a-call-is-carried-out-once.md) and [0025](0025-one-remote-transaction-per-user-at-a-time.md) |
| [0028](0028-one-page-per-remote-session.md) | A remote session has one page, and a page is told when it is no longer the one | Accepted; amends [0016](0016-versioned-remote-protocol.md) and [0026](0026-what-a-remote-client-gets-wrong-is-discarded.md); the case it left open is closed by [0032](0032-a-page-says-whether-it-is-new.md) |
| [0029](0029-a-failed-navigation-ends-before-what-follows-it.md) | A failed navigation ends before what follows it, and no failure stops the application | Accepted; the way back replaced by [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) |
| [0030](0030-the-row-cap-holds-for-collections.md) | The row cap holds for the collections of a row | Accepted; amended by [0038](0038-an-entity-met-again-is-not-the-same-rows.md) and [0039](0039-a-repository-says-which-collection-needs-a-limit.md) |
| [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md) | A sign-in attempt is counted before it is judged, and a session is made only with what the user is | Accepted; amends [0018](0018-failed-sign-ins-in-the-database.md); what it left for a decision is closed by [0035](0035-a-login-is-one-users-however-it-is-typed.md) |
| [0032](0032-a-page-says-whether-it-is-new.md) | A page says whether it is new | Accepted; amends [0016](0016-versioned-remote-protocol.md) and [0028](0028-one-page-per-remote-session.md) |
| [0033](0033-the-same-call-is-the-same-id-method-and-address.md) | The same call is the same id, method and address | Accepted; amends [0024](0024-a-call-is-carried-out-once.md) |
| [0034](0034-the-cart-buys-at-the-total-it-shows.md) | The cart buys at the total it shows | Accepted |
| [0035](0035-a-login-is-one-users-however-it-is-typed.md) | A login is one user's, however it is typed | Accepted; amends [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md); the remote views it left to do are done by [0036](0036-a-remote-view-follows-its-user.md) |
| [0036](0036-a-remote-view-follows-its-user.md) | A remote view follows its user | Accepted; amends [0035](0035-a-login-is-one-users-however-it-is-typed.md); amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) |
| [0037](0037-a-notice-signs-out-only-who-changed.md) | A notice that a user's sessions ended signs out only a user who changed | Accepted; amends [0036](0036-a-remote-view-follows-its-user.md); amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) |
| [0038](0038-an-entity-met-again-is-not-the-same-rows.md) | An entity met again in a projection is not the same rows | Accepted; amends [0030](0030-the-row-cap-holds-for-collections.md) |
| [0039](0039-a-repository-says-which-collection-needs-a-limit.md) | A repository says which collection needs a limit | Accepted; amends [0030](0030-the-row-cap-holds-for-collections.md) |
| [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) | A failed navigation is undone, not walked back | Accepted; amends [0029](0029-a-failed-navigation-ends-before-what-follows-it.md); amended by [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md) |
| [0041](0041-an-unexpected-error-is-a-counted-toast.md) | An unexpected error is a toast, one per error | Accepted; amends [0022](0022-remote-alerts-in-the-users-language.md) |
| [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md) | What a failed navigation cannot undo waits for its commit | Accepted; amends [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) and [0004](0004-actions-are-guarded-scope-fields.md) |
| [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) | The presentation calls actions; the repositories stay in the server | Accepted; once the WDC Store has moved, supersedes [0006](0006-access-control-at-the-rest-boundary.md), [0008](0008-remote-transactions-over-rest.md), [0025](0025-one-remote-transaction-per-user-at-a-time.md) and [0027](0027-the-outcome-of-a-remote-commit-is-asked-about.md), and amends [0007](0007-repositories-and-resource-calls.md), [0009](0009-suspending-http-on-every-client.md) and [0024](0024-a-call-is-carried-out-once.md); amended by [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md) |
| [0044](0044-the-store-calls-actions.md) | The WDC Store calls actions, and its security is always on | Accepted; applies [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), amends [0007](0007-repositories-and-resource-calls.md) and [0036](0036-a-remote-view-follows-its-user.md); amended by [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md) |
| [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md) | An action is a REST route, declared in a contract module | Accepted; amends [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) and [0044](0044-the-store-calls-actions.md) |
| [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) | The sign-in is an action, and every app holds an API session | Accepted; amends [0012](0012-scram-sign-in.md), [0018](0018-failed-sign-ins-in-the-database.md), [0036](0036-a-remote-view-follows-its-user.md) and [0037](0037-a-notice-signs-out-only-who-changed.md) |

New record: copy the shape of an existing one, take the next number, and add it to this table.
