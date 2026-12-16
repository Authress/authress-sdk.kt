import io.authress.client.apis.ServiceClientsApi
import io.authress.client.infrastructure.ApiClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class GetClientTest {
    @Test
    fun exposesTheAlgorithmOfEachVerificationKey() {
        val http = StubHttpClient(200, "application/links+json") {
            """{"clientId":"sc_fixture","createdTime":"2024-01-15T12:00:00.000Z","verificationKeys":[{"keyId":"abcd","clientId":"sc_fixture","publicKey":"MCowBQYDK2VwAyEA","algorithm":"EdDSA","generationDate":"2024-01-15T12:00:00.000Z"},{"keyId":"efgh","algorithm":"RS512"}]}"""
        }

        val client = ServiceClientsApi(ApiClient("https://authress.company.com", http.client)).getClient("sc_fixture")

        assertEquals(listOf("https://authress.company.com/v1/clients/sc_fixture"), http.requestedUrls)
        assertEquals(listOf("GET"), http.requestedMethods)
        val keys = client.verificationKeys!!
        assertEquals(2, keys.size)
        assertEquals("abcd", keys[0].keyId)
        assertEquals("EdDSA", keys[0].algorithm)
        assertEquals("MCowBQYDK2VwAyEA", keys[0].publicKey)
        assertEquals("efgh", keys[1].keyId)
        assertEquals("RS512", keys[1].algorithm)
    }
}
