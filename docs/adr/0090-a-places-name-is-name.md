# 0090. A place's name is `name`

- **Date:** 2026-12-23
- **Status:** Accepted; amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): `CubePlace` is one class and `CubeTreePlace` is gone, so a place is no longer an enum or a class of the application's; amends [0085](0085-one-name-for-each-public-concept.md) (the place's name is `name`, not `placeName`)

## Context

A place has a name, the one the address carries (`home`, `product`). It was called `CubePlace.placeName`, and ADR 0085 kept that name. But `place.placeName` says "place" twice.

The framework had kept `placeName` because a place made as an enum already has a `name`, `Enum.name`. In this repository only a test place (`TestPlace`) is an enum, and its `Enum.name` is the name it wants.

## Decision

**The name of a place is `name`: `CubePlace.name`.** `CubeTreePlace(name, …)`, `child(name, factory)`, `root(name, factory)` and `CubeApplication.placeOf(name)` take it under that name too. An enum that implements `CubePlace` gets it from `Enum.name`, and declares nothing.

## Consequences

- A place made as an enum has the constant's name as its place name, with no way to give another. To use another name, make the place a class, as `CubeTreePlace` is.
- `placeName` leaves the public API of `framework-cube`. This is a breaking change, part of 0.6.0, which has not been released.

## Status notes

- ADR 0085: the place's name is `name`, not `placeName`.
