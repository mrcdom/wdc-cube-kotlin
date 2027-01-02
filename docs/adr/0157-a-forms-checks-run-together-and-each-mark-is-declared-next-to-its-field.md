# 0157. A form's checks run together, and each mark is declared next to its field

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0198](0198-what-a-presenter-keeps-for-itself-is-its-own-state.md) (`submitted` and `changed` are the presenter's own state). Added to by [0208](0208-a-forms-checks-run-even-when-a-fields-reaction-fails.md): the checks run even when the reaction fails.

## Context

A form field is one declaration of the scope ([0152](0152-a-form-field-is-one-declaration-of-the-scope.md)), and a presenter reacts to its input (`scope.onInput(scope::card) { … }`). What is wrong with a field had no place of its own: a scope shows one error ([0049](0049-the-error-a-scope-shows-is-one-field.md)), the outcome of an action. A form that checks its fields as the user types needs one mark per field, and each presenter would write the same steps: run the field's checks after each input, mark only the fields whose checks run at once until the user tries to save, mark every field on a save, know whether the form changed, and start over for a new draft. Spread over the reactions, a check that reads another field's value runs before that field's reaction, or not at all.

## Decision

**A mark is declared next to its field, and a form's checks run as one: `FormChecks`, made by the presenter.**

- **A mark** is declared beside its field with `markOf`: `var cardError: Message? by markOf(::card)`, `null` for nothing. Its type is the property's own (`markOf<M>`, inferred from the declaration), so each field's mark has its own: the application's message, a text. On the wire it is an ordinary prop under its own name, `cardError`, and the view draws it next to the field.
- **The scope checks the link as it is made**: the mark is named after its field, `<field>Error`; the property it names is a form field ([0152](0152-a-form-field-is-one-declaration-of-the-scope.md)) of the same scope, declared before the mark; and a field has one mark. A scope that breaks one is refused when it is made, with a message that names the mark and the field.
- **The generator knows a mark is its field's** (`DeclaredFields.Declared.mark`) and documents it so in the contract: in TypeScript and in Kotlin/JS the mark's text starts with "The mark of `card`", before its own KDoc. A mark has no writer: the presenter sets it.
- **A check** answers what is wrong with a value, `null` for nothing. `atOnce(field, mark, rule)` marks the field as soon as the value is wrong (a check digit that fails); `onSubmit(field, mark, rule)` only once the form was submitted (a required field left empty). A check names the field and its mark, so the compiler holds the rule's answer to the mark's type; the form takes the mark the scope declared for the field and refuses another, and a field with no declared mark. A field's mark is the first of its checks, in the order declared, that finds something wrong.
- **When they run.** `formChecks()` (`AbstractPresenter`) makes the form over the presenter's scope. Each input that changes the value of a checked field, or of one the form `tracks`, runs every check after the field's reaction, guarded and in the same turn, so a check reads what the reactions kept; and the form becomes `changed`, which `changedIn(prop)` keeps in a prop the view reads (a Save to enable). `submit()` marks every field and answers whether nothing is wrong; `valid()` answers the same and marks nothing; `check()` marks the fields from what the presenter set itself (a record loaded); `markChanged()` says something outside the fields changed; `reset()` starts a new draft, neither submitted nor changed.
- **A failed navigation gives them back.** The marks are props, and `submitted` and `changed` are values the scope holds and does not send: a navigation that fails restores them with the rest of the scope. What follows the inputs is undone when the presenter is released.

## Consequences

- A presenter declares its form's checks in one place, in order, and its save is `if (!form.submit()) return`.
- The scope's `error` stays the outcome of an action ([0049](0049-the-error-a-scope-shows-is-one-field.md)). The WDC Store has no form field (its values are its events' own, [0152](0152-a-form-field-is-one-declaration-of-the-scope.md)), and each of its errors (the sign-in refused, a quantity below one, a price that is no price) answers an action, not a field as it is typed: none moved to a mark.
- A mark the presenter sets by hand is a prop as any other: nothing checks what it holds, only which field it is the mark of.
- `FormChecksTest` shows the rules: the link a scope refuses (another name, a prop that is no form field, one declared before its field, a field of another scope, a second mark), the order of checks, at once and on submit, tracking, `changedIn`, the refusals, and what a failed navigation gives back (the marks, `submitted`, `changed` and the prop `changedIn` keeps it in).

## Alternatives considered

- **A plain prop named `<field>Error`**, linked to its field only by the name, which `FormChecks` would check when the presenter declares the checks. Nothing on the wire would differ, but a mark no check uses would never be checked, the contract could not document the mark as its field's, and a misspelled name would be found only by the presenter that declares the checks, not when the scope is made.
- **An object that holds the field and its mark** (`val card = markedField(…)`, read as `card.value` and `card.mark`). It would lose the `var` delegate, and with it the `scope::card` references that `onInput` and `FormChecks` take, and every view and presenter would read the field another way than any other prop.
- **Each reaction checks its own field.** The order of reactions decides what a check sees, and the "submitted" state is kept by hand in every presenter.
