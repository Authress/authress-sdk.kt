import io.authress.client.infrastructure.Serializer
import io.authress.client.models.ClientAccessKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ClientAccessKeyTest {
    private val adapter = Serializer.moshi.adapter(ClientAccessKey::class.java)

    @Test
    fun deserializesAlgorithmAndPublicKey() {
        val key = adapter.fromJson("""{"clientId":"client","publicKey":"MCowBQYDK2VwAyEA","algorithm":"RS512"}""")!!

        assertEquals("MCowBQYDK2VwAyEA", key.publicKey)
        assertEquals("RS512", key.algorithm)
    }

    @Test
    fun serializesAlgorithmAndPublicKeyWhenSet() {
        val json = adapter.toJson(ClientAccessKey(clientId = "client", publicKey = "MCowBQYDK2VwAyEA", algorithm = "EdDSA"))

        assertTrue(json.contains(""""publicKey":"MCowBQYDK2VwAyEA""""))
        assertTrue(json.contains(""""algorithm":"EdDSA""""))
    }

    @Test
    fun omitsAlgorithmAndPublicKeyWhenUnset() {
        val json = adapter.toJson(ClientAccessKey(clientId = "client"))

        assertFalse(json.contains("publicKey"))
        assertFalse(json.contains("algorithm"))
    }

    @Test
    fun deserializesUnknownAlgorithmWithoutValidation() {
        val key = adapter.fromJson("""{"clientId":"client","algorithm":"ML-DSA-44"}""")!!

        assertEquals("ML-DSA-44", key.algorithm)
        assertNull(key.publicKey)
    }
}
