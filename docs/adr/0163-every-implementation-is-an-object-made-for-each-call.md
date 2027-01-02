# 0163. Every implementation is an object made for each call

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0048](0048-an-action-for-some-roles-declares-and-checks-them.md) (where the role is checked) [0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md) (what an implementation is), and [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md), [0066](0066-the-runner-renews-the-session.md), [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-says-which.md) and [0133](0133-the-client-tells-its-language-and-time-zone.md) (the wire call's name); amended by [0173](0173-one-authenticator-in-the-registry-and-the-session-in-the-transport.md): `ApiContext` has no type parameter and carries the framework's user (`requireUser()`, `requireRole(roles)`), so the factory is `(ApiContext) -> ApiCall<A, B>`; amended by [0182](0182-a-refusal-opens-no-transaction-and-a-test-shows-it.md): a test shows that a refusal opens no transaction

## Context

An action's implementation was a lambda, `suspend ApiContext<P>.(action: A) -> B`, registered with `ApiRegistry.register(contract) { action -> … }`. The registry kept the lambda; the invoker ran it once per call, with that call's context, inside the call's transaction for a write (`ApiInvoker`, unless the write opens its own, `ownTransactions`).

A lambda of a few lines read the context where it needed it. A longer one split its steps into functions of the subject's `object` (`PurchaseApiImpls.page(userId, action)`, `receipt(userId, purchaseId)`, `create(userId, checkout)`), and what belongs to the call, the caller's id first, went from step to step as a parameter, with each repository read again from its holder. Making an object for the call inside the lambda fixed the long ones, but left two ways to write an implementation, and a developer would have to choose between them for every action.

## Decision

- **Every implementation is a class made for each call**, which implements `ApiCall<A, B>` (`suspend fun run(action: A): B`, in `framework-api-server`). Its constructor takes the call's `ApiContext` and keeps what it needs of it in final fields — the caller, the repositories it reaches (read from their holders on first use, so a request refused by its checks reads none), the language or the day when it uses them —; its steps are its own functions, which read the fields instead of taking them as parameters. There is no other way to register an implementation: the lambda `register` is gone.
- **It is registered by its factory**, `register(contract, factory)`, where the factory is `(ApiContext<P>) -> ApiCall<A, B>` (`ApiCallFactory`): the constructor itself, `register(ReceiptQuery, ::ReceiptQueryImpl)`, or a lambda that hands the constructor what the registration holds, `register(SignIn, { SignInImpl(it, addressLimit) }, ownTransactions = true)`:

  ```kotlin
  register(ReceiptQuery, ::ReceiptQueryImpl)

  private class ReceiptQueryImpl(context: ApiContext<StoreCaller>) : ApiCall<ReceiptQuery, Receipt> {
      private val userId = context.requireCaller().userId
      private val purchases by lazy { PurchaseRepository.BEAN.get() }

      override suspend fun run(action: ReceiptQuery): Receipt { … }
  }
  ```

- **The object is made before the call's transaction, and `run` runs in it.** The invoker makes it with the context it made for that call — the caller, the language and time zone, the clock and the progress sink of that call —, then opens a write's transaction (unless the write opens its own) and runs `run` there. The constructor keeps what it makes of the context and reads nothing: a Kotlin constructor cannot suspend, and every read of a repository does. A constructor that refuses the call — no caller, a role the caller lacks (`requireRole` in an `init` block) — refuses it before any transaction opens, with the same error the invoker answers for any failure of an implementation. Nothing of the registry or the invoker keeps the object: the registry holds the factory, and the invoker holds the object only while `invoke` runs.
- **A write that opens its own transactions says so at its registration** (`ownTransactions = true`, a parameter of `register`), not on its class: it is a fact of the action, the same for every call, which the invoker reads from the registry without the object.
- **The per-call type is `ApiCall`, and the call as it goes over the wire is `ActionCall`**: one name for each concept. `ApiCall` is what the server does for one call, beside `ApiContext`, `ApiRegistry` and `ApiInvoker`; the wire call, which `ActionTransport.send` takes in `framework-api`, was `ApiCall` too and is now `ActionCall`, beside `ActionTransport` and `ActionRunner`, so the two no longer share a name, and code that uses both (a test of the REST routes does) needs no alias. An implementation class is named after its action, `XxxImpl`; in an application it is a private class of its subject's `XxxApiImpls` object, beside the helpers it shares.
- In the WDC Store every action is one: the products' (`ProductListQueryImpl`, `ProductQueryImpl`, `ProductPriceUpdateImpl`, `ProductImageUpdateImpl`, `ProductPricesQueryImpl`), the purchases' (`PurchasesPageQueryImpl`, `ReceiptQueryImpl`, `PurchaseCreateImpl`) and the key of the session (`IntentKeyQueryImpl`); so are the framework's session actions (`SessionApiImpls`, in `framework-auth`).

## Consequences

- One way to write an implementation, whatever its length: a long one splits into named steps over its fields, and the steps lose the parameters they only handed on; a short one is a class with one function.
- One object more for each call, which the call's work dwarfs.
- The framework's own tests follow it as an application would: the shop of their tests has an implementation class per action, each in a file of its own, over an in-memory store of orders (`OrderStore`), put together in a fixture that composes them (`Shop`, which over REST also notes the context of a call); a failure the invoker must translate comes from a stub registered in place of the real implementation (`Failing`), or from the store out of reach.
- An action for some roles checks them as its object is made, before any read and before any transaction.
- `framework-api-server`'s API changes: `ApiCall<A, B>`, the interface, is new, and so is `ApiCallFactory<P, A, B>`, which takes the place of the lambda's type alias, `ApiImpl<P, A, B>`; `register` takes the factory before `ownTransactions`; and `framework-api`'s wire call, `ApiCall`, is `ActionCall` now. `PerCallImplementationTest` holds the rule: each call has its own object, made with that call's caller, language, day and sink, outside any transaction, and run inside a write's (outside any, for a write with `ownTransactions`); a constructor that refuses the call opens no transaction; and nothing the invoker reaches through its instance fields, arrays and collections, its registry and factories included, holds a call's object after the call.

## Alternatives considered

- **A lambda for a short implementation, a class for a long one**, the class made in the lambda (`register(ReceiptQuery) { action -> ReceiptQueryCall(this).run(action) }`), as this record first decided: two models, and a developer has to judge for each action which one it is, and move it from one to the other as it grows.
- **Plain lambdas only**: the steps of a long implementation take what belongs to the call as parameters, and each reads the repositories again.
- **The object made inside the write's transaction**, so its constructor could read: a constructor cannot suspend, so it could not read a repository anyway, and a call its constructor refuses would open a transaction for nothing.
- **`ApiImpl` for the per-call type**, the wire call keeping `ApiCall`: the object is one call of an action, and its type's name should say so; `Impl` stays the suffix of the classes (`XxxImpl`) and of the subjects' objects (`XxxApiImpls`).
- **Two `ApiCall` types, in `framework-api` and `framework-api-server`**: one name for two concepts, and an alias wherever code uses both.
- **`ownTransactions` on the class** (a property of `ApiCall`): a property of each object for what is a fact of the action, which the registry could not know without making an object for a call.
