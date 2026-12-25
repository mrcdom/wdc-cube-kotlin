# 0125. A probe's trial ends nothing, and a call counts before the release or not at all

- **Date:** 2026-12-25
- **Status:** Accepted

## Context

A review of 2026-12-25 found:

- [ADR 0120](0120-the-navigation-slot-is-taken-under-a-lock.md) made the end of a probe's trial (`UndoProbe`) count as a success for whoever waits for the navigation slot. The waiting request then took the free slot, and with more than one thread it could go before the navigation the trial was made for, which runs right after it.
- `deliver` checked that the application was not released, and then counted the call, in two steps. A `release()` between them settled nothing for that call; the call was counted after the release and settled at once, and so told the application, after its release, that every call had settled (`deliveriesSettled`).
- A change of the client's storage while a message's events run only went into the queue of the sessions to write. A change of a view in the same moment also asks for a write at once, so the user sees the action's progress.
- A line of a checkout without `productId` or `quantity`, or with `null`, was refused as "must be a whole number", which says the field's kind, not that it is missing. [ADR 0122](0122-what-a-request-must-have-is-said-alike.md) says that what a request must have is "required".
- The `productId` of the image's path was read as it came, while a number of the query is read trimmed.
- A few texts said the same case in other words than their neighbors, or said what cannot happen: a receipt line's product name, "absent when the product is gone" (a purchase's product cannot be deleted: its reference refuses it); `doesn't accept` in the criterion's refusals, beside `does not accept` everywhere else; the JSON writer's refusal of half a surrogate pair, beside the data guard's; the bridges' warning for a key of the host's storage that is not the application's, one text for two different rules; and a few descriptions of the API document.

## Decision

- **A probe's trial ends nothing.** It gives the slot back and wakes no one: whoever waits for the slot keeps waiting for the navigation that follows the trial, and goes on, or gives up, with that navigation's outcome. The navigation that follows keeps the completion the waiting request holds instead of making another. If the trial's coroutine is cancelled, so that the navigation it was made for will not run, whoever waits gives up, as for a navigation that failed. This replaces the rule of ADR 0120 that an undone trial is a success for whoever waits.
- **A call counts before the release, or not at all.** `deliver` checks the release and counts the call in one section, under the lock of the slot. `release()` sets that nothing starts and takes the calls left to settle in the same section, and settles them after it. A call asked for after the release neither counts nor settles.
- **A change of the client's storage goes at once while a message runs**, as a view's does: both mark the session to write and, while a message's events run, ask for the write at once.
- **A number a structure must have is required.** Missing or `null`, a number of a structure the API reads says `The field '<name>' of <what> is required`, in the words of `Codecs.required`. Of another kind, it still says what it must be. The checkout's line is named `a line of the checkout`.
- **The image's product number is read trimmed**, by the same rule as a number of the query: spaces around it, no-break ones included, are left out.
- **One wording for each case.** A receipt line's product name is "absent when it has none". The criterion says `does not accept`. The JSON writer refuses half a surrogate pair as `Text with half of a surrogate pair is no Unicode text`, as the data guard does. The bridges say which rule a key of the host's storage breaks: `a plain scope's key may not start with sec.: <key>`, or `the host may not write the bridge's own key: <key>`. The API document says the error's `code` is `subject.NAME`, its `params` are "the values the message speaks of, by name", the sign-in's user name is "who signs in", the sign-in's body is "the answer to the challenge", the purchase's body is "the checkout: its id and the lines to buy", and the access token is carried "until it expires".

## Consequences

- With a probe installed, a request already waiting behind a navigation that is tried first goes on after that navigation, never between its trial and itself. A request that arrives in that moment finds the slot free, as it would with no probe.
- An application released while a call starts is never told, after the release, that its calls settled.
- A client that matched the old texts reads the new ones; every refusal keeps its kind and its status.
- `NavigationSlotTest.theEndOfAProbesTrial_wakesNoOne_theNavigationThatFollowsItDoes` and `aTrialWhoseNavigationWillNotFollow_letsWhoeverWaitsGiveUp`, `DeliveryReleaseTest` (two threads at once, 3000 rounds), `ProgressFlushTest.aStorageThatChangesWhileAMessageRuns_asksForAFlushAtOnce`, `RequiredFieldsTest.aLineOfTheCheckoutMissingANumber_saysItIsRequired_andOneOfAnotherKind_whatItMustBe` and `ProductImageEndpointTest.aProductNumberWithSpacesAround_isReadAsTheNumber` cover it; each fails without its change.
