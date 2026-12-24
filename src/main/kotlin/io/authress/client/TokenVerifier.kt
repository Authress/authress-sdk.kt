package io.authress.client

import java.util.Base64
import org.json.JSONObject
import java.net.URLEncoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import com.nimbusds.jose.JWSVerifier
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jose.crypto.Ed25519Verifier
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.*
import com.nimbusds.jwt.SignedJWT
import com.nimbusds.jose.util.Base64URL

import io.authress.client.infrastructure.*
import io.authress.client.models.*

/**
 * The token could not be trusted. The message never contains the token.
 */
open class TokenVerificationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * The token was signed by a key whose algorithm this SDK version does not verify, so the caller must be treated as Unauthorized.
 * Upgrading the SDK adds support for newer algorithms published in the Authress JWKS.
 */
class UnsupportedAlgorithmException(val algorithm: String?, keyType: String?) :
    TokenVerificationException("Unauthorized: Unsupported algorithm '${algorithm ?: "(none)"}' for key type '${keyType ?: "(none)"}'")

private const val MINIMUM_RSA_MODULUS_BITS = 2048
private const val MAXIMUM_RSA_MODULUS_BITS = 8192

/**
 * The algorithm always comes from the JWK, the token header never selects it. A JWK without an alg uses the Authress default for its key type.
 */
internal fun resolveAlgorithm(jwk: Map<*, *>): String? {
    (jwk["alg"] as? String)?.takeIf { it.isNotEmpty() }?.let { return it }
    if (jwk["kty"] == "OKP" && jwk["crv"] == "Ed25519") return "EdDSA"
    if (jwk["kty"] == "RSA") return "RS512"
    // P-256 has no default, ES256 is not verified.
    if (jwk["kty"] == "EC" && jwk["crv"] == "P-384") return "ES384"
    if (jwk["kty"] == "EC" && jwk["crv"] == "P-521") return "ES512"
    return null
}

private val authressDomainPattern = Regex("^([a-z0-9-]+)[.][a-z0-9-]+[.]authress[.]io$")
private val localDomainPattern = Regex("^(localhost|authress\\.localhost\\.localstack\\.cloud:4566$)")

private fun getOrigin(url: String): String? {
    val httpUrl = url.toHttpUrlOrNull() ?: return null
    val port = if (httpUrl.port == HttpUrl.defaultPort(httpUrl.scheme)) "" else ":${httpUrl.port}"
    return "${httpUrl.scheme}://${httpUrl.host}$port"
}

/**
 * Authress accounts are reachable on both the login and api hosts, so tokens issued from either are accepted for the configured account domain.
 */
internal fun getAllowedIssuerOrigins(configuredIssuer: String): Set<String> {
    val domainWithScheme = when {
        configuredIssuer.startsWith("http") -> configuredIssuer
        localDomainPattern.containsMatchIn(configuredIssuer) -> "http://$configuredIssuer"
        else -> "https://$configuredIssuer"
    }
    val configuredUrl = domainWithScheme.trimEnd('/').toHttpUrlOrNull() ?: return emptySet()
    val origins = mutableSetOf(getOrigin(configuredUrl.toString())!!)
    val accountId = authressDomainPattern.matchEntire(configuredUrl.host)?.groupValues?.get(1)
    if (accountId != null) {
        origins.add(getOrigin("https://$accountId.login.authress.io")!!)
        origins.add(getOrigin("https://$accountId.api.authress.io")!!)
    }
    return origins
}

/**
 * Verifies Authress tokens against the keys published by the configured Authress custom domain.
 */
