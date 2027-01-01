package br.com.wdc.framework.rest

/**
 * Who may read a server's answers from a page of another origin ([Cors]).
 *
 * @property allowAll any origin may read them (`Access-Control-Allow-Origin: *`), and none with credentials
 * @property allowedHosts the other origins allowed, each as [Cors] reads them: `scheme://host[:port]`, a host alone for
 *   https, `*.example.org` for its subdomains on https at the default port
 * @property allowCredentials whether an allowed origin may send cookies and the `Authorization` header
 * @throws IllegalArgumentException for [allowAll] with [allowCredentials], a wildcard that is not for https or writes a
 *   port, and an entry that is no origin, saying why
 */
data class CorsSettings(val allowAll: Boolean, val allowedHosts: List<String>, val allowCredentials: Boolean) {

    init {
        require(!(allowAll && allowCredentials)) {
            "allowAll does not combine with allowCredentials: any site's page could act as the user"
        }
        for (entry in allowedHosts) {
            Cors.refusalOf(entry)?.let { throw IllegalArgumentException(it) }
        }
    }
}
