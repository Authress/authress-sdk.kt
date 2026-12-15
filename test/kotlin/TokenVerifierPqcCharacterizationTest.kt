import io.authress.client.TokenVerificationException
import io.authress.client.TokenVerifier
import io.authress.client.UnsupportedAlgorithmException
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the token verification behavior from before any PQC work, using the shared fixtures in fixtures.json.
 * Tests prefixed WillChangeInPhaseN pin behavior that a later phase of the PQC spec changes.
 */
internal class TokenVerifierPqcCharacterizationTest {
    private val fixtures = JSONObject(
        String(checkNotNull(javaClass.getResourceAsStream("/fixtures.json")) { "fixtures.json is missing from the test resources" }.readBytes())
    )
    private val jwksUrls = fixtures.getJSONObject("jwksUrls")
    private val accountJwksUrl = jwksUrls.getString("account")
    private val serviceClientJwksUrl = jwksUrls.getString("serviceClient")

    private class Outcome(val claims: JSONObject?, val error: TokenVerificationException?, val requestedUrls: List<String>)

    private fun run(fixtureGroup: String, name: String): Outcome {
        val fixtureToken = fixtures.getJSONObject(fixtureGroup).getJSONObject(name)
        val jwksVariant = fixtures.getJSONObject("jwks").getJSONObject(fixtureToken.getString("jwks")).toString()
        val http = StubHttpClient { request ->
            val urlWithoutQuery = request.url.newBuilder().query(null).build().toString()
            check(urlWithoutQuery == accountJwksUrl || urlWithoutQuery == serviceClientJwksUrl) { "Unexpected request to $urlWithoutQuery" }
            jwksVariant
        }
        val verifier = TokenVerifier(fixtures.getString("customDomain"), http.client)
        return try {
            Outcome(verifier.verify(fixtureToken.getString("token")), null, http.requestedUrls)
        } catch (e: TokenVerificationException) {
            Outcome(null, e, http.requestedUrls)
        }
    }

    private fun runToken(name: String) = run("tokens", name)

    private fun assertAccepted(outcome: Outcome) {
        assertEquals(null, outcome.error?.let { "${it.message} caused by ${it.cause}" }, "the entrypoint must succeed before claims are inspected")
        assertNotNull(outcome.claims!!.optString("sub").takeIf { it.isNotEmpty() })
    }

    private fun assertRejected(outcome: Outcome, message: String, cause: String? = null) {
        assertEquals(null, outcome.claims?.toString(), "the token must not be accepted")
        assertEquals(message, outcome.error!!.message)
        assertEquals(cause, outcome.error.cause?.let { "${it.javaClass.name}: ${it.message}" })
    }

    private fun assertRejectedAsInvalidToken(outcome: Outcome, cause: String) = assertRejected(outcome, "Unauthorized: Invalid token", cause)

    @Test
    fun validEdDSAIsAccepted() = assertAccepted(runToken("validEdDSA"))

    @Test
    fun validEdDSAIsAcceptedWhenJwkHasNoAlg() = assertAccepted(runToken("validEdDSAWhenJwkHasNoAlg"))

    @Test
    fun validEdDSAIsAcceptedWhenJwksAlsoContainsAnAkpKey() = assertAccepted(runToken("validEdDSAWithAkpKeyInJwks"))

    @Test
    fun validEdDSAIsAcceptedWhenJwksAlsoContainsAnUnknownKeyType() = assertAccepted(runToken("validEdDSAWithUnknownKeyTypeInJwks"))

    @Test
    fun validEdDSAFetchesTheAccountJwksWithTheKid() {
        val outcome = runToken("validEdDSA")
        assertAccepted(outcome)
        assertEquals(listOf("$accountJwksUrl?kid=ed-1"), outcome.requestedUrls)
    }

    @Test
    fun serviceClientValidEdDSAIsAcceptedFromTheClientJwks() {
        val outcome = run("serviceClientTokens", "validEdDSA")
        assertAccepted(outcome)
        assertEquals(listOf("$serviceClientJwksUrl?kid=sc-ed-1"), outcome.requestedUrls)
    }

    @Test
    fun serviceClientTokenWhoseSubDoesNotMatchTheIssuerClientIdIsRejectedBeforeFetchingKeys() {
        val outcome = run("serviceClientTokens", "subDoesNotMatchIssuerClientId")
        assertRejected(outcome, "Unauthorized: Invalid Sub found for service client token")
        assertEquals(emptyList<String>(), outcome.requestedUrls)
    }

    @Test
    fun wrongIssuerIsRejectedBeforeFetchingKeys() {
        val outcome = runToken("wrongIssuer")
        assertRejected(outcome, "Unauthorized: Invalid Issuer")
        assertEquals(emptyList<String>(), outcome.requestedUrls)
    }

    @Test
    fun expiredTokenIsRejectedBeforeFetchingKeys() {
        val outcome = runToken("expired")
        assertRejected(outcome, "Unauthorized: Token is expired")
        assertEquals(emptyList<String>(), outcome.requestedUrls)
    }

