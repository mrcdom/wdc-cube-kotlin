# 0054. A failure the action does not declare is `api.INTERNAL`

- **Date:** 2026-12-21
- **Status:** Accepted. Amends [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md) (how the server and the client treat a code the action does not declare, and a failure without a code) and [0053](0053-an-actions-failure-is-shown-by-the-text-of-its-code.md) (what the toast shows for it); follows the Java framework, which made the same change; amended by [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md): `api.FORBIDDEN`, `api.NOT_FOUND` and `api.TOO_MANY_REQUESTS` from an implementation are declared by its action, or answered as `api.INTERNAL`

## Context

An action declares the errors it may answer; the common ones (`Api.Error`) need no declaring ([0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). An implementation that threw an `ApiException` of an error it does not declare was logged as a warning by the server and sent as it was. Over HTTP the client could not read it back as an error of the action, and threw an `IllegalStateException` that named the code and carried the server's message. A failure without a code — no failure body, as a gateway's 502 or 504 answers, or the REST pipeline's own `{"error": …}`, as its 409 and 413 do — whose status is none of `Api.Error`'s was an `IllegalStateException` too.

So the same mistake of the server reached the presentation in two forms: in process (the remote view) as the undeclared error itself, which a presenter could match by accident; over HTTP as an exception that is not an `ApiException`. In process, the root's toast showed the text of the undeclared code ([0053](0053-an-actions-failure-is-shown-by-the-text-of-its-code.md)), which may not fit the action that failed; over HTTP, "Unexpected error" with the server's English message, not a text of the catalog. A gateway's 502, which says only that the server is out of reach for now, was shown that same way.

## Decision

**The server answers a code the action does not declare as `api.INTERNAL`.** `ApiInvoker` logs it as an error, with the code and the exception, and throws `api.INTERNAL` with the generic message, the original as its cause. It holds in process as over REST, since both go through the invoker.

**The client reads what the action cannot answer as `api.INTERNAL` or `api.UNAVAILABLE`.** In `HttpActionRunner`:

- a code the action does not declare, and that is not one of `Api.Error`, is `api.INTERNAL`, with the code and the server's message in the exception's message, for the log;
- a failure without a code whose status is one of `Api.Error`'s is still that error, as before (a refused token, the per-minute limit with `Retry-After`);
- one without a code whose status is none of them is `api.UNAVAILABLE` for a gateway's 502 and 504, and `api.INTERNAL` for anything else.

A success whose body is not what the action declares is still an `IllegalStateException`: there is no failure to read.

## Consequences

- The presentation sees one form for a mistake of the server, in process and over HTTP: `api.INTERNAL`. The toast shows its text of the catalog in the user's language, never the server's message.
- A presenter cannot match an undeclared error by accident: the error it gets is one the action declares or one of `Api.Error`.
- A gateway between the client and the server that answers 502 or 504 is shown as the server being away (`api.UNAVAILABLE`), like a 503.
- The REST pipeline's 409 (a copy of a write still running) and 413 (a body too large) carry no code, and are shown as `api.INTERNAL`'s text, though neither is a mistake of the server. They were the same "Unexpected error" before; giving them codes of their own is a change of the pipeline, not of this decision.
- The server's log has the undeclared code as an error, not a warning: it is a bug of the implementation.
- The Kotlin client keeps reading a failure without a code of an `Api.Error` status as that error, so a proxy's 401 or 429 is still what it is; the Java client reads every bodyless failure as `api.UNAVAILABLE` (502, 503, 504) or `api.INTERNAL`.

## Alternatives considered

- **Only the client maps it.** The server would keep sending the undeclared code, and in process the presenter would still get it as it is.
- **Keep the `IllegalStateException`.** It says precisely that the two ends disagree, but the user sees a technical English message, and over HTTP it is a different exception than in process.
