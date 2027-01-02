# api.sample

The tests' contract of the actions: a shop's orders, one action per file, with the errors and the order they share. The tests of [`framework-api`](../br.com.wdc.kt.framework.api/README.md) call it, and the test fixtures of [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md) implement it, for their own tests and for those of [`framework-rest`](../br.com.wdc.kt.framework.rest/README.md).

It is a module of its own, and is not published, because its structures' codecs are generated (`@JsonRecord`, by [`framework-api-processor`](../br.com.wdc.kt.framework.api.processor/README.md)): KSP runs on a module's common code, but has no run for its common tests. Multiplatform, with the targets of `framework-api`.

```kotlin
commonTest.dependencies {
    implementation(project(":framework-api-sample"))
}
```

## Files

```
src/commonMain/kotlin/br/com/wdc/framework/api/sample/
├── OrderStructs.kt    # The errors and the order (@JsonRecord)
├── OrderContracts.kt  # ORDER_CONTRACTS: every contract of the shop
├── PlaceOrder.kt      # One action per file, with its contract
├── OrderQuery.kt
├── OrdersQuery.kt
├── OrderForget.kt
├── CatalogQuery.kt
└── LogoQuery.kt
```
