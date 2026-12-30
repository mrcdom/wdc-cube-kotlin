# 0145. The parameters of an address come in the order of the path

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

An address is rebuilt by asking each presenter alive to write what it shows (`CubeApplication.publishParameters`, which `newIntent()` calls). The presenters were asked in the order of the map that keeps them, keyed by their places' ids; the map promises no order. On JS, WasmJS and iOS it keeps the order of insertion, and a navigation fills it along the path, so the order was already the path's; on the JVM and Android it is a hash map, and the same screen could get its parameters in an order that depended on how many places the application declares and on the order their places were created. The step back over the history (ADR 0144) and a test of an address compare addresses as text, so the same screen could look like two addresses.

## Decision

`publishParameters` asks the presenters along the last place's path, from the root down to the deepest, each writing in its own order. A presenter alive off that path (none, once a navigation is accepted) comes after, by its place's id.

## Consequences

- The address of a screen depends on its path alone: `record?ro-a=1&se-b=2&re-c=3` whatever the map keeps. `AddressOrderTest` keeps the map in the order opposite to the path's and checks the address, on every platform.
- On the JVM and Android, an address written before this change may have its parameters in another order; it still reads the same, since `applyParameters` reads by name.

## Alternatives considered

- **A map that keeps the order of insertion on every platform:** the navigation fills the map along the path, so the order would be right, but only as a side effect of how the map is filled; the order the address needs is the path's, and asking along the path says so in the one place that builds the address.