    @Test
    fun unknownKidIsRejectedAsKeyNoLongerValid() = assertRejected(runToken("unknownKid"), "Unauthorized: Key Id is no longer valid")

    @Test
    fun tamperedSignatureIsRejected() = assertRejected(runToken("tamperedSignature"), "Unauthorized: Token signature is not valid")

    @Test
    fun tamperedPayloadIsRejected() = assertRejected(runToken("tamperedPayload"), "Unauthorized: Token signature is not valid")

    @Test
    fun algNoneUnsignedTokenIsRejectedWithAGenericInvalidTokenError() {
        val outcome = runToken("algNoneUnsigned")
        assertTrue(outcome.error != null, "alg none must never be accepted")
        assertEquals("Unauthorized: Invalid token", outcome.error!!.message)
    }

    private fun assertUnsupported(outcome: Outcome, algorithm: String?, keyType: String) {
        assertEquals(null, outcome.claims?.toString(), "the token must not be accepted")
        val error = outcome.error as? UnsupportedAlgorithmException ?: throw AssertionError("expected UnsupportedAlgorithmException but was ${outcome.error}")
        assertEquals("Unauthorized: Unsupported algorithm '${algorithm ?: "(none)"}' for key type '$keyType'", error.message)
        assertEquals(algorithm, error.algorithm)
    }

    @Test
    fun validEdDSAIsAcceptedWhenTheMatchingJwkHasNonStringMembers() = assertAccepted(runToken("validEdDSAWithNonStringJwkMembers"))

    @Test
    fun headerAlgDifferingFromTheJwkAlgIsRejectedBecauseTheEd25519VerifierRequiresAnEdDSAHeader() =
        assertRejectedAsInvalidToken(runToken("headerAlgDiffersFromJwkAlg"), "com.nimbusds.jose.JOSEException: Ed25519Verifier requires alg=EdDSA in JWSHeader")

    @Test
    fun validES256IsRejectedAsUnsupported() = assertUnsupported(runToken("validES256"), "ES256", "EC")

    @Test
    fun validES384IsAccepted() = assertAccepted(runToken("validES384"))

    @Test
    fun validES512IsAccepted() = assertAccepted(runToken("validES512"))

    @Test
    fun validES384WhenJwkHasNoAlgIsAcceptedWithTheP384Default() = assertAccepted(runToken("validES384WhenJwkHasNoAlg"))

    @Test
    fun validES512WhenJwkHasNoAlgIsAcceptedWithTheP521Default() = assertAccepted(runToken("validES512WhenJwkHasNoAlg"))

    private fun jwkOf(variant: String, kid: String) = fixtures.getJSONObject("jwks").getJSONObject(variant).getJSONArray("keys").let { keys ->
        (0 until keys.length()).map { keys.getJSONObject(it) }.single { it.getString("kid") == kid }
    }

    private fun runTokenWithJwksBody(tokenName: String, body: String): Outcome {
        val http = StubHttpClient { body }
        return try {
            Outcome(TokenVerifier(fixtures.getString("customDomain"), http.client).verify(fixtures.getJSONObject("tokens").getJSONObject(tokenName).getString("token")), null, http.requestedUrls)
        } catch (e: TokenVerificationException) {
            Outcome(null, e, http.requestedUrls)
        }
    }

    @Test
    fun ecKeyWhoseDeclaredAlgDoesNotMatchItsCurveIsRejectedAsUnsupported() =
        assertUnsupported(runTokenWithJwksBody("validES384", """{"keys":[${JSONObject(jwkOf("jwksEcWithAlg", "es384-1").toString()).put("alg", "ES512")}]}"""), "ES512", "EC")

    @Test
    fun p256KeyWithoutAnAlgIsRejectedAsUnsupportedBecauseP256HasNoDefault() =
        assertUnsupported(runTokenWithJwksBody("validES256", """{"keys":[${JSONObject(jwkOf("jwksAllWithAlg", "es256-1").toString()).apply { remove("alg") }}]}"""), null, "EC")

    @Test
    fun es384TokenWithATamperedSignatureIsRejected() {
        val token = fixtures.getJSONObject("tokens").getJSONObject("validES384").getString("token")
        val (header, body, signature) = token.split(".")
        val tampered = "$header.$body.${if (signature[0] == 'A') 'B' else 'A'}${signature.substring(1)}"
        val http = StubHttpClient { fixtures.getJSONObject("jwks").getJSONObject("jwksEcWithAlg").toString() }
        val error = assertThrows(TokenVerificationException::class.java) { TokenVerifier(fixtures.getString("customDomain"), http.client).verify(tampered) }
        assertEquals("Unauthorized: Token signature is not valid", error.message)
    }

    @Test
    fun WillChangeInPhase2_validRS512With2048BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With2048BitKey"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_validRS512With4096BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With4096BitKey"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_validRS256With2048BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS256With2048BitKey"), "RS256", "RSA")

