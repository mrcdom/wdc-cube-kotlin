package br.com.wdc.store.persistence.security

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object JwtUtil {

    private const val ALGORITHM = "HmacSHA256"
    private val B64_ENC = Base64.getUrlEncoder().withoutPadding()
    private val B64_DEC = Base64.getUrlDecoder()

    private const val HEADER_JSON = """{"alg":"HS256","typ":"JWT"}"""
    private val ENCODED_HEADER = B64_ENC.encodeToString(HEADER_JSON.toByteArray(StandardCharsets.UTF_8))

    /**
     * A token for the session, expiring with it: its `exp` is the session's [expiresAt] cut to the second, so the
     * token never outlives the session: it ends with it, or up to a second before it.
     */
    fun create(sessionId: String, userId: Long, userName: String, expiresAt: Instant, secret: String): String {
        val now = Instant.now()
        val exp = expiresAt.truncatedTo(ChronoUnit.SECONDS)

        val payload = JsonObject()
        payload.addProperty("sid", sessionId)
        payload.addProperty("sub", userId)
        payload.addProperty("usr", userName)
        payload.addProperty("iat", now.epochSecond)
        payload.addProperty("exp", exp.epochSecond)

        val encodedPayload = B64_ENC.encodeToString(payload.toString().toByteArray(StandardCharsets.UTF_8))
        val signingInput = "$ENCODED_HEADER.$encodedPayload"
        val signature = sign(signingInput, secret)

        return "$signingInput.$signature"
    }

    fun validate(token: String?, secret: String): Claims? {
        if (token.isNullOrBlank()) return null

        val parts = token.split(".")
        if (parts.size != 3) return null

        val signingInput = "${parts[0]}.${parts[1]}"
        val expectedSignature = sign(signingInput, secret)

        if (!MessageDigest.isEqual(
                expectedSignature.toByteArray(StandardCharsets.UTF_8),
                parts[2].toByteArray(StandardCharsets.UTF_8))) {
            return null
        }

        return try {
            val payloadJson = String(B64_DEC.decode(parts[1]), StandardCharsets.UTF_8)
            val payload = JsonParser.parseString(payloadJson).asJsonObject

            val exp = payload.get("exp").asLong
            // expired from its own second on, as the session from its instant
            if (!Instant.now().isBefore(Instant.ofEpochSecond(exp))) return null

            Claims(
                sessionId = if (payload.has("sid")) payload.get("sid").asString else null,
                userId = payload.get("sub").asLong,
                userName = if (payload.has("usr")) payload.get("usr").asString else null,
                expiresAt = Instant.ofEpochSecond(exp),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun sign(data: String, secret: String): String {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), ALGORITHM))
        return B64_ENC.encodeToString(mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)))
    }

    data class Claims(val sessionId: String?, val userId: Long, val userName: String?, val expiresAt: Instant)
}
