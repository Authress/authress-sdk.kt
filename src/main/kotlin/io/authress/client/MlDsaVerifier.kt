package io.authress.client

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSVerifier
import com.nimbusds.jose.jca.JCAContext
import com.nimbusds.jose.util.Base64URL
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner

internal val mlDsaParametersByAlgorithm = mapOf(
    "ML-DSA-44" to MLDSAParameters.ml_dsa_44,
    "ML-DSA-65" to MLDSAParameters.ml_dsa_65,
    "ML-DSA-87" to MLDSAParameters.ml_dsa_87
)

/**
 * Nimbus JOSE+JWT 9 has no ML-DSA verifier and the JDK only has ML-DSA from JDK 24, so ML-DSA signatures are verified with BouncyCastle, which runs on JDK 17.
 */
internal class MlDsaVerifier(private val algorithm: String, publicKey: ByteArray) : JWSVerifier {
    private val publicKeyParameters = MLDSAPublicKeyParameters(mlDsaParametersByAlgorithm.getValue(algorithm), publicKey)

    override fun supportedJWSAlgorithms(): Set<JWSAlgorithm> = setOf(JWSAlgorithm.parse(algorithm))

    override fun getJCAContext(): JCAContext = JCAContext()

    override fun verify(header: JWSHeader, signingInput: ByteArray, signature: Base64URL): Boolean {
        val signer = MLDSASigner()
        signer.init(false, publicKeyParameters)
        signer.update(signingInput, 0, signingInput.size)
        return signer.verifySignature(signature.decode())
    }
}
