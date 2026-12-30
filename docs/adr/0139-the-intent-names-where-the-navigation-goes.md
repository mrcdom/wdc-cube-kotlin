# 0139. The intent names where the navigation goes

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

A navigation walks the path from the root down to its target and hands every presenter on the way the same intent. Until now it set the intent's place to each step in turn. So a guard above several places read its own place there, never the one the user asked for. It could not hand the refused address to the sign-in, which would take the user there after signing in. Each presenter already knows its own place: it is the place its keys name. A test application worked around it with an attribute that noted the target before the navigation started.

## Decision

**During a navigation, the intent's place is the navigation's target, for every step.**

1. The navigation sets the intent's place to its target, the last of its steps, once, when it starts, and leaves it there. So during the navigation, `intent.toString()` is the address the navigation goes to, as `app.flip(address)` takes it.
2. `intent.goesThrough(place)` says whether the place is the intent's place or one above it. A place appears in a path once, so a guard over several places asks for the one it guards, and a shell asks for the section a screen belongs to.
3. A redirect is a navigation of its own, and its intent names where the redirect goes. Keys built from the intent in transit share it, so the redirect sets that same intent's place to its own target. A guard reads the address before it redirects, so what it hands on is the address it refuses.
4. After the navigation, the intent names the last target set, a redirect's included, even when a presenter stopped it early. Nothing reads it to learn where the navigation stopped: the application records that as its last place, and the address it publishes is built from there.
5. A presenter's own place comes from its keys, never from the intent. So `intent.showScope(slot, scope, place)` takes the place it names when no slot was offered, and the keys pass theirs; its default, the intent's place, is gone, since it now named the target.

```kotlin
// the guard's applyParameters
if (!signedIn) {
    LoginKeys(app, intent).apply { next = intent.toString() }.flip()
    return false
}
```

Reading the intent's place and address takes no parameter name, so it needs no keys class.

## Consequences

- A guard hands the sign-in the address it refused, with the place and the parameters, and the sign-in goes there later with `app.flip(next)`.
- A shell can tell which of its sections the navigation goes to with `goesThrough`.
- A presenter that read `intent.place` to learn its own place now reads the target. No Store presenter did. In the framework, only the default of `showScope` did, and it is gone: a call that left the place out no longer compiles. The test application's attribute is gone too.
- A redirect over the intent in transit takes its parameters along: the sign-in's address carries the refused address's parameters beside `next`. Over an intent made from keys without one in transit, the address is `newIntent()`'s, where every live presenter publishes its parameters, so it may carry those of screens off the target's path. It still goes to the target.
- `goesThrough` needs a place of the tree, as a navigation, keys or `newIntent()` set it. The place `CubeIntent.parse` makes only carries a name, and goes through nothing but itself.
- `NavigationTargetTest` covers the step above the target, the refused address and its later use, the guard's own place, a redirect over a new intent and over the one in transit, and `goesThrough`.
