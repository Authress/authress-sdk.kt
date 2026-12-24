# Changelog

## 0.2 ##
* Add post-quantum (PQC) support. `TokenVerifier` verifies tokens signed with ML-DSA-44, ML-DSA-65, and ML-DSA-87, using BouncyCastle 1.87, so the JDK 17 requirement is unchanged.
* `ClientAccessKey` has the new `algorithm` property, and service clients expose `verificationKeys`.
* `TokenVerifier` keeps a token verification key for an hour and then fetches it from Authress again, so a deleted key stops verifying tokens within the hour. Before this it fetched the key for every token. When Authress cannot be reached the cached key is used, a key that does not exist is remembered for a minute, and at most 1000 keys are cached.
## 0.1 ##
* Add `TokenVerifier` class as reference implementation for Authress token verification using EdDSA.