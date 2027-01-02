# 0203. The way back of a failed navigation gives up no load

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md)

## Context

When a navigation fails, the presenters and the children it made are released before the fields come back. What a `release()` asks with `afterCommit` runs at once by then, so that a timer it started is stopped. A `Delivery` followed the same rule: a presenter made by the failed navigation that, in its `release()`, cancelled or started a load of a presenter that stays gave up the load on its way. The screen came back still "loading", with nothing left to end the wait.

An `UndoProbe` undoes every navigation once, so under a probe this happened in navigations that were then accepted.

## Decision

**On the way back of a failed navigation, while what it made is released and the fields come back, a start or a cancel of a `Delivery` does nothing.** The deliveries of the presenters that stay are as they were before the navigation, and those of the presenters that leave answer to nobody already.

`afterCommit` keeps running at once there: what it stops is outside the fields, and its presenter is leaving.

## Consequences

- A failed navigation leaves every delivery as it was, whatever its presenters ask in their `release()`. What a `release()` leaves for later, in a coroutine of its own, still counts when it comes.
- The application knows that a navigation is going back, not who asks: a start or a cancel asked from another thread at that moment is lost too. It takes a navigation that runs outside an action, which holds no turn, or a load started or cancelled outside one. The moment is kept short: it ends before the address is published.
- The test is `DeliveryTest.whatAFailedNavigationMade_givesUpNoLoad_norStartsOne_asItLeaves`.
