# 0181. A prop is named by its property, once

- **Date:** 2026-12-31
- **Status:** Accepted; amended by [0198](0198-what-a-presenter-keeps-for-itself-is-its-own-state.md) (a form's own state is the presenter's)

## Context

A scope's field is declared as a delegated property: `var title: String by prop("")`. The delegate's provider is given the property as it is declared, so every field already knows its name, the property's, with no text to repeat and no reading of the class. The messages about a field name it (`CartScope.rows`), and the remote host writes a scope from its list of fields, each by its name.

One case was left: a name given twice. Kotlin lets a subclass override an open delegated property with a delegate of its own, `override var title by prop("again")`. Both delegates register a field named `title`, and the scope would send two values under one name, the second one shadowing the first in the client.

## Decision

- **A scope refuses a name a field of it has already**, when it is made: `RetitledScope.title is declared twice: each prop goes to the client by its own name` (`IllegalArgumentException`). Every way of declaring a field (`prop`, `keptProp`, `scopes`, `downloadProp`, `field`, `liveField`, `markOf`) registers it through the same check.
- **A state no view sees has no name to give twice.** The states a form's checks keep (`FormChecks`'s submitted and changed) go to no client and are left out of the check.
- **The name stays the property's**, given by the delegate. It is not written as a text in the declaration, so it cannot differ from the property's.

## Consequences

- A scope that overrides a declared field fails when it is first made, in any test that makes it, instead of sending one value too many.
- A field is overridden by overriding what it computes, not by declaring it again.
- `PropNameTest` (`framework-cube`, common) shows each prop named by its property, a mark by its field, the name given twice refused, and a form's own state left out.
