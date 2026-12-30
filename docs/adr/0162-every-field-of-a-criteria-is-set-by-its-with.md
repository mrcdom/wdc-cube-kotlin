# 0162. Every field of a criteria is set by its `withXxx`

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

A criteria declared fluently mixed two shapes. A value went by the field's shortcut, `withUserId(userId)`; any other condition went through the field itself, which answers the criteria, so a chain went down to a criterion and back up, or left the chain for an `also`:

```kotlin
ProductCriteria().withProjection(projection).productId.isIn(ids)
byIdAsc().also { it.price.or().lt(16.0); it.price.gt(45.30); it.name.startingWith("ital") }
```

Where one condition ended was not on the page, and some fields were set by a `withXxx` and others not. Two conditions on one field were already two requests of its criterion, joined with `AND` (`or()` makes it `OR`, within the field); what was missing was a way to write each of them as a call of the criteria.

## Decision

- **Each field of a criteria has a `withXxx(condition)`** beside its value's shortcut, `withXxx(value)`. It hands the field's criterion to the lambda and answers the criteria; its body is one line:

  ```kotlin
  fun withBuyDate(condition: (ComparableCriterion<PurchaseCriteria, Instant>) -> Unit): PurchaseCriteria =
      apply { condition(buyDate) }
  ```

- **A fluent declaration sets every field by its `withXxx`**, one condition a call. Two conditions on one field are two calls, and they hold together with `AND`, as two requests on the criterion always did; `or()` in one of them marks the whole field as disjunctive:

  ```kotlin
  PurchaseCriteria()
      .withUserId(userId)
      .withBuyDate { it.ge(start) }
      .withBuyDate { it.lt(end) }
      .withProductId { it.isIn(productIds) }
  ```

  A test with no value may be a reference: `withRoles(TextCriterion<UserCriteria>::isNull)`.
- **The lambda takes the criterion as its parameter, not as its receiver.** As a receiver, the criterion's own members would shadow the properties of the class that builds the criteria: `Criterion.name`, the field's name, is one, so `withName { eq(name) }` in a presenter or an implementation with a `name` would compare the field with the text `"name"`, and compile.
- **The fields stay public**: the repositories translate them (`CriterionTranslator.translate(t.NAME, criteria.name)`), `Criteria.without` copies their requests, and an operation on a criteria already made, `criteria.productId.clear()`, goes through the field.
- **`or()` and `and()` answer the criterion's own class**, so a condition goes on with its operators: `withName { it.or().matchingWords(text) }`. `ComparableCriterion` and `TextCriterion` already override both; an application's subclass of `Criterion` does the same.
- **The framework adds no helper.** The body is Kotlin's `apply`, and `Criteria` gets the convention in its KDoc. The WDC Store's four criteria have a `withXxx(condition)` for every field (`UserCriteria.loginKey` by `withLoginKey`, beside `withLogin(value)`, which makes the key of a login), and the Store's code and tests declare their criteria so. The framework's own tests of a criterion and of its translation keep reaching the field where the field is what they test.

## Consequences

- A declaration reads as a list of fields, one condition a line, and every field is set the same way.
- A criteria class grows by one method of two lines per field.
- `withXxx(null)` is the value's overload, with no cast: a function type that is not nullable takes no `null`.
- The query is the same: two calls are two predicates of one criterion, and `CriterionTranslator` joins a field's predicates with `AND` (or `OR` after `or()`) on H2 and on PostgreSQL alike; each value goes through the `DataGuard` as any bound value does; the projection check reads the projection only, not the conditions.

## Alternatives considered

- **A receiver lambda**, `withName { startingWith(text) }`: shorter, and it takes the criterion's members first, `name` among them, over the builder's.
- **A helper on `Criteria`**, `Criteria.with(this, buyDate, condition)`: one more name for what `apply { condition(buyDate) }` already says.
