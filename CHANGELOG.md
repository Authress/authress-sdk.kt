# Changelog

## 0.2 ##
* Add post-quantum (PQC) support. `TokenVerifier` verifies tokens signed with ML-DSA-44, ML-DSA-65, and ML-DSA-87, using BouncyCastle 1.87, so the JDK 17 requirement is unchanged.
* `ClientAccessKey` has the new `algorithm` property, and service clients expose `verificationKeys`.
## 0.1 ##
* Add `TokenVerifier` class as reference implementation for Authress token verification using EdDSA.