# 0204. A deployed file is served whatever its extension

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0189](0189-an-unknown-path-inside-a-context-goes-to-its-page.md)

## Context

The single-page fallback runs before the static files, and told a file from an address of the client by a list of extensions in code. A file a context held with any other extension was never served: it was redirected (302) to the context's page. So were the `*.js.LICENSE.txt` files the Kotlin clients' builds publish, with the notices of the libraries their scripts hold. A client with a `favicon.ico`, a `.webp` image or a web manifest would have met the same, with nothing in the log but a debug line.

## Decision

**The fallback leaves alone every path that is a file of a deployed context,** whatever its extension (`BackendServer.isDeployedFile`): it looks for the path, decoded a segment at a time, under `deployment/`, and the static files serve it.

- **A hidden file is none.** A name that starts with a dot, or a file in such a folder (`.env`, `.git/settings.json`), is in a context's folder by accident. It goes to the page whatever its extension: this is looked at before the list, the gzipped copies and the static files, which served one with a listed extension.
- **Neither is a path with an encoded slash or an empty segment.** It is an address of the client's, and goes to its page.
- **A file whose type the server does not know is `application/octet-stream`,** not the API's default, JSON. A web manifest is `application/manifest+json`.

The list of extensions stays for one purpose: a missing file with one of them (`.js`, `.css`, `.png` and the others a page's bundle has) is answered 404, not with the page.

## Consequences

- A client publishes any file but a hidden one, and the server needs no change for it. Whatever a deploy copies into a context's folder is public.
- A missing file whose extension is not in the list still goes to the page, as an address of the client does.
- The fallback asks the file system once for each path that reaches its last check, which the files with a listed extension do not.
- The tests are in `DeployedFilesTest`: `aDeployedFile_isServedWhateverItsExtension_andAPathThatIsNoFileGoesToThePage`, `aDeployedFile_hasItsOwnType_andNoneTheServerKnowsIsBytes` and `aHiddenFile_leftInTheFolder_isNotServed_whateverItsExtension`.

## Alternatives considered

- **More extensions in the list.** The next one left out would fail the same way.
- **The fallback after the static files.** It is a `before` filter, and runs ahead of them; an error handler for 404 would also see the API's and the remote host's refusals.
- **The servlet's decoded path (`pathInfo`).** It throws for an address with an encoded slash or percent sign, or an empty segment, which would be a 500.
