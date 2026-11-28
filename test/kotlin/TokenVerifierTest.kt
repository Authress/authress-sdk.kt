import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.Ed25519Signer
import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.authress.client.TokenVerificationException
import io.authress.client.TokenVerifier
import io.authress.client.getAllowedIssuerOrigins
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Date
import java.util.stream.Stream

internal class TokenVerifierTest {
    private val signingKey: OctetKeyPair = OctetKeyPairGenerator(Curve.Ed25519).generate()

    private fun jwksStub(statusCode: Int = 200) = StubHttpClient(statusCode) { request ->
        val key = JSONObject().put("kid", request.url.queryParameter("kid")).put("kty", "OKP").put("crv", "Ed25519").put("x", signingKey.x.toString())
        JSONObject().put("keys", listOf(key)).toString()
    }

    private fun token(
        issuer: String?,
        sub: String = "user_alice",
        keyId: String? = "kid-1",
        expiresInSeconds: Long? = 3600,
        key: OctetKeyPair = signingKey,
        clientIdClaim: String? = sub
    ): String {
        val claims = JWTClaimsSet.Builder().subject(sub)
        if (clientIdClaim != null) claims.claim("client_id", clientIdClaim)
        if (issuer != null) claims.issuer(issuer)
        if (expiresInSeconds != null) claims.expirationTime(Date(System.currentTimeMillis() + expiresInSeconds * 1000))
        val header = JWSHeader.Builder(JWSAlgorithm.EdDSA).apply { if (keyId != null) keyID(keyId) }.build()
        val jwt = SignedJWT(header, claims.build())
        jwt.sign(Ed25519Signer(key))
        return jwt.serialize()
    }

    private fun assertRejected(http: StubHttpClient, configuredIssuer: String?, token: String) {
        val error = assertThrows(TokenVerificationException::class.java) { TokenVerifier(configuredIssuer, http.client).verify(token) }
        assertFalse(token.isNotEmpty() && error.message!!.contains(token), "the bearer token must never appear in the error message")
    }

