# Browser tests

The WDC Store's web clients in a real browser (Playwright, Chromium) against a real backend: the landing page, the
remote view's TypeScript and Kotlin clients, the native web client and Compose web. The backend runs with security on
(a random JWT secret) and fresh demo data, in a work directory of its own (`build/e2e-work`); the clients are the ones
deployed in `fontes/work/deployment`, which it copies (the server serves no file reached through a link).

The CI runs them on every pull request and on `main` (`.github/workflows/build.yml`, job "Browser tests"), and once more through nginx in
front of two instances (job "Docker compose", with `E2E_PORT=8080 E2E_REUSE=1`).

```bash
cd fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.e2e
./prepare.sh                          # installs the pnpm workspace, builds the TypeScript client into its context,
                                      # deploys native, compose and remote.react.kotlin, builds the backend
pnpm exec playwright install chromium
pnpm run typecheck                    # tsc over the tests, strict; Playwright does not check types
pnpm exec playwright test             # starts the backend on port 8091 (E2E_PORT to change it) and stops it at the end
```

| Test | What it proves |
|---|---|
| `landing.spec.ts` | The root is the landing page: a card per deployed context, in order, each linking its `index.html` and showing the client's own description (`context.html`); a card opens its client; in pt-BR the page is in Portuguese. |
| `remote-typescript.spec.ts`, `remote-kotlin.spec.ts` | The remote view's journey (`remote-flow.ts`): sign in with the password ciphered on the wire after the ECDH handshake, open a product, add it to the cart, leave the cart (the host releases its views), come back through the browser's history, remove the row (answering yes to the question). |
| `native-web.spec.ts` | The native web client (presenters in the browser, REST): sign in and fill the cart. |
| `compose-web.spec.ts` | Compose web starts and draws (it paints on a canvas, so there is nothing to drive). |
| `portuguese.spec.ts` | The native web client and both remote clients in pt-BR: the texts come from the Portuguese catalog, also those the host sends. |
| `remote-price.spec.ts` | Changing a price is for the roles that may (`ProductPriceUpdate`), in both remote clients: the admin is offered the editor and changes a price (asked first: no keeps it, yes changes it and an alert says so; a text that is not a number is refused on the screen, without asking), and the price is put back; a customer is not offered it. |
| `remote-toast.spec.ts` | An unexpected error on the host is a toast over the screen, translated, in both remote clients, in en-US and pt-BR; the same error twice is two toasts (the test plays the host for the root's message and count); what a client gets wrong raises no alert, and the session goes on (the user signs out, answering yes to the question). |
| `remote-history.spec.ts` | The Home's purchase history in both remote clients: the panel draws before it knows its page size, measures itself and loads the first page, each purchase with its day (MM/DD/YYYY). |

`signIn` signs in as the demo customer (`USER`) unless it is given another user (`ADMIN`, the demo administrator). Every login also checks that the fields say what they are (`autocomplete="username"`, a `password` field with
`autocomplete="current-password"`), and every test fails on a script error in the page. `answerDialog` answers the confirmation or closes the alert on screen (the root's dialog) that says a given text, and waits for it to leave.

The tests run one at a time: they share one backend and its demo users. Outside the CI, a server already answering on
the port is used as it is, instead of a new one being started (`E2E_REUSE=1` does the same in the CI): stop a backend
left on port 8091, or the tests run against its data.
