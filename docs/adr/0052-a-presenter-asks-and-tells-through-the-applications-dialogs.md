# 0052. A presenter asks and tells through the application's dialogs, one at a time, answered in a turn of their own

- **Date:** 2026-12-21
- **Status:** Accepted. Builds on [0049](0049-the-error-a-scope-shows-is-one-field.md) and [0050](0050-a-load-runs-off-the-turn-of-the-actions.md); amends [0034](0034-the-cart-buys-at-the-total-it-shows.md) (the changed total is now an alert, not the cart's notice)

## Context

A presenter could tell the user something only in its own scope: an error field shown next to what failed ([0049](0049-the-error-a-scope-shows-is-one-field.md)), or the root's toast for an unexpected error. To ask before doing something that cannot be taken back, such as removing an item from the cart, signing out (which empties the cart) or changing a product's price, an action could only wait for an answer inside itself (`CubeApplication.await`, [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)), with a dialog of the application's own making. There was no dialog in the framework, and no way to show a notice the user must close before going on.

An earlier design of the same architecture put a confirmation and an alert in two fields of the root, each answered by a callback. It had three faults:

- a second dialog replaced the first, and the first one's callback was lost;
- leaving the screen left the dialog open, and its answer then ran on a presenter that was gone;
- nothing guarded an answer that came twice.

## Decision

**`framework-cube` has `Dialogs<M>`, `ConfirmScope<M>` and `AlertScope<M>`.**

- `ConfirmScope` has a `title` (optional), a `message`, and the actions `onYes` and `onNo`.
- `AlertScope` has a `severity` (`AlertSeverity`: `INFO`, `SUCCESS`, `WARNING`, `ERROR`), a `title` (optional), a `message`, and the action `onClose`.
- `M` is the application's message type, as in `ScopeError<M>`.
- A remote view sends event 1 for yes and 2 for no to a confirmation, and event 1 to close an alert.

**The application makes one `Dialogs`, with where its scope goes.** In the Store, that is a kept field of the root scope (`RootScope.dialog`), and the root presenter makes it: `val dialogs = Dialogs<Message>(this) { scope.dialog = it }`. A presenter asks through it, naming itself:

```kotlin
app.dialogs.confirm(this, Message.cartRemoveQuestion(product = name)) { yes -> if (yes) onRemove(productId) }
app.dialogs.alert(this, AlertSeverity.SUCCESS, Message.productPriceChanged(product = name, price = text))
```

**Asking does not wait.** The action that asks ends, and the turn of the actions goes on. The answer comes in a turn of its own, as the answer of a `Delivery` does ([0050](0050-a-load-runs-off-the-turn-of-the-actions.md)). It runs guarded as an action of the presenter that asked: a failure reaches that presenter's `onActionFailure`, and the address is republished. The dialog leaves the screen before the answer runs, so the answer may ask again.

**One dialog at a time, the others waiting** in the order they were asked for. Answering one shows the next.

**A dialog goes with the screen it was asked on.** `CubeApplication` tells `Dialogs` of each navigation it accepts, and every dialog asked before it leaves the screen and the queue unanswered: the user went somewhere else, Back included, even when the presenter that asked stays (the Home under the cart, the product screen from one product to another). It also tells `Dialogs` of each presenter it releases, by a navigation or by its own `release()`, and that presenter's dialogs go too. A dialog asked inside a navigation waits for the navigation to be accepted (`afterCommit`), so it comes after it. One asked inside a navigation that fails asks nothing, and the field is kept (`keptField`), so a failed navigation does not bring a dialog back.

**An answer counts once.** An answer to a dialog no longer on screen is ignored: a double click, or a stale view. Closing a confirmation any other way than its buttons is no. Closing an alert any other way is closing it.

**Each view technology draws them.** Compose, the native web, iOS and Android views, and the two remote clients register both scopes in their catalogs and draw `RootScope.dialog` over the screen. The title, when the presenter gives none, is the view's own text: `dialog.confirmTitle`, or `dialog.alertTitleInfo`, `…Success`, `…Warning` or `…Error`.

**The Store uses them in four places:**

- removing an item from the cart is confirmed first;
- signing out is confirmed first, because it empties the cart;
- a new price is confirmed with the old and the new price, then a success alert says it is recorded;
- a purchase refused because the prices changed is a warning alert, instead of the cart's error field. The user is to look at the new total before buying again.

## Consequences

- Nothing a presenter asks is lost without a reason: a dialog is answered, or it goes away with the screen it was asked on (a navigation accepted, or the release of its presenter).
- The question and the action it guards are two steps, and what the answer reads of the screen is the screen as it is when the answer comes. The cart asks to remove the item again, and one already gone is not removed twice. The price change keeps the product and the price it asked about, and goes on only while that product is still on screen.
- A dialog does not outlive the screen it was asked on. A notice meant for the next screen (one shown after leaving) has to be asked by that screen's presenter, or inside the navigation that leads there: one asked in an action before that action navigates is never seen. Every navigation accepted counts, also one to the same address: a remote page reloaded, a link whose signature is refused, a guard's redirect. A reload drops what was on screen.
- The scopes' fields and actions are set only by `Dialogs` (`internal set`), so no view can replace an answer and skip the guard against a second one.
- `Dialogs` is used from the turn of the actions. The application's own `release()` may drop dialogs outside it, as it releases its presenters outside it.
- A test answers the dialog on screen as the user would (`RootPresenterMock.answer(yes)`, `closeAlert()`). Flows that remove an item, sign out or change a price take one step more.

## Alternatives considered

- **A suspending `confirm(): Boolean` over `CubeApplication.await`** ([0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)), which gives the turn up while waiting and takes it back. The code reads in one line, but the action that asked stays suspended while the user thinks, holding what it read of the screen before asking, and a navigation or a release would have to cancel it in the middle. `await` stays for a wait that is part of one action's work; a question the user may never answer is a dialog.
- **A new dialog replaces the one on screen.** It is simpler, but it either loses an answer or answers for the user. A notice could leave the screen before it is read.
- **The dialogs in the Store only.** It is less public API, but every application would write the same queue, the same release rule and the same guard against a second answer.
