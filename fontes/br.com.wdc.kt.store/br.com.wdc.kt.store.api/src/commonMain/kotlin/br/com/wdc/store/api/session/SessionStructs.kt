package br.com.wdc.store.api.session

import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.store.api.CodecFields

/** What more than one action of the session uses. */
object SessionStructs {

    /** The session's errors: `session.INVALID_CREDENTIALS`. */
    enum class Error(override val status: Int, override val message: String) : ApiError {
        /** A user name and password, or a token, that open no session: which one was wrong is not told. */
        INVALID_CREDENTIALS(401, "The user name or the password is wrong."),
        ;

        override val subject: String get() = "session"
    }

    /** A token of the session: the refresh token, or the persistent one. */
    @ApiDoc("A token of a session, in a request body: the refresh token or the persistent one")
    data class SessionToken(@ApiDoc("The token") val token: String) {
        companion object Codec : JsonCodec<SessionToken> {
            override fun write(out: ExtensibleObjectOutput, value: SessionToken) {
                out.beginObject()
                out.name("token").value(Codecs.required(value.token, "token", WHAT))
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput) = SessionToken(CodecFields(input, WHAT).requiredString("token"))

            private const val WHAT = "the token"
        }
    }

    /** Who the session is for, as the server knows the user now. */
    @ApiDoc("The signed-in user, as the server knows it now")
    data class SessionUser(
        @ApiDoc("The user's id") val id: Long,
        @ApiDoc("The name the user goes by") val name: String,
        @ApiDoc(
            "The names of the user's roles, in alphabetical order: what the screens offer depends on them; an action " +
                "that asks for a role checks it again on the server",
        ) val roles: List<String>,
    ) {
        companion object Codec : JsonCodec<SessionUser> {
            private val names = Codecs.listOf(Codecs.STRING)

            override fun write(out: ExtensibleObjectOutput, value: SessionUser) {
                out.beginObject()
                out.name("id").value(value.id)
                out.name("name").value(value.name)
                out.name("roles")
                names.write(out, value.roles)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): SessionUser {
                val fields = CodecFields(input, "a session user", mapOf("roles" to names))
                return SessionUser(fields.long("id"), fields.string("name"), fields.nested("roles"))
            }
        }
    }

    /**
     * A session opened (or renewed): who it is for and its tokens. The access token goes with each call; the refresh
     * token renews the session once the access token expires, and is replaced each time; the persistent token, given
     * only by a sign-in with the password, opens a new session later ([SessionResume]).
     */
    @ApiDoc("A session opened or renewed: who it is for, and its tokens")
    data class SignedIn(
        @ApiDoc("Who the session is for") val user: SessionUser,
        @ApiDoc("The token each action carries, as `Authorization: Bearer`, until it expires") val accessToken: String,
        @ApiDoc("The token that renews the session; replaced at each renewal") val refreshToken: String,
        @ApiDoc("When the access token expires (ISO-8601, UTC)") val expiresAt: String,
        @ApiDoc("The key that signs the web client's addresses for this user") val intentSignKey: String,
        @ApiDoc("The server's SCRAM signature (Base64): proof that it holds the user's verifier; only on a sign-in with the password")
        val serverSignature: String? = null,
        @ApiDoc("The token that opens a new session later, without the password; only on a sign-in with the password")
        val persistentToken: String? = null,
    ) {
        companion object Codec : JsonCodec<SignedIn> {
            override fun write(out: ExtensibleObjectOutput, value: SignedIn) {
                out.beginObject()
                out.name("user")
                SessionUser.write(out, value.user)
                out.name("accessToken").value(value.accessToken)
                out.name("refreshToken").value(value.refreshToken)
                out.name("expiresAt").value(value.expiresAt)
                out.name("intentSignKey").value(value.intentSignKey)
                if (value.serverSignature != null) out.name("serverSignature").value(value.serverSignature)
                if (value.persistentToken != null) out.name("persistentToken").value(value.persistentToken)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): SignedIn {
                val fields = CodecFields(input, "a session", mapOf("user" to SessionUser))
                return SignedIn(
                    fields.nested("user"), fields.string("accessToken"), fields.string("refreshToken"),
                    fields.string("expiresAt"), fields.string("intentSignKey"),
                    fields.stringOrNull("serverSignature"), fields.stringOrNull("persistentToken"),
                )
            }
        }
    }
}
