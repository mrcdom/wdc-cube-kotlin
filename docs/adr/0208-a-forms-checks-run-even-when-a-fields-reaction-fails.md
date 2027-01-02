# 0208. A form's checks run even when a field's reaction fails

- **Date:** 2027-01-02
- **Status:** Accepted; adds to [0157](0157-a-forms-checks-run-together-and-each-mark-is-declared-next-to-its-field.md).

## Context

An input to a form field keeps the value, then runs the presenter's reaction (`onInput`), then the form's checks (`FormChecks`). [0157](0157-a-forms-checks-run-together-and-each-mark-is-declared-next-to-its-field.md) says each is guarded, but not what a reaction that fails does to the checks.

## Decision

**The checks run.** The reaction and the checks each have a guard of their own. A reaction that fails with an exception is told to the presenter (`onActionFailure`, by default the application's `alertUnexpectedError`), and the checks then run over the value the field holds.

## Consequences

- The marks always speak of the value on the screen: a field corrected by the user loses its mark even when the reaction fails.
- A check may read something the failed reaction did not finish. It reads the scope as it is, as it does after a `submit()`.
- An `Error` and a cancellation pass the guard, and the checks do not run; nor do they once the reaction left the screen, its presenter released.
- `FormChecksTest` shows it.

## Alternatives considered

- **One guard for both, so that a failure stops everything:** the mark of the old value would stay beside the new one until the next input.
