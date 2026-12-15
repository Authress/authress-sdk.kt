
package io.authress.client.models

/**
 * Authress adds new key types and members to the JWKS over time, so each entry stays untyped until the verifier selects the one matching the token kid.
 */
data class Jwks (val keys: kotlin.collections.List<Any?>? = null) {}
