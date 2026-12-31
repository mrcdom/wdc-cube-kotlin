# 0035. A login is one user's, however it is typed

- **Date:** 2026-12-01
- **Status:** Accepted (amends [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md)); what one of its consequences left to do — the remote views — is done by [0036](0036-a-remote-view-follows-its-user.md); amended by [0047](0047-the-repositories-are-not-served-over-http.md): the user repository ends the sessions on a new password, whoever writes it; amended by [0081](0081-the-stores-screens-and-schema-take-clearer-names.md): the login key's unique constraint is `UK_USER_LOGIN`; amended by [0179](0179-the-jwt-secrets-rule-is-the-sign-ins.md): the secret's rule is the framework sign-in's, which `AuthSettings` applies

## Context

Nothing made a login one user's. Two users could have the same login, and only one of them could ever sign in; `Admin` and `admin` were two accounts that shared one count of failed sign-ins; and a sign-in looked the user up by the name exactly as typed, while the count of failures and the made-up salt of an unknown user had each its own idea of what the same name is — [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md) aligned the salt with the lookup, exact as it was.

Around the same account: changing a password ended no session, so whoever held a session of a compromised account kept it after the password was reset; and the backend started with any secret that was not blank, though the keys of the tokens, of the mesh and of the remote sessions all come from it.

This closes the two things [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md)'s last consequence left for a decision — a login that is not unique nor compared without regard to case, and a password change that ends no session — and returns the made-up salt to the trimmed, lower-case name 0031 moved it away from, now that the lookup uses it too.

## Decision

- **One definition of what the same login is: `LoginKey.of`** — the login without the white space around it, in lower case, computed by the application (the two databases do not agree on what lower case is). The login is kept as written (`EN_USER.USERNAME`, what the screens and the sessions carry), and beside it its key (`EN_USER.USERNAME_KEY`), which the database keeps unique (`UQ_USER_USERNAME_KEY`) and the user repository writes with every login it writes.
- **A sign-in looks the user up by the key** — through the authentication service (`UserRepositoryImpl.findByLogin`) and where the presenters check the password themselves (`UserCriteria.withLogin`). The challenge's nonce, the count of failed sign-ins and the made-up salt of an unknown user use the same key: the salt is still derived from the name exactly as the user is looked up by. A filter by `userName` in the repository contract stays what it was: the login as written, compared exactly.
- **A second user with a login of the same key is refused** as a value already taken (400). The migration that adds the key (`Migration_0012_UniqueLoginKey`) stops before changing anything on a database that already holds two such logins, and names them (it checks once more before adding the constraint, for a user written meanwhile): which account keeps the login is not for a migration to choose.
- **Changing a password through the API ends the user's sessions**, as a change of roles or login does; and a sign-in proved with a password that changed while its session was being made makes no session. With security on, only an ADMIN changes a password through the API.
- **The backend does not start with a weak secret** (`JwtSecretRule`): `security.jwt.secret` has at least 32 bytes and is not the example file's text — also with `security.insecure = true`, when one is given.
- **A product's name is compared as written on both databases**: the H2 column lost its case-insensitive type (`Migration_0013_ProductNameCaseSensitive`); leaving case aside is asked for, with the operators that exist for it.

## Consequences

- `Admin `, `ADMIN` and `admin` sign in as the same user, and no one registers one beside another.
- A backend of the version before cannot insert users into a migrated database (the key is required).
- A login whose key is longer than 100 characters is refused where it would be written: that much of it is kept by a challenge.
- The rule for the secret measures its length, not how random it is.
- A user signed in to a remote view (presenters on the server) is not signed out by a change of their password, roles or login while that page stays open: the page holds no token for the server to refuse — the user is the remote session's. Ending those with the user's sessions is left to do.
- Text is still ordered as each database orders it: by character code on H2, by the database's collation on PostgreSQL.
