# 0042. What a failed navigation cannot undo waits for its commit

- **Date:** 2026-12-04
- **Status:** Accepted (amends [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) and [0004](0004-actions-are-guarded-scope-fields.md)); amended by [0072](0072-the-root-of-the-place-tree-is-a-presenter.md): the root is a presenter, so a failed first navigation releases it, and the next one makes another; the navigation no longer keeps whether the application had had its first `applyParameters`; the delegate is now `prop`/`keptProp` ([0085](0085-one-name-for-each-public-concept-in-both-frameworks.md))

## Context

[0040](0040-a-failed-navigation-is-undone-not-walked-back.md) undoes a failed navigation from a journal of the scope fields, under a contract: whatever a navigation changes outside the fields is not undone.

The Java port tested that contract with a TodoMVC built to break it, as an application would be written from the documentation:
- several lists on one presenter, each with a load that does not hold the navigation;
- a ticking clock and countdowns on the rows;
- typing mirrored with no repaint;
- a delete that waits for an "Are you sure?" dialog;
- pushes from other users, an expiring session, and notices.

Seven of its sixteen scenarios failed, and six of those failures were silent. The same causes are in this port:

- **A timer the navigation stops stays stopped once its fields come back.** Clocks and countdowns freeze.
- **What the user types during a navigation is taken back.** The journal records any write made while a navigation runs, whoever makes it. In the Store, every login view writes outside an action: Compose at each key, and the native views (web, Android, iOS) right before `onEnter`. [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) listed these as writes that "can still fall in a navigation and be undone".
- **A notice emitted during the navigation is undone with it.**
- **A list changed in place stays changed after the undo.** Nothing says so.
- **An action that waits for the user holds the turn of every other one.** The click that answers needs that turn, so the two wait for each other forever.

The Java findings are in the Java repository (`.claude/docs/resposta-desafio-todomvc.md` and its ADR 0039). Here, the same TodoMVC runs against this port's framework, in the tests of `framework-cube` (`todomvc`).

## Decision

**What a failed navigation cannot undo does not happen before its commit, and the journal takes back only what the navigation still holds.**

- **Effects wait for the commit.**
  - `CubeApplication.afterCommit(effect)` runs the effect once the navigation in progress is accepted: after the presenters left out are released and the history is written, and before the slot is given back, so a navigation waiting for it starts only after the effects. With no navigation running, it runs at once.
  - A navigation that fails never runs it.
  - A redirect inherits the effects, as it inherits the journal.
  - A release on the way back of a failed navigation runs its effects at once.
  - The navigation is accepted by then, so nothing an effect sets is undone, and an effect an effect asks for runs at once. (Given back first, a waiting navigation could start on another thread before the effects and take their writes into its own journal. The Java port gave it back first until its ADR 0057; it gives it back last now, as here: it was never a matter of platform.) A failure of one does not stop the others. The first failure reaches the caller of the navigation with the composition kept, as a failure of the history does.
  - Starting or stopping a timer, a subscription or a load goes through `afterCommit`.
- **The journal takes back only what the navigation still holds.**
  - Each entry keeps the first value and the last one written.
  - A field that no longer holds the last value written keeps what it has. Someone wrote it since with `Scope.setSilently(scope::field, value)`, which writes with no repaint and outside the journal.
  - That is how a view writes back what the user types. The Store's local login views now do it (Compose, native web, Android, iOS); the remote one applies what the client typed as an action, before its events, so it never falls in a navigation.
  - It is refused on a field that holds scopes: the views follow those only through a repaint.
- **Kept fields.**
  - `by keptField(initial)` declares a field a failed navigation leaves as it was set: it holds what is said to the user, not the composition.
  - The Store's toast is kept: `RootScope.errorMessage` and `errorSeq` ([0041](0041-an-unexpected-error-is-a-counted-toast.md)).
- **A field keeps a list, a set or a map as a copy that cannot be changed.**
  - The copy is the framework's own read-only implementation. On the JVM, a cast to `MutableList` fails, and a change through the Java interface throws `UnsupportedOperationException`.
  - The collection it was copied from can change without reaching the field.
  - Both show on the normal path, not only when a navigation fails.
- **An action can wait for the user.**
  - `CubeApplication.await(answer: Deferred<T>)`, inside an action, gives up the turn (`actionMutex.unlock()`), waits for the answer another action gives, and then waits for its turn again behind the ones that arrived meanwhile. The relock cannot be cancelled: the action that held the lock gives it back.
  - Only the action's own coroutine may call it (the one `runAction` runs it in), directly in its body. A coroutine the action started (`launch`, `async`, also `coroutineScope` or `withContext`) is refused, since it does not hold the turn, and so is a second `await` while one waits. While the action waits, a coroutine it started takes turns like any other action.
  - It is refused outside an action of the application and inside a navigation, which is one step.
