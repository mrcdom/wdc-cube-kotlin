# 0090. A place's name is `name`

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A place has a name, the one the address carries (`home`, `product`). Kotlin called it `CubePlace.placeName`; Java calls it `CubePlace.getName()`. ADR 0085 set one name for each public concept, and its table had Java take `placeName` (`getPlaceName()`). Java disagreed in its answer to the 8.39 report: `place.getPlaceName()` says "place" twice.

Kotlin had kept `placeName` because a place made as an enum already has a `name`, `Enum.name`. In this repository only a test place (`TestPlace`) is an enum, and its `Enum.name` is the name it wants.

## Decision

**The name of a place is `name` on both sides: `CubePlace.name` in Kotlin, `getName()` in Java.** `CubeTreePlace(name, …)`, `child(name, factory)`, `root(name, factory)` and `CubeApplication.placeOf(name)` take it under that name too. An enum that implements `CubePlace` gets it from `Enum.name`, and declares nothing.

## Consequences

- The two frameworks use the same name, and Java changes nothing.
- A place made as an enum has the constant's name as its place name, with no way to give another. To use another name, make the place a class, as `CubeTreePlace` is.
- `placeName` leaves the public API of `framework-cube`. This is a breaking change, part of 0.6.0, which has not been released.

## Status notes

- ADR 0085: the place's name is `name`, not `placeName`.
