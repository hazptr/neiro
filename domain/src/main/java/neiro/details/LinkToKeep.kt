package neiro.details

import java.net.URLDecoder

/**
 * Whether [address] is one on the web that may be stored and go into backups: without a login, a key or a signature in
 * it, and no longer than addresses are.
 */
fun isLinkToKeep(address: String): Boolean {
    if (address.length > MOST_LENGTH || !WEB.matches(address)) return false
    if ('@' in address.substringAfter("://").takeWhile { it !in "/?#" }) return false
    val plain = try {
        URLDecoder.decode(address, Charsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        return false
    }
    // Those of an address in it too
    if (LOGIN.containsMatchIn(plain)) return false
    val said = plain.substringAfter('?', plain.substringAfter('#', ""))
    return said.split('?', '&', ';', '#').none { part ->
        val name = part.substringBefore('=').lowercase()
        name in SECRETS || SECRET_WORDS.any { it in name } || OPAQUE.matches(part.substringAfter('='))
    }
}

private const val MOST_LENGTH = 2_000

private val LOGIN = Regex("://[^/?#\\s]*@")

private val WEB = Regex("https?://[^/?#\\s]\\S*", RegexOption.IGNORE_CASE)

private val SECRETS = setOf(
    "key", "sig", "sign", "signed", "pass", "pwd", "pw", "sid", "jwt", "hash", "hmac", "ticket", "login", "user", "exp",
    // What some hosts of attachments call them
    "ex", "is", "hm", "hdnts", "hdnea",
)
private val SECRET_WORDS = listOf(
    "token", "apikey", "api_key", "api-key", "accesskey", "access_key", "key-pair", "auth", "secret", "passw",
    "signature", "session", "credential", "expire", "policy",
)

/** Longer than a number of a version or an id. */
private val OPAQUE = Regex("(?=.*[0-9])(?=.*[A-Za-z])[A-Za-z0-9_+/=-]{40,}")
