package br.com.wdc.framework.cube.remote.bridge

/**
 * A sensitive form value (a password), kept as typed until its request goes out: it is ciphered then, with the key of
 * the socket it goes on. A request sent again on a new socket (the first one dropped before the answer) is ciphered
 * again with the new key, which is the only one the host can read it with.
 */
internal class SecretValue(val text: String) {

    /** Never sent as it is: the request ciphers it first. */
    @JsName("toJSON")
    fun toJson(): Nothing = throw IllegalStateException("A secret form value goes out only ciphered")
}