    @Test
    fun WillChangeInPhase2_validRS512WhenJwkHasNoAlgIsRejectedAsUnsupportedWithTheRsaDefault() = assertUnsupported(runToken("validRS512WhenJwkHasNoAlg"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_headerAlgRS256ForAnRS512KeyIsRejectedAsUnsupported() = assertUnsupported(runToken("headerAlgRS256ForRS512Key"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_validRS512With3072BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With3072BitKey"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_validRS512With8192BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With8192BitKey"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase2_validRS256With3072BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS256With3072BitKey"), "RS256", "RSA")

    @Test
    fun validRS512With1024BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With1024BitKey"), "RS512", "RSA")

    @Test
    fun validRS512With8200BitKeyIsRejectedAsUnsupported() = assertUnsupported(runToken("validRS512With8200BitKey"), "RS512", "RSA")

    @Test
    fun WillChangeInPhase4_validMlDsa44IsRejectedAsUnsupported() = assertUnsupported(runToken("validMlDsa44"), "ML-DSA-44", "AKP")

    @Test
    fun WillChangeInPhase4_validMlDsa65IsRejectedAsUnsupported() = assertUnsupported(runToken("validMlDsa65"), "ML-DSA-65", "AKP")

    @Test
    fun WillChangeInPhase4_validMlDsa87IsRejectedAsUnsupported() = assertUnsupported(runToken("validMlDsa87"), "ML-DSA-87", "AKP")

    private fun runWithJwksBody(body: String): Outcome {
        val http = StubHttpClient { body }
        return try {
            Outcome(TokenVerifier(fixtures.getString("customDomain"), http.client).verify(fixtures.getJSONObject("tokens").getJSONObject("validEdDSA").getString("token")), null, http.requestedUrls)
        } catch (e: TokenVerificationException) {
            Outcome(null, e, http.requestedUrls)
        }
    }

    private val eddsaJwk = fixtures.getJSONObject("jwks").getJSONObject("jwksAllWithAlg").getJSONArray("keys").let { keys ->
        (0 until keys.length()).map { keys.getJSONObject(it) }.single { it.getString("kid") == "ed-1" }
    }

    @Test
    fun jwksEntriesThatAreNullNotObjectsOrHaveANonStringKidAreIgnored() =
        assertAccepted(runWithJwksBody("""{"keys":[null,"not-a-key",{"kid":["ed-1"],"kty":"OKP"},$eddsaJwk]}"""))

    @Test
    fun matchingKeyWhoseDeclaredAlgDoesNotFitItsKeyTypeIsRejectedAsUnsupported() =
        assertUnsupported(runWithJwksBody("""{"keys":[${JSONObject(eddsaJwk.toString()).put("alg", "RS512")}]}"""), "RS512", "OKP")

    @Test
    fun matchingEdDsaKeyWithoutKtyIsStillAccepted() =
        assertAccepted(runWithJwksBody("""{"keys":[${JSONObject(eddsaJwk.toString()).apply { remove("kty") }}]}"""))

    @Test
    fun matchingKeyWithAnUnknownKeyTypeAndNoAlgIsRejectedAsUnsupported() =
        assertUnsupported(runWithJwksBody("""{"keys":[{"kid":"ed-1","kty":"XYZ"}]}"""), null, "XYZ")

    @Test
    fun jwksBodyThatIsNotJsonIsRejectedAsUnauthorized() {
        val outcome = runWithJwksBody("<html>")
        assertEquals(null, outcome.claims?.toString())
        assertEquals("Unauthorized: Invalid token", outcome.error!!.message)
    }

    @Test
    fun everyFixtureTokenHasAPinnedOutcome() {
        val pinned = setOf(
            "validEdDSA", "validEdDSAWhenJwkHasNoAlg", "validEdDSAWithAkpKeyInJwks", "validEdDSAWithUnknownKeyTypeInJwks",
            "unknownKid", "tamperedSignature", "tamperedPayload", "algNoneUnsigned", "wrongIssuer", "expired",
            "validRS512With2048BitKey", "validRS512With4096BitKey", "validRS256With2048BitKey", "validRS512WhenJwkHasNoAlg",
            "headerAlgRS256ForRS512Key", "validES256", "headerAlgDiffersFromJwkAlg", "validMlDsa44", "validEdDSAWithNonStringJwkMembers",
            "validES384", "validES512", "validES384WhenJwkHasNoAlg", "validES512WhenJwkHasNoAlg", "validMlDsa65", "validMlDsa87",
            "validRS512With1024BitKey", "validRS512With3072BitKey", "validRS512With8192BitKey", "validRS512With8200BitKey", "validRS256With3072BitKey"
        )
        val pinnedServiceClient = setOf("validEdDSA", "subDoesNotMatchIssuerClientId")
        assertEquals(pinned, fixtures.getJSONObject("tokens").keySet())
        assertEquals(pinnedServiceClient, fixtures.getJSONObject("serviceClientTokens").keySet())
    }
}
