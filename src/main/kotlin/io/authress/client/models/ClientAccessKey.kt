 
package io.authress.client.models


/**
 * A client configuration.
 * @param keyId The unique id of the client.
 * @param clientId The unique id of the client.
 * @param generationDate 
 * @param accessKey An encoded access key which contains identifying information for client access token creation. For direct use with the Authress SDKs, not meant to be decoded. Must be saved on created, as it will never be returned from the API ever again. Authress only saved the corresponding public key to verify private access keys.
 * @param publicKey Specify a public key on access key creation to bring your own private key. When left blank, Authress will automatically generate a private and public key pair and then return the private key as part of the request. This property holds the DER-encoded SPKI public key as a base64 string.
 * @param algorithm The signing algorithm of the key. When specifying a `publicKey` this is optional, when it is not specified it is determined from the key: Ed25519 keys are EdDSA and RSA keys are RS512. Keys that Authress generates are always EdDSA.
 */
data class ClientAccessKey (

    /* The unique id of the client. */
    val keyId: kotlin.String? = null,
    /* The unique id of the client. */
    val clientId: kotlin.String,
    val generationDate: java.time.LocalDateTime? = null,
    /* An encoded access key which contains identifying information for client access token creation. For direct use with the Authress SDKs, not meant to be decoded. Must be saved on created, as it will never be returned from the API ever again. Authress only saved the corresponding public key to verify private access keys. */
    val accessKey: kotlin.String? = null,
    /* Specify a public key on access key creation to bring your own private key. When left blank, Authress will automatically generate a private and public key pair and then return the private key as part of the request. This property holds the DER-encoded SPKI public key as a base64 string. */
    val publicKey: kotlin.String? = null,
    /* The signing algorithm of the key. When specifying a `publicKey` this is optional, when it is not specified it is determined from the key: Ed25519 keys are EdDSA and RSA keys are RS512. Keys that Authress generates are always EdDSA. */
    val algorithm: kotlin.String? = null
) {
}