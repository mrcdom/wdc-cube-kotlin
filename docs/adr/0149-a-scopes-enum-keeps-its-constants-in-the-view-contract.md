# 0149. A scope's enum keeps its constants in the view contract

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md) (what the contract types); amended by [0151](0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md) (a term of a list's order)

## Context

A scope may hold an enum: a field (`AlertScope.severity`, an `AlertSeverity`), a structure's field, a list of one, an event's value. The scope writes an enum by its constant's name (`Scope.writeValue`, `value.name`).

The generated view contract typed every enum as a text: `severity?: string` in TypeScript, `val severity: String?` in Kotlin/JS. So each view compared texts again. The Store's alert dialog did, in both React clients: `SEVERITIES[(scope.severity ?? 'INFO') as AlertSeverity]` over a union the view wrote by hand, and `severityName == "WARNING"` over a map keyed by text. A misspelled constant was no error, and a constant added or renamed in the presentation broke neither client's build.

An event had no reader for an enum either: a scope wrote its own conversion (`FormParam.of("p.status") { … }`), with nothing said about a value that is absent or empty.

## Decision

**An enum is a type of the contract**, like a structure: one file per enum, at the path of its package, with its KDoc and each constant's. The contract meets one wherever a scope holds one: a field, a structure's field, a list's item, an event's value. Its constants keep their order, and the wire still carries their names.

- **TypeScript:** a `const` object and a type of the same name.

  ```ts
  /** How an alert reads: the views pick its icon and color from it. */
  export const AlertSeverity = {
    /** Something to know, neither good nor bad. */
    INFO: 'INFO',
    // …
    ERROR: 'ERROR',
  } as const
  export type AlertSeverity = (typeof AlertSeverity)[keyof typeof AlertSeverity]
  ```

  A view writes `AlertSeverity.ERROR` or the literal `'ERROR'`, and the compiler checks both; `Object.values(AlertSeverity)` lists the constants in order. A field is `severity?: AlertSeverity`.
- **Kotlin/JS:** an enum class with the same constants, and `of(name)` in its companion, which reads the wire's name. A field is `val severity: AlertSeverity? get() = AlertSeverity.of(scope.string("severity"))`; a list is `List<AlertSeverity?>`.
- **A name the client does not know:** the Kotlin/JS client reads it as none (`null`, or `null` in its place in a list, a `null` item too), and a view shows its default. TypeScript has no reader: the field is the value the wire carried, so the type does not cover a name added later, and a view guards it with its default (`SEVERITIES[scope.severity ?? AlertSeverity.INFO] ?? SEVERITIES.INFO`). A list is typed `E[]`, and may hold a `null` the scope wrote.
- **An event reads one with `FormParam.asEnum<E>(name)`**, by its constant's name (`framework-cube`). An absent value, `null` and `""` read as `null`: none, as an "every one" choice sends. Any other name the enum does not have does not convert: the client's mistake (`ClientInputException`).
- **The generated sender takes the enum**, or none when the event's type is nullable: `onFilter(status: Status | null)` in TypeScript, `fun onFilter(status: Status?)` in Kotlin/JS. It sends the constant's name.
- The generator reads the KDoc of an enum's constants from the sources, as it reads a property's; a nested enum's too.
- **What the generator refuses**, naming what it met: a constant that is no identifier in both clients (letters, digits and `_`), a word TypeScript or Kotlin reserves, or a member of the generated enum (`of`, `entries`, `name`, …); two outputs on one path (two nested enums of one name in one package, an enum named like a unit's file); two types of one name in one Kotlin package (an enum named `CartState` beside `CartScope`), or met in one file (two enums `Level` of two packages that one scope carries).

## Consequences

- A misspelled constant is a compile error in a view. A constant renamed or removed in the presentation breaks the views that name it once the contract is generated again (`ViewContractTest` asks for it); a Kotlin `when` over the enum with no `else` breaks for a constant added.
- A constant added in the presentation is a value the old clients do not know: the Kotlin/JS ones read it as none, and the TypeScript ones show their default only where the view guards it.
- The Store's alert dialog reads its severity as the enum in both React clients: the TypeScript view keys its table by `AlertSeverity`, and the Kotlin/JS view chooses with a `when`.
- `AlertSeverity`'s constants have KDoc now, which both clients' contract carries.
- What the wire carries does not change, so a host and a client generated before this still talk.
- `GenerateViewContract.WireType` has one more case, `EnumRef`, and `Model.enums` lists the enums: code that switches over the wire types needs the branch. `WireParam.nullable` says whether an event's value may be none.

## Alternatives considered

- **A union of the names and a separate array of them** (`type Status = 'DRAFT' | 'SENT'`, `STATUS_VALUES`). Two names per enum, kept in step by the generator; the `const` object gives both under one.
- **A TypeScript `enum`.** It emits code of its own, a number unless each constant is given its text, and a literal `'ERROR'` is not assignable to it: a view that already compares with the name would not compile.
- **The Kotlin/JS field as the text, with the enum beside it.** The view would still choose by comparing texts; the enum is what the view reads.
- **`""` as the client's mistake.** Stricter, but an HTML select's "every one" option has the value `""`, and no constant can be named `""`, so reading it as none loses nothing.
