package io.authress.client

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/**
 * Keeps the public key of each verification key id for an hour and then fetches it from Authress again, so that a key deleted in Authress stops verifying tokens within the hour no matter how often it is used.
 * A key id that Authress does not know is remembered as empty for a minute, so that unknown key ids sent by an attacker cause one fetch each and not one per request.
 * When Authress cannot be reached the last answer is used, whether that was a key or empty, and when there is no last answer the failure is thrown.
 */
internal class VerificationKeyCache<T : Any>(private val clock: () -> Long = System::currentTimeMillis) {
    private class Entry<T>(val key: T?, val fetchedAt: Long)

    private val lock = Any()
    // LinkedHashMap iterates in insertion order, and every store re-inserts, so the first entry is the one fetched longest ago.
    private val foundKeys = LinkedHashMap<String, Entry<T>>()
    private val emptyKeys = LinkedHashMap<String, Entry<T>>()
    private val pendingFetches = HashMap<String, CompletableFuture<T?>>()

    /**
     * @param cacheKey Must include the JWKS url and the key id, the same key id requested from two different service clients or accounts has two different answers.
     * @param fetchFromSource Returns the key, null when Authress does not have the key, and throws when it cannot be determined.
     * @return The key, or null when there is no such key.
     */
    fun get(cacheKey: String, fetchFromSource: () -> T?): T? {
        var entry: Entry<T>? = null
        var fetchResult: CompletableFuture<T?>? = null
        var isFetchingThread = false
        synchronized(lock) {
            entry = foundKeys[cacheKey] ?: emptyKeys[cacheKey]
            val cached = entry
            if (cached != null && clock() < cached.fetchedAt + (if (cached.key != null) FOUND_KEY_LIFETIME_MILLIS else KEY_NOT_FOUND_LIFETIME_MILLIS)) {
                return cached.key
            }
            fetchResult = pendingFetches[cacheKey]
            if (fetchResult == null) {
                fetchResult = CompletableFuture<T?>().also { pendingFetches[cacheKey] = it }
                isFetchingThread = true
            }
        }
        val pending = fetchResult!!

        if (isFetchingThread) {
            try {
                val key = fetchFromSource()
                store(cacheKey, key)
                pending.complete(key)
            } catch (error: Throwable) {
                pending.completeExceptionally(error)
            } finally {
                synchronized(lock) { pendingFetches.remove(cacheKey) }
            }
        }

        return try {
            pending.get()
        } catch (error: ExecutionException) {
            val lastAnswer = entry
            if (lastAnswer != null) lastAnswer.key else throw (error.cause ?: error)
        }
    }

    private fun store(cacheKey: String, key: T?) {
        synchronized(lock) {
            foundKeys.remove(cacheKey)
            emptyKeys.remove(cacheKey)
            val entries = if (key != null) foundKeys else emptyKeys
            entries[cacheKey] = Entry(key, clock())
            while (entries.size > MAXIMUM_ENTRIES_PER_KIND) {
                entries.remove(entries.keys.first())
            }
        }
    }

    private companion object {
        const val FOUND_KEY_LIFETIME_MILLIS = 60L * 60 * 1000
        const val KEY_NOT_FOUND_LIFETIME_MILLIS = 60L * 1000
        const val MAXIMUM_ENTRIES_PER_KIND = 1000
    }
}
