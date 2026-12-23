# 0088. A 405 says the methods the path has

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-reads-as-the-java-one.md)

## Context

Under the prefix of `actions(…)`, a path that a route has under another method gets `405 api.METHOD_NOT_ALLOWED`. HTTP asks a 405 to carry an `Allow` header with the methods the resource has. Kotlin's 405 had none, and the KDoc of `answerUnmatchedUnder` said so.

In the 8.39 round, the two frameworks agreed to send it together (item 2.9). Java sends the methods its action routes have for the path, sorted (`TreeSet`): `Allow: GET, POST`.

## Decision

**The 405 that the library answers carries `Allow`, with the methods its routes have for the path, in uppercase, in alphabetical order, separated by `, `,** as in Java. `RestApi.allowedMethods(path)` computes them from the API's routes, and the route that answers the unmatched paths under a prefix sets the header before it throws `api.METHOD_NOT_ALLOWED`. When no route has the path, the answer stays `404 api.NOT_FOUND`, without the header.

## Consequences

- A client, and a person reading the answer, learns which method to use. A browser page on another origin cannot read the header: `Allow` is not among the headers CORS lets a page read, and the library exposes only the ones the application configures (`Cors`). The error code says the same.
- The methods counted are every method a route has for the path, the one refused included. A path that a route of the same method matches in the library's pattern but not in Javalin's (a trailing slash) gets a 405 that lists that method, where it got a 404 before.
- Outside the prefixes the library answers, a wrong method still gets Javalin's 404, as before: Javalin answers 405 only when the application turns on its own `prefer405over404`, and what it sends then is Javalin's.
