import io.authress.client.TokenVerificationException
import io.authress.client.TokenVerifier
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the token verification behavior from before any PQC work, using the shared fixtures in fixtures.json.
 * Tests prefixed WillChangeInPhase1 pin behavior that is a defect relative to the PQC spec.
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

    private val missingOctetKeyCoordinate = "java.lang.IllegalArgumentException: The Base64 value must not be null"
    private val ed25519VerifierRequiresEdDSAHeader = "com.nimbusds.jose.JOSEException: Ed25519Verifier requires alg=EdDSA in JWSHeader"

    @Test
    fun WillChangeInPhase1_validRS512With2048BitKeyCrashesOnTheMissingOctetKeyCoordinateInsteadOfAnUnsupportedAlgorithmError() =
        assertRejectedAsInvalidToken(runToken("validRS512With2048BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS512With4096BitKeyCrashesOnTheMissingOctetKeyCoordinateInsteadOfAnUnsupportedAlgorithmError() =
        assertRejectedAsInvalidToken(runToken("validRS512With4096BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS256With2048BitKeyCrashesOnTheMissingOctetKeyCoordinateInsteadOfAnUnsupportedAlgorithmError() =
        assertRejectedAsInvalidToken(runToken("validRS256With2048BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS512WhenJwkHasNoAlgCrashesOnTheMissingOctetKeyCoordinateInsteadOfAnUnsupportedAlgorithmError() =
        assertRejectedAsInvalidToken(runToken("validRS512WhenJwkHasNoAlg"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_headerAlgRS256ForAnRS512KeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("headerAlgRS256ForRS512Key"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validES256IsRejectedByTheEd25519VerifierBecauseTheHeaderAlgIsNotEdDSA() =
        assertRejectedAsInvalidToken(runToken("validES256"), ed25519VerifierRequiresEdDSAHeader)

    @Test
    fun WillChangeInPhase1_headerAlgDifferingFromTheJwkAlgIsRejectedByTheEd25519VerifierBecauseTheHeaderAlgIsNotEdDSA() =
        assertRejectedAsInvalidToken(runToken("headerAlgDiffersFromJwkAlg"), ed25519VerifierRequiresEdDSAHeader)

    @Test
    fun WillChangeInPhase1_validMlDsa44CrashesOnTheMissingOctetKeyCoordinateOfTheAkpKey() =
        assertRejectedAsInvalidToken(runToken("validMlDsa44"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validEdDSAIsRejectedWhenTheMatchingJwkHasNonStringMembersBecauseJwksParsingFails() =
        assertRejectedAsInvalidToken(
            runToken("validEdDSAWithNonStringJwkMembers"),
            "com.squareup.moshi.JsonDataException: Expected a string but was BOOLEAN at path \$.keys[0].ext"
        )

    private val ecCoordinateIsNotAnEd25519PublicKey = "java.lang.IllegalArgumentException: Given public key's length is not 32."

    @Test
    fun WillChangeInPhase1_validES384CrashesBecauseTheP384CoordinateIsReadAsAnEd25519PublicKey() =
        assertRejectedAsInvalidToken(runToken("validES384"), ecCoordinateIsNotAnEd25519PublicKey)

    @Test
    fun WillChangeInPhase1_validES512CrashesBecauseTheP521CoordinateIsReadAsAnEd25519PublicKey() =
        assertRejectedAsInvalidToken(runToken("validES512"), ecCoordinateIsNotAnEd25519PublicKey)

    @Test
    fun WillChangeInPhase1_validES384WhenJwkHasNoAlgCrashesBecauseTheP384CoordinateIsReadAsAnEd25519PublicKey() =
        assertRejectedAsInvalidToken(runToken("validES384WhenJwkHasNoAlg"), ecCoordinateIsNotAnEd25519PublicKey)

    @Test
    fun WillChangeInPhase1_validES512WhenJwkHasNoAlgCrashesBecauseTheP521CoordinateIsReadAsAnEd25519PublicKey() =
        assertRejectedAsInvalidToken(runToken("validES512WhenJwkHasNoAlg"), ecCoordinateIsNotAnEd25519PublicKey)

    @Test
    fun WillChangeInPhase1_validMlDsa65CrashesOnTheMissingOctetKeyCoordinateOfTheAkpKey() =
        assertRejectedAsInvalidToken(runToken("validMlDsa65"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validMlDsa87CrashesOnTheMissingOctetKeyCoordinateOfTheAkpKey() =
        assertRejectedAsInvalidToken(runToken("validMlDsa87"), missingOctetKeyCoordinate)

    @Test
    fun validRS512With1024BitKeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("validRS512With1024BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS512With3072BitKeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("validRS512With3072BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS512With8192BitKeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("validRS512With8192BitKey"), missingOctetKeyCoordinate)

    @Test
    fun validRS512With8200BitKeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("validRS512With8200BitKey"), missingOctetKeyCoordinate)

    @Test
    fun WillChangeInPhase1_validRS256With3072BitKeyCrashesOnTheMissingOctetKeyCoordinate() =
        assertRejectedAsInvalidToken(runToken("validRS256With3072BitKey"), missingOctetKeyCoordinate)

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