- **The actions take turns in the order they arrive.** `runAction` already used a kotlinx `Mutex`, which is fair. Its KDoc now says so, and a test holds it.
- **An undo probe, for tests (JVM).**
  - `UndoProbe.install(app)` tries each navigation that starts with no other one running before it runs: the trial fails at its last moment and is undone. A redirect, and a request that waits for a navigation in progress, are not tried.
  - It pictures the state the live presenters hold before and after: their fields, the scopes and their fields, collections, and objects of the application's own classes, field by field, by reflection. The `CubeApplication` itself, another presenter, threads, atomics, locks and library classes are compared by identity.
  - It is public API in the JVM artifact (`jvmMain`), with an internal hook in `CubeApplication`; it is meant for tests only.
  - It reports what did not come back, so any test that navigates exercises the way back with no failure injected.

**Not taken from the Java port: refusing a field changed on another thread while a navigation runs.**
- The Java version compares threads.
- Here a presenter's coroutine resumes on whichever thread its dispatcher gives, so thread identity says nothing about who writes.
- A field's setter is not `suspend`, so it cannot read the coroutine context either: the mark of the action in progress is out of its reach (the same reason the journal is reached through the scope's application, in [0040](0040-a-failed-navigation-is-undone-not-walked-back.md)).
- A write from outside an action, other than `setSilently`, still goes to the journal of a navigation in progress and is undone with it.
- The way in for anything that is not a view writing back what the user typed is an action (`runAction`, the Store's `launchAction`).

## Consequences

- The framework's tests cover each mechanism (`AfterCommitTest`; `UndoProbeTest` on the JVM), and the TodoMVC runs its scenarios against them.
- **A first navigation that fails leaves the next one as the first.** The application's own `applyParameters` had its `initialization` spent by a navigation that failed, so the Store's root, on the next one, did not restore the session. The way back now gives back whether the application had had its first `applyParameters`. The undo probe's trial relies on it too.
- The cart's message timer is swapped through `afterCommit`: a cart opened with the quantity limited, in a navigation that fails, no longer cancels the timer of the message from before.
- What remains a rule, and how a developer finds it broken:
  - **A private field a reused presenter changes in `applyParameters`** is not undone ([0040](0040-a-failed-navigation-is-undone-not-walked-back.md)). The undo probe reports it.
  - **A value changed in place inside a field** (a field of a nested object, not a collection) is not undone. Replace it. The undo probe reports it.
  - **A timer or subscription a navigation stops or replaces outside `afterCommit`** shows in the presenter's fields, and the undo probe reports it. A timer whose handle no presenter keeps escapes it.
  - **The token of a load is in a field, and its values come from a counter that is never brought back.** Otherwise a token counted up from the field is handed out twice after an undo.
  - **An awaiting action rereads what it depends on when it resumes.** The page it asked from may be gone. A presenter released while an answer is pending gives the answer that cancels.
  - **A write from outside an action during a navigation is undone with it** (see above).
- The undo probe runs each navigation twice: what a navigation does outside the scopes (a call to a server) happens twice. It is for tests, with services that allow that.
- The frozen copy costs a copy of each collection assigned to a field (a map's entries are copied too), `setSilently` included.
- **A field declared with a mutable or concrete collection type** (`MutableList`, `ArrayList`, `HashMap`, `TreeSet`) still compiles, but fails at run time: the value it holds is the framework's read-only copy, so a change through it throws and a read as the concrete type is a `ClassCastException`. Declare such fields as `List`, `Set` or `Map`. None in the Store or the framework's tests.
- **The undo probe ends each trial as a failed navigation**: a request from outside that started waiting during the trial gives up, as it would after a real failure. In the Store every navigation is an action, so none waits meanwhile.
- **An `afterCommit` asked from a coroutine that is not the navigation's** while one runs is attached to it, and dropped if it fails, like a field written from outside an action.
- **The journal compares by equality**: a value the user typed equal to the navigation's last write is undone with it, and a navigation that writes the field again after a silent write takes it over.

## Alternatives considered

- **Rollback by reconstruction**, reapplying the source address: the way back of [0029](0029-a-failed-navigation-ends-before-what-follows-it.md), replaced by [0040](0040-a-failed-navigation-is-undone-not-walked-back.md). The Java port ran it against the same scenarios.
  - It runs again the rules that depend on data.
  - It costs another load at each failure.
  - It loses what the user typed.
- **Compensations registered by the presenter** (`onRollback { restartTimer() }`). They run code on the way back, which is what [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) removed, and a compensation that fails leaves half of the way back done.
- **Refusing writes from outside the action in progress**: see above. It is not reachable from a non-`suspend` setter.
- **A platform read-only copy** (`Collections.unmodifiableList` on the JVM, through `expect`/`actual`). The framework's own read-only classes do the same in common code, and also make the Kotlin cast to a mutable type fail on the JVM.
