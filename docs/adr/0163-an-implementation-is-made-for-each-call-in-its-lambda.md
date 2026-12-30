# 0163. An implementation with steps is made for each call, in its lambda

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

An action's implementation is a lambda, `ApiImpl<P, A, B> = suspend ApiContext<P>.(action: A) -> B`, registered with `ApiRegistry.register(contract) { action -> … }`. The registry keeps the lambda; the invoker runs it once per call, with that call's context, inside the call's transaction for a write (`ApiInvoker`, unless the write opens its own, `ownTransactions`).

A lambda of a few lines reads the context where it needs it. A longer one split its steps into functions of the subject's `object` (`PurchaseApiImpls.page(userId, action)`, `receipt(userId, purchaseId)`, `create(userId, checkout)`), and what belongs to the call, the caller's id first, went from step to step as a parameter, with each repository read again from its holder.

## Decision

- **An implementation whose steps share what belongs to the call makes an object for the call, in its lambda**, which keeps the context, or what it makes of it, in its fields: the caller, the repositories it reaches (read from their holders on first use, so a request refused by its checks reads none), what it made of the request. Its steps are its own functions, which read the fields instead of taking them as parameters:

  ```kotlin
  register(ReceiptQuery) { action -> ReceiptQueryCall(this).run(action) }

  private class ReceiptQueryCall(context: ApiContext<StoreCaller>) {
      private val userId = context.requireCaller().userId
      private val purchases by lazy { PurchaseRepository.BEAN.get() }

      suspend fun run(action: ReceiptQuery): Receipt { … }
  }
  ```

- **The registration stays the lambda**: no type for an implementation made per call, no factory in the registry. The lambda already runs once per call, so making the object is the lambda's one line, and `ownTransactions` stays where it is, a parameter of `register`.
- **The object is made where the lambda runs**: a write's inside the call's transaction, so its constructor may read, and with the context the invoker made for that call, the caller, the language and time zone, the clock and the progress sink of that call. Nothing of the registry or the invoker keeps it: it goes with the call.
- **A short implementation stays the lambda.** The WDC Store's purchase actions are made per call (`PurchasesPageQueryCall`, `ReceiptQueryCall`, `PurchaseCreateCall`, private classes of `PurchaseApiImpls.kt`); the product actions and the key of the session, each a few lines that read the context where they need it, stay lambdas.

## Consequences

- A long implementation splits into named steps over its fields, and the steps lose the parameters they only handed on.
- One object more for each call of those actions, which the call's work dwarfs.
- `framework-api-server` keeps its API; `PerCallImplementationTest` holds the rule: each call has its own object, made with that call's caller, language, day and sink, inside a write's transaction (outside any, for a write with `ownTransactions`), and collected after the call.

## Alternatives considered

- **A type for the implementation of one call and a factory in the registry** (`register(contract, ::XxxCall)`, the object answering `run(action)`): a second way to register, with the transaction's mark to keep on both, for what the lambda already does in one line.
- **Every implementation made per call**: a class for a lambda of three lines, with nothing to share between steps.
