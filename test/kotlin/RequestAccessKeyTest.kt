import io.authress.client.apis.ServiceClientsApi
import io.authress.client.infrastructure.ApiClient
import io.authress.client.models.ClientAccessKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class RequestAccessKeyTest {
    private val createdKeyResponse = """{"clientId":"sc_fixture","keyId":"abcd","algorithm":"EdDSA","accessKey":"x"}"""

    @Test
    fun uploadedPublicKeyAndAlgorithmArePostedAsJsonBody() {
        val http = StubHttpClient(201) { createdKeyResponse }

        ServiceClientsApi(ApiClient("https://authress.company.com", http.client))
            .requestAccessKey("sc_fixture", ClientAccessKey(clientId = "sc_fixture", publicKey = "MCowBQYDK2VwAyEA", algorithm = "RS512"))

        assertEquals(listOf("https://authress.company.com/v1/clients/sc_fixture/access-keys"), http.requestedUrls)
        assertEquals(listOf("POST"), http.requestedMethods)
        assertEquals(listOf("""{"clientId":"sc_fixture","publicKey":"MCowBQYDK2VwAyEA","algorithm":"RS512"}"""), http.requestedBodies)
    }

    @Test
    fun omittingTheClientAccessKeySendsTheSameRequestAsBefore() {
        val http = StubHttpClient(201) { createdKeyResponse }

        ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture")

        assertEquals(listOf("https://authress.company.com/v1/clients/sc_fixture/access-keys"), http.requestedUrls)
        assertEquals(listOf("POST"), http.requestedMethods)
        assertEquals(listOf("null"), http.requestedBodies)
    }

    @Test
    fun createdResponseExposesTheGeneratedAlgorithm() {
        val http = StubHttpClient(201) { createdKeyResponse }

        val key = ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).requestAccessKey("sc_fixture")

        assertEquals("EdDSA", key.algorithm)
    }
}
