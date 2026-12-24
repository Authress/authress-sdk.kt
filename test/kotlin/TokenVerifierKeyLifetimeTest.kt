import io.authress.client.TokenVerificationException
import io.authress.client.TokenVerifier
import io.authress.client.VerificationKeyCache
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How long a verification key is trusted, with the shared fixtures in fixtures.json.
 */
internal class TokenVerifierKeyLifetimeTest {
    private val fixtures = JSONObject(
        String(checkNotNull(javaClass.getResourceAsStream("/fixtures.json")) { "fixtures.json is missing from the test resources" }.readBytes())
    )
    private val token = fixtures.getJSONObject("tokens").getJSONObject("validEdDSA").getString("token")
    private val jwksWithKey = fixtures.getJSONObject("jwks").getJSONObject("jwksAllWithAlg").toString()
    private val hour = TimeUnit.HOURS.toMillis(1)
    private val minute = TimeUnit.MINUTES.toMillis(1)

    private var now = 1_900_000_000_000L
    private var statusCode = 200
    private var body = jwksWithKey
    private var networkFailure: java.io.IOException? = null
    private val requestedUrls = mutableListOf<String>()

    private val httpClient: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        requestedUrls.add(chain.request().url.toString())
        networkFailure?.let { throw it }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(statusCode).message("stub")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    private val verifier = TokenVerifier(fixtures.getString("customDomain"), httpClient, VerificationKeyCache { now })

    private fun outcome(): Any = try {
        verifier.verify(token)!!.getString("sub")
    } catch (error: Exception) {
        error
    }

    private fun assertAccepted(result: Any) = assertTrue(result is String, "expected the token to be accepted but it was $result")

    @Test
    fun `a token verified every minute for an hour asks for the jwks once`() {
        repeat(60) {
            assertAccepted(outcome())
            now += minute
        }

        assertEquals(1, requestedUrls.size)
    }

    @Test
    fun `the token is rejected an hour later when the key was deleted in the meantime although the key was used every minute until then`() {
        repeat(60) {
            assertAccepted(outcome())
            now += minute
        }
        body = """{"keys":[]}"""

        val error = outcome() as TokenVerificationException

        assertEquals("Unauthorized: Key Id is no longer valid", error.message)
    }

    @Test
    fun `the token is still accepted after the hour when the jwks cannot be fetched`() {
        assertAccepted(outcome())
        now += hour
        networkFailure = java.io.IOException("Authress is down")

        assertAccepted(outcome())
    }

    @Test
    fun `the jwks is asked for once a minute at most while the key does not exist and a key created in the meantime is then found`() {
        body = """{"keys":[]}"""
        assertEquals("Unauthorized: Key Id is no longer valid", (outcome() as TokenVerificationException).message)
        assertEquals("Unauthorized: Key Id is no longer valid", (outcome() as TokenVerificationException).message)
        assertEquals(1, requestedUrls.size)

        body = jwksWithKey
        now += minute

        assertAccepted(outcome())
        assertEquals(2, requestedUrls.size)
    }

    @Test
    fun `a jwks that answers 404 is the same as a key that does not exist and is remembered for a minute`() {
        statusCode = 404
        body = "{}"

        assertEquals("Unauthorized: Key Id is no longer valid", (outcome() as TokenVerificationException).message)
        assertEquals("Unauthorized: Key Id is no longer valid", (outcome() as TokenVerificationException).message)
        assertEquals(1, requestedUrls.size)
    }

    @Test
    fun `the failure is thrown when the jwks cannot be fetched and nothing was cached`() {
        networkFailure = java.io.IOException("Authress is down")

        val error = outcome()

        assertTrue(error is TokenVerificationException && error.cause?.message?.contains("Authress is down") == true, "unexpected outcome $error")
    }
}
