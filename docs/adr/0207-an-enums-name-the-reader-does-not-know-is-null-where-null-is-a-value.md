# 0207. An enum's name the reader does not know is null where null is a value

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md).

## Context

An enum goes in the JSON by its item's name. A server newer than its client may answer with an item the client does not have. `Codecs.enumOf` failed on such a name, and with it the whole answer: a list of orders would not open because one of them has a new status.

## Decision

- **A nullable field reads it as `null`.** The codec generated for a `@JsonRecord` reads a `Status?` with `Codecs.knownOrNull`: a name the enum does not have is `null`, as a `null` is. A codec written by hand may use it too.
- **Any other field refuses it, as before.** A `Status`, and an item of a list, have no value to stand for a name that is not known.
- It holds for the codec `Codecs.enumOf` makes, which an enum with no codec of its own is read by. An enum whose companion is a codec, even one that delegates to `Codecs.enumOf`, keeps what that codec does; one that delegates fails.

## Consequences

- An answer whose enum may grow declares the field nullable, and its client shows its default for `null`.
- A request reads the same way: a nullable field sent with a name the server does not know arrives as `null`, not as a refusal. A field that must be refused is not nullable.
- `EnumValuesTest` and `JsonRecordProcessorTest` show both cases.

## Alternatives considered

- **Always refusing:** the client breaks at each new item, whatever the field says of `null`.
- **Dropping the unknown items of a list:** the list would be shorter than what the server sent, with nothing to tell it.
