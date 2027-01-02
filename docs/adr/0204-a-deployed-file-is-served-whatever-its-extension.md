# 0204. A deployed file is served whatever its extension

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0189](0189-an-unknown-path-inside-a-context-goes-to-its-page.md)

## Context

The single-page fallback runs before the static files, and told a file from an address of the client by a list of extensions in code. A file a context held with any other extension was never served: it was redirected (302) to the context's page. So were the `*.js.LICENSE.txt` files the Kotlin clients' builds publish, with the notices of the libraries their scripts hold. A client with a `favicon.ico`, a `.webp` image or a web manifest would have met the same, with nothing in the log but a debug line.

## Decision

**The fallback leaves alone every path that is a file of a deployed context,** whatever its extension (`BackendServer.isDeployedFile`): it looks for the decoded path under `deployment/`, and the static files serve it.

The list of extensions stays for one purpose: a missing file of a kind a page loads (a script, a style, an image) is answered 404, not with the page.

## Consequences

- A client publishes any file, and the server needs no change for it.
- A missing file whose extension is not in the list still goes to the page, as an address of the client does.
- The fallback asks the file system once for each path that reaches its last check, which the files with a listed extension do not.
- The test is `DeployedFilesTest.aDeployedFile_isServedWhateverItsExtension_andAPathThatIsNoFileGoesToThePage`.

## Alternatives considered

- **More extensions in the list.** The next one left out would fail the same way.
- **The fallback after the static files.** It is a `before` filter, and runs ahead of them; an error handler for 404 would also see the API's and the remote host's refusals.