public class TokenVerifier internal constructor(
    val issuer: kotlin.String?,
    private val httpClient: OkHttpClient,
    private val keyCache: VerificationKeyCache<Map<*, *>> = VerificationKeyCache()
) {
    constructor(issuer: kotlin.String?) : this(issuer, ApiClient.client)

    fun verify(authenticationToken: kotlin.String): JSONObject? {
        try {
            return verifyToken(authenticationToken)
        } catch (e: TokenVerificationException) {
            throw e
        } catch (e: Exception) {
            throw TokenVerificationException("Unauthorized: Invalid token", e)
        }
    }

    private fun fetchPublicKey(jwkKeyListBaseUrl: kotlin.String, keyId: kotlin.String): Map<*, *>? {
        val request = RequestConfig(RequestMethod.GET, "/.well-known/openid-configuration/jwks", query = mapOf("kid" to listOf(keyId)))
        val response = ApiClient(jwkKeyListBaseUrl, httpClient).request<Jwks>(request)
        val jwks = when (response.responseType) {
            ResponseType.Success -> (response as Success<*>).data as Jwks
            ResponseType.ServerError -> throw ServerException((response as ServerError<*>))
            // A deleted service client or a deleted account has no JWKS, which is the same answer as a key that does not exist.
            ResponseType.ClientError -> if ((response as ClientError<*>).statusCode == 404) return null else throw ClientException(response)
            else -> throw ClientException((response as ClientError<*>))
        }
        return jwks.keys.orEmpty().filterIsInstance<Map<*, *>>().find { k -> k["kid"] is String && k["kid"] == keyId }
    }

    private fun verifyToken(authenticationToken: kotlin.String): JSONObject {
        val configuredIssuer = issuer?.takeIf { it.isNotBlank() }
            ?: throw TokenVerificationException("Unauthorized: The Authress custom domain must be specified")

        val tokenParts = authenticationToken.split(".")
        if (tokenParts.size != 3) {
            throw TokenVerificationException("Unauthorized: Invalid token")
        }

        val header = JSONObject(String(Base64.getUrlDecoder().decode(tokenParts[0])))
        val payload = JSONObject(String(Base64.getUrlDecoder().decode(tokenParts[1])))

        val keyId = header.optString("kid")
        if (keyId.isBlank()) {
            throw TokenVerificationException("Unauthorized: No KID in token")
        }

        // The issuer must either be exactly the Authress custom domain, or otherwise it must be a service client issuer for that domain.
        // * Service client tokens must have the sub and the client_id exactly match the clientId in the issuer, and the keys are only ever fetched from that client's jwks.
        // * The clientId is everything after the /v1/clients/ up until the next path separator, and the jwks url is constructed from it, so that any trailing parts of the issuer are never used.
        val issuer = payload.optString("iss")
        val allowedIssuerOrigins = getAllowedIssuerOrigins(configuredIssuer)
        val topLevelIssuerOrigin = allowedIssuerOrigins.find { issuer == it || issuer == "$it/" }
        val jwkKeyListBaseUrl = if (topLevelIssuerOrigin != null) {
            topLevelIssuerOrigin
        } else {
            val serviceClientIssuerPrefix = allowedIssuerOrigins.map { "$it/v1/clients/" }.find { issuer.startsWith(it) }
                ?: throw TokenVerificationException("Unauthorized: Invalid Issuer")
            val clientId = issuer.substring(serviceClientIssuerPrefix.length).substringBefore('/')
            if (clientId.isEmpty() || clientId == "." || clientId == ".." || clientId != payload.optString("client_id") || clientId != payload.optString("sub")) {
                throw TokenVerificationException("Unauthorized: Invalid Sub found for service client token")
            }
            "$serviceClientIssuerPrefix${URLEncoder.encode(clientId, Charsets.UTF_8).replace("+", "%20")}"
        }

        if (!payload.has("exp") || payload.optLong("exp") * 1000 <= System.currentTimeMillis()) {
            throw TokenVerificationException("Unauthorized: Token is expired")
        }

        val key = keyCache.get("$jwkKeyListBaseUrl|$keyId") { fetchPublicKey(jwkKeyListBaseUrl, keyId) }
            ?: throw TokenVerificationException("Unauthorized: Key Id is no longer valid")

        val keyType = key["kty"] as? String
        val curve = key["crv"] as? String
        val algorithm = resolveAlgorithm(key)
        val verifier: JWSVerifier = when {
            // Older SDK versions only read x, so an EdDSA key without kty must keep verifying.
            algorithm == "EdDSA" && (keyType == null || keyType == "OKP") && (curve == null || curve == "Ed25519") ->
                Ed25519Verifier(OctetKeyPair.Builder(Curve.Ed25519, Base64URL(key["x"] as? String)).keyUse(KeyUse.SIGNATURE).keyID(keyId).build())
            (algorithm == "ES384" && keyType == "EC" && curve == "P-384") || (algorithm == "ES512" && keyType == "EC" && curve == "P-521") ->
                ECDSAVerifier(ECKey.Builder(Curve.parse(curve), Base64URL(key["x"] as? String), Base64URL(key["y"] as? String)).keyID(keyId).build())
            (algorithm == "RS256" || algorithm == "RS512") && keyType == "RSA" -> {
                val rsaKey = RSAKey.Builder(Base64URL(key["n"] as? String), Base64URL(key["e"] as? String)).keyID(keyId).build()
                if (rsaKey.size() < MINIMUM_RSA_MODULUS_BITS || rsaKey.size() > MAXIMUM_RSA_MODULUS_BITS) {
                    throw TokenVerificationException("Unauthorized: RSA key size ${rsaKey.size()} bits is outside $MINIMUM_RSA_MODULUS_BITS to $MAXIMUM_RSA_MODULUS_BITS")
                }
                RSASSAVerifier(rsaKey)
            }
            algorithm in mlDsaParametersByAlgorithm && keyType == "AKP" ->
                MlDsaVerifier(algorithm!!, Base64URL(key["pub"] as? String).decode())
            else -> throw UnsupportedAlgorithmException(algorithm, keyType)
        }

        val signedJWT = SignedJWT.parse(authenticationToken)
        // RSASSAVerifier accepts any RS* header for the same key, so the JWK algorithm is enforced here rather than by the verifier.
        if (signedJWT.header.algorithm.name != algorithm) {
            throw TokenVerificationException("Unauthorized: Token header alg does not match the key algorithm")
        }
        if (!signedJWT.verify(verifier)) {
            throw TokenVerificationException("Unauthorized: Token signature is not valid")
        }

        return payload
    }
}
