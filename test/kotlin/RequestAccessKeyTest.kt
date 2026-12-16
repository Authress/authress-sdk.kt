import io.authress.client.apis.ServiceClientsApi
import io.authress.client.infrastructure.ApiClient
import io.authress.client.models.ClientAccessKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import java.time.LocalDateTime
import org.junit.jupiter.api.Test

internal class RequestAccessKeyTest {
    private val url = "https://authress.company.com/v1/clients/sc_fixture/access-keys"
    private val createdKeyResponse = """{"keyId":"abcd"}"""

    @Test
    fun postsOnlyPublicKeyAndAlgorithmAsJson() {
        val http = StubHttpClient(201) { createdKeyResponse }

        ServiceClientsApi(ApiClient("https://authress.company.com", http.client))
            .requestAccessKey("sc_fixture", ClientAccessKey(publicKey = "MCowBQYDK2VwAyEA", algorithm = "RS512"))

        assertEquals(listOf(url), http.requestedUrls)
        assertEquals(listOf("POST"), http.requestedMethods)
        assertEquals(listOf("application/json"), http.requestedContentTypes)
        assertEquals(listOf("""{"publicKey":"MCowBQYDK2VwAyEA","algorithm":"RS512"}"""), http.requestedBodies)
    }

    @Test
    fun neverPostsReadOnlyProperties() {
        val http = StubHttpClient(201) { createdKeyResponse }
        val key = ClientAccessKey(
            keyId = "abcd", clientId = "sc_fixture", generationDate = LocalDateTime.parse("2024-01-15T12:00:00"),
            clientSecret = "secret", accessKey = "x", publicKey = "MCowBQYDK2VwAyEA"
        )

        ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture", key)

        assertEquals(listOf("""{"publicKey":"MCowBQYDK2VwAyEA"}"""), http.requestedBodies)
    }

    @Test
    fun omittingTheClientAccessKeyPostsAnEmptyObjectNotNull() {
        val http = StubHttpClient(201) { createdKeyResponse }

        ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture")

        assertEquals(listOf(url), http.requestedUrls)
        assertEquals(listOf("POST"), http.requestedMethods)
        assertEquals(listOf("{}"), http.requestedBodies)
    }

    @Test
    fun createdResponseExposesEveryProperty() {
        val http = StubHttpClient(201, "application/links+json") {
            """{"keyId":"abcd","clientId":"sc_fixture","publicKey":"MCowBQYDK2VwAyEA","algorithm":"EdDSA","generationDate":"2024-01-15T12:00:00.000Z","clientSecret":"secret","accessKey":"sc_fixture.abcd.acc_fixture.key"}"""
        }

        val key = ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture")

        assertEquals("abcd", key.keyId)
        assertEquals("sc_fixture", key.clientId)
        assertEquals("MCowBQYDK2VwAyEA", key.publicKey)
        assertEquals("EdDSA", key.algorithm)
        assertEquals(LocalDateTime.parse("2024-01-15T12:00:00"), key.generationDate)
        assertEquals("secret", key.clientSecret)
        assertEquals("sc_fixture.abcd.acc_fixture.key", key.accessKey)
    }

    @Test
    fun createdResponseWithOnlyKeyIdLeavesEverythingElseNull() {
        val http = StubHttpClient(201) { createdKeyResponse }

        val key = ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture")

        assertEquals("abcd", key.keyId)
        assertNull(key.clientId)
        assertNull(key.publicKey)
        assertNull(key.algorithm)
        assertNull(key.generationDate)
        assertNull(key.clientSecret)
        assertNull(key.accessKey)
    }
}
