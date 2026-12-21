import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.util.Base64URL
import io.authress.client.MlDsaVerifier
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

class NistMlDsaKnownAnswerTest {
    private val knownAnswerTests = JSONObject(javaClass.getResource("/nist-ml-dsa-known-answer-tests.json")!!.readText())

    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun pinsTheNistAcvpServerCommitTheKnownAnswerTestsComeFrom() =
        assertEquals("c719d09ba78c58c8a2083f0967c23fafb2e088bc", knownAnswerTests.getJSONObject("source").getString("commit"))

    @TestFactory
    fun theTokenVerifierMlDsaVerifierVerifiesEachKnownAnswer(): List<DynamicTest> {
        val cases = knownAnswerTests.getJSONArray("signatureVerification")
        return (0 until cases.length()).map { cases.getJSONObject(it) }.map { knownAnswer ->
            val parameterSet = knownAnswer.getString("parameterSet")
            DynamicTest.dynamicTest("${knownAnswer.getString("vectorSet")} $parameterSet tcId ${knownAnswer.getInt("tcId")} (${knownAnswer.getString("reason")}) verifies ${knownAnswer.getBoolean("testPassed")}") {
                val verifier = MlDsaVerifier(parameterSet, hex(knownAnswer.getString("pk")))

                val verified = verifier.verify(JWSHeader(JWSAlgorithm.parse(parameterSet)), hex(knownAnswer.getString("message")), Base64URL.encode(hex(knownAnswer.getString("signature"))))

                assertEquals(knownAnswer.getBoolean("testPassed"), verified)
            }
        }
    }
}
