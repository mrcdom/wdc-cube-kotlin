# framework-cube

Engine of the **Cube MVP** pattern — state management, hierarchical navigation with Places, and presenter lifecycle.

**Platforms:** JVM, Android, iOS, JS, wasmJs

**Main dependencies:** `framework-commons`, `kotlinx-coroutines-core`

## Components

| Component | Responsibility |
|------------|-----------------|
| `CubePlace` | Navigation destination with ID, name and presenter factory |
| `CubeTreePlace` | A place in a tree (`child`), hanging from `ROOT` — the application itself, with no presenter and not a step of any path: the path of a place is the navigation that reaches it; ids grow from the top to the leaves |
| `CubeKeys` | Base of an application's keys classes, one per place: the application, the intent (a new one from the current state when none is given) and `flip()`, which navigates to the place |
| `CubePresenter` | Lifecycle: `applyParameters` → `publishParameters` → `release`; `commitComputedState` (from `PresenterBase`) once per paint cycle |
| `AbstractPresenter` | Base of every presenter (`AbstractCubePresenter` extends it): made with its scope (`AbstractCubePresenter<App, CartScope>(app, CartScope())`, typed, bound to the application in the constructor) and binds the guarded actions (`action`, `actionOf`, `actionOf2`, optionally with an event code and a `target` scope — a segment, a smaller scope the presenter keeps in a field of its own; `onEvent` for a code handled by hand). An unhandled failure goes to `CubeApplication.alertUnexpectedError`; `updateHistory()` runs after every action; the actions of an application run one at a time (`CubeApplication.runAction`) |
| `Delivery` | A call off the turn of the actions (a load from the server) whose answer comes in a turn of its own: a place's presenter makes it once, in a field, with `delivery(failed) { done }` (`AbstractCubePresenter`), and starts it as often as the screen needs (`start { call }`). The call runs where the application says (`CubeApplication.startOffTurn`, overridable; by default a coroutine of its own on `Dispatchers.Default`, cancelled by `release()`), at most `CubeApplication.MAX_DELIVERIES_RUNNING` (4) at once; the answer is applied guarded, as an action is, and only the last start's, only once the navigation that started it is accepted (`afterCommit`), and not once the presenter is released; `cancel()` makes the answers so far stale ([ADR 0050](../../../docs/adr/0050-a-load-runs-off-the-turn-of-the-actions.md)) |
| `CubeIntent` | Container of parameters (serializable) and attributes (ephemeral, such as the `ScopeSlot`s: `setScopeSlot`, `getScopeSlot`); `toString()` writes it as an address (`product?pr-id=7`) and `CubeIntent.parse(address)` reads one back |
| `ScopeSlot` | Parent-child composition: a presenter hands its scope to the parent (`setScope`), which keeps it in a field of its own scope |
| `Scope` | What a presenter shows: the values its view paints, as observed fields (`var x by field(initial)`; a change calls the scope's **updater**, installed by whatever draws it — `setUpdater`, `clearUpdater`, which takes it back only if it is still the same instance; `changed()` for a change inside an object already assigned), and its actions. The framework knows nothing of views: a nested scope in a field is the slot, and each rendering technology keeps, and releases, its own views. Writes itself as JSON field by field (`write`, `toJson`): a nested scope as `"<name>ViewId"`, a list declared with `scopes()` as `"<name>ViewIds"` (the ids come from the `viewIdOf` the caller passes), `field(initial, sent = false)` left out. `dispatch(code, formData)` runs the action bound to an event code; `onSync`/`sync` copy what a remote view typed |
| `ScopeValue` | A struct a scope field holds that writes itself as one JSON value |
| `ScopeError` | The error a scope shows: its `code` and its `message` (the application's own: a `ScopeValue`, a string) together in one field, `var error: ScopeError<M>? by field(null)`; no error is `null` (code 0 is refused). Written as `{"code": …, "message": …}` |
| `Action`, `ActionOf`, `ActionOf2` | An entry point of a presenter kept in a field of its scope, with zero, one or two values (`suspend operator fun invoke`); the view calls `scope.onX(...)` |
| `FormParam` | How an action bound with an event code reads one value from a remote view's form data (`FormParam.long/int/string(name)`) |
| `ClientInputException` | What a remote client sent cannot be taken — an event code no action is bound to (`Scope.dispatch`), a form value that does not convert (`FormParam.read`): the client's mistake, which a remote host discards with a line in its log and no alert |
| `CubeApplication` | Global state — map of active presenters (it keeps no views), `commitComputedState()` (every live presenter's, called by the rendering technology once per paint cycle), `alertUnexpectedError`, `runAction(block)` (one action at a time: an action that starts while another waits on I/O waits for it, and no thread is blocked), the `navigate()` entry point and `flip(place, intent)`, which steps through the path of a `CubeTreePlace`; the root of the tree: its `applyParameters(intent, initialization, deepest)` runs in every navigation before the first step; built with the places an address can name, it resolves an address to its place (`placeOf`, `flip(address)`) |
| `CubeNavigation` | Transactional engine — orchestrates execute → commit/rollback with support for interruptions: a navigation asked for from inside `applyParameters` is a redirect (at most ten in a row: the eleventh is an `IllegalStateException`, and the navigation rolls back), one asked for from outside waits for the one in progress. Whatever `applyParameters` throws, an `Error` included, undoes the navigation without walking the places again — the created presenters released, every scope field it changed given back its first value (`ScopeJournal`, kept by the navigation and taken over by a redirect) — and gives its slot back |

## Tests

Common tests, run on every target: `NavigationFailureTest` (a failed navigation undone from the journal, the redirect limit), `PresenterLifeTest`, `ActionTest` (the guard, one action at a time, event codes), `DeliveryTest` (a call off the turn: after the commit, only the last start, not after a release, at most four at once, failures), `ScopeTest` (observed fields, JSON), `CubeKeysTest`, `CubeIntentAddressTest` and `QueryStringParserTest` (addresses). On the JVM, from `fontes/`: `./gradlew :framework-cube:jvmTest`.

## Documentation

- [Cube Architecture — Navigation Mechanism](../../../docs/architecture-cube.md) — detailed explanation of the navigation cycle, interruptions, presenter migration, commit, rollback and framework guarantees
- [Cube + Compose Architecture](../../../docs/architecture-cube-compose.md) — integration with Compose Multiplatform: views as functions of the scope, `useScope`, the paint cycle, safeCall, slots, the view catalog
- [Overall Project Architecture](../../../docs/architecture.md) — overview of the architecture, layers, modules and patterns