    companion object {
        private const val clientId = "client_abc"
        private const val authressUrl = "https://authress.company.com"
        private const val attackerUrl = "https://attacker.example"

        private const val subjectClaim = "<sub>"

        @JvmStatic
        fun issuerPathCases(): Stream<Arguments> = Stream.of(
            Arguments.of("issuer with no path", "", "user_alice", subjectClaim, true),
            Arguments.of("issuer with only a trailing slash", "/", "user_alice", subjectClaim, true),
            Arguments.of("service client token with its own sub", "/v1/clients/$clientId", clientId, subjectClaim, true),
            Arguments.of("service client with trailing slash and its own sub", "/v1/clients/$clientId/", clientId, subjectClaim, true),
            Arguments.of("service client with trailing parts after the client id and its own sub", "/v1/clients/$clientId/extra", clientId, subjectClaim, true),
            Arguments.of("service client token claiming another sub", "/v1/clients/$clientId", "user_alice", clientId, false),
            Arguments.of("service client token claiming another sub and client_id", "/v1/clients/$clientId", "user_alice", subjectClaim, false),
            Arguments.of("service client token with a different client_id", "/v1/clients/$clientId", clientId, "client_other", false),
            Arguments.of("service client token without a client_id", "/v1/clients/$clientId", clientId, null, false),
            Arguments.of("service client with trailing parts claiming another sub", "/v1/clients/$clientId/extra", "user_alice", subjectClaim, false),
            Arguments.of("uppercase version segment", "/V1/clients/$clientId", "user_alice", subjectClaim, false),
            Arguments.of("uppercase clients segment", "/v1/Clients/$clientId", "user_alice", subjectClaim, false),
            Arguments.of("other version segment", "/v10/clients/$clientId", "user_alice", subjectClaim, false),
            Arguments.of("issuer with an arbitrary non-client path", "/tenant/custom", "user_alice", subjectClaim, false),
            Arguments.of("client path nested below another prefix", "/tenant/v1/clients/$clientId", "user_alice", subjectClaim, false),
            Arguments.of("empty client id", "/v1/clients/", "", subjectClaim, false),
            Arguments.of("empty client id followed by more path", "/v1/clients//$clientId", clientId, subjectClaim, false),
            Arguments.of("dot segment as the client id", "/v1/clients/.", ".", subjectClaim, false),
            Arguments.of("parent segment as the client id", "/v1/clients/..", "..", subjectClaim, false),
            Arguments.of("double slash before the client path", "//v1/clients/$clientId", clientId, subjectClaim, false),
            Arguments.of("double trailing slash on the top level issuer", "//", "user_alice", subjectClaim, false),
            Arguments.of("query appended to the top level issuer", "?", "user_alice", subjectClaim, false),
            Arguments.of("issuer with the default port", ":443", "user_alice", subjectClaim, false)
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("issuerPathCases")
    fun issuerPathIsValidatedBeforeAnyKeysAreFetched(label: String, issuerPath: String, sub: String, clientIdClaim: String?, accepted: Boolean) {
        val http = jwksStub()
        val signed = token("$authressUrl$issuerPath", sub, clientIdClaim = if (clientIdClaim == subjectClaim) sub else clientIdClaim)

        if (accepted) {
            assertEquals(sub, TokenVerifier(authressUrl, http.client).verify(signed)!!.getString("sub"), label)
            return
        }

        assertRejected(http, authressUrl, signed)
        assertEquals(emptyList<String>(), http.requestedUrls)
    }

    @Test
    fun keysAreFetchedFromTheTopLevelIssuerWithTheKeyId() {
        val http = jwksStub()

        TokenVerifier(authressUrl, http.client).verify(token("$authressUrl/"))

        assertEquals(listOf("$authressUrl/.well-known/openid-configuration/jwks?kid=kid-1"), http.requestedUrls)
    }

    @Test
    fun keysAreFetchedFromTheClientPathAndNeverFromTrailingPartsOfTheIssuer() {
        val http = jwksStub()

        TokenVerifier(authressUrl, http.client).verify(token("$authressUrl/v1/clients/$clientId/extra/", clientId))

        assertEquals(listOf("$authressUrl/v1/clients/$clientId/.well-known/openid-configuration/jwks?kid=kid-1"), http.requestedUrls)
    }

    @Test
    fun keysAreFetchedWithTheClientIdUrlEncodedSoThatEncodedClientIdsCannotResolveToADifferentClient() {
        val http = jwksStub()

        TokenVerifier(authressUrl, http.client).verify(token("$authressUrl/v1/clients/%63lient_abc", "%63lient_abc"))

        assertEquals(listOf("$authressUrl/v1/clients/%2563lient_abc/.well-known/openid-configuration/jwks?kid=kid-1"), http.requestedUrls)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "/", "//"])
    fun configuredIssuerTrailingSlashesAreIgnored(trailingSlashes: String) {
        val verified = TokenVerifier("$authressUrl$trailingSlashes", jwksStub().client).verify(token(authressUrl))

        assertEquals("user_alice", verified!!.getString("sub"))
    }

    @Test
    fun tokenFromAnotherIssuerIsRejectedWithoutContactingIt() {
        val http = jwksStub()

        assertRejected(http, authressUrl, token(attackerUrl))

        assertEquals(emptyList<String>(), http.requestedUrls)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   "])
    fun missingConfiguredIssuerRejectsEveryToken(configuredIssuer: String) {
        val http = jwksStub()

        assertRejected(http, configuredIssuer, token(attackerUrl))

        assertEquals(emptyList<String>(), http.requestedUrls)
    }

    @Test
    fun nullConfiguredIssuerRejectsEveryToken() {
        val http = jwksStub()

        assertRejected(http, null, token(attackerUrl))

        assertEquals(emptyList<String>(), http.requestedUrls)
    }

    @Test
    fun expiredTokenIsRejected() {
        assertRejected(jwksStub(), authressUrl, token(authressUrl, expiresInSeconds = -60))
    }

    @Test
    fun tokenWithoutExpirationIsRejected() {
        assertRejected(jwksStub(), authressUrl, token(authressUrl, expiresInSeconds = null))
    }

    @Test
    fun tokenWithoutKeyIdIsRejectedWithoutFetchingKeys() {
        val http = jwksStub()

        assertRejected(http, authressUrl, token(authressUrl, keyId = null))

        assertEquals(emptyList<String>(), http.requestedUrls)
    }

    @Test
    fun tokenWithoutIssuerIsRejected() {
        assertRejected(jwksStub(), authressUrl, token(null))
    }

    @Test
    fun tokenSignedByAnotherKeyIsRejected() {
        val otherKey = OctetKeyPairGenerator(Curve.Ed25519).generate()

        assertRejected(jwksStub(), authressUrl, token(authressUrl, key = otherKey))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "not-a-token", "a.b", "a.b.c", "....", "eyJhbGciOiJFZERTQSJ9.e30.c2ln"])
    fun malformedTokensAreRejectedWithTheVerificationException(malformed: String) {
        assertRejected(jwksStub(), authressUrl, malformed)
    }

    @ParameterizedTest
    @ValueSource(ints = [404, 500])
    fun keyFetchFailuresAreRejectedWithTheVerificationException(statusCode: Int) {
        assertRejected(jwksStub(statusCode), authressUrl, token(authressUrl))
    }

    @Test
    fun allowedIssuerOriginsForACustomDomain() {
        assertEquals(setOf("https://authress.company.com"), getAllowedIssuerOrigins("authress.company.com//"))
    }

    @Test
    fun allowedIssuerOriginsForAnAuthressDomainIncludeTheLoginAndApiHosts() {
        assertEquals(
            setOf("https://acc.api-eu-west.authress.io", "https://acc.login.authress.io", "https://acc.api.authress.io"),
            getAllowedIssuerOrigins("https://acc.api-eu-west.authress.io")
        )
    }

    @Test
    fun allowedIssuerOriginsForLocalhostUseHttp() {
        assertEquals(setOf("http://localhost:8080"), getAllowedIssuerOrigins("localhost:8080"))
    }

    @Test
    fun allowedIssuerOriginsForAnInvalidDomainAreEmpty() {
        assertTrue(getAllowedIssuerOrigins("https://").isEmpty())
    }
}
