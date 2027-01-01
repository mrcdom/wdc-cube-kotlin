package br.com.wdc.store.backend

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper

/**
 * Servlet filter that strips `charset` from content types of binary resources (e.g., WebAssembly `.wasm` files).
 * Browsers enforce strict MIME type checking for module scripts and reject `application/wasm;charset=utf-8`.
 */
class BinaryContentTypeFilter : Filter {

    override fun doFilter(request: ServletRequest, response: ServletResponse, chain: FilterChain) {
        val path = (request as HttpServletRequest).requestURI
        when {
            path.endsWith(".wasm") ->
                chain.doFilter(request, NoCharsetResponseWrapper(response as HttpServletResponse, "application/wasm"))
            path.endsWith(".mjs") ->
                chain.doFilter(request, NoCharsetResponseWrapper(response as HttpServletResponse, "application/javascript"))
            else -> chain.doFilter(request, response)
        }
    }

    private class NoCharsetResponseWrapper(response: HttpServletResponse, private val forcedContentType: String) :
        HttpServletResponseWrapper(response) {

        override fun setContentType(type: String?) {
            super.setContentType(forcedContentType)
            // Reset charset that Jetty may have added
            super.setCharacterEncoding(null as String?)
        }

        override fun getContentType(): String = forcedContentType
    }
}
