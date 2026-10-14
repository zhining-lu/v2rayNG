package com.v2ray.ang.core

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.security.MessageDigest
import java.security.Provider
import java.security.SecureRandom
import java.security.SecureRandomSpi
import java.security.Security

/**
 * Makes `SHA1PRNG` behave the way the desktop JDK does, because the bundled
 * `netty-websocket-proxy` client derives its DES token from it.
 *
 * The client authenticates to the remote `swserver` with a token that is
 * `DES(password)("host:port")` in Base64, and the DES key comes from
 * `SecureRandom.getInstance("SHA1PRNG")` seeded with the shared password
 * (see `cn.wowspeeder.encryption.Base64Encrypt`). The server verifies that token with the
 * key the *desktop JDK* derives from the same password.
 *
 * Android's `SHA1PRNG` is Conscrypt's, not the JDK's, so it produces a different key from the
 * same seed. The token is therefore rejected: the server cannot decrypt it, closes the
 * WebSocket handshake without a reply, and every request through the tunnel dies with an empty
 * response while the client logs nothing above DEBUG. Registering this provider restores the
 * JDK key derivation, so both ends agree again.
 *
 * The algorithm below is the JDK's `sun.security.provider.SecureRandom`:
 * `state = SHA1(seed)`, and each output block is `SHA1(state)` followed by
 * `state = (state + block + 1) mod 2^160` with `state` read little-endian.
 */
internal object JdkCompatibleSha1Prng {

    const val PROVIDER_NAME = "V2rayNGJdkCompat"

    private const val ALGORITHM = "SHA1PRNG"

    @Volatile
    private var installed = false

    /**
     * Registers the provider ahead of the platform one. Idempotent, and safe to call from any
     * thread: the first caller installs, everyone else returns immediately.
     *
     * The resolved provider is logged because a failure here is otherwise invisible — the
     * proxy would start normally and then silently fail to authenticate against the server.
     */
    fun install() {
        if (installed) return
        synchronized(this) {
            if (installed) return

            runCatching {
                if (Security.getProvider(PROVIDER_NAME) == null) {
                    Security.insertProviderAt(CompatProvider(), 1)
                }
            }.onFailure { LogUtil.e(AppConfig.TAG, "WebSocketProxy: cannot register $PROVIDER_NAME", it) }

            installed = true

            val resolved = runCatching { SecureRandom.getInstance(ALGORITHM).provider?.name }.getOrNull()
            if (resolved == PROVIDER_NAME) {
                LogUtil.i(AppConfig.TAG, "WebSocketProxy: JDK-compatible $ALGORITHM active")
            } else {
                LogUtil.e(
                    AppConfig.TAG,
                    "WebSocketProxy: JDK-compatible $ALGORITHM not selected, resolved=$resolved; " +
                        "the remote swserver will reject the token"
                )
            }
        }
    }

    /** Factory shared by [CompatProvider] and the unit tests. */
    internal fun newSpi(): SecureRandomSpi = JdkSha1PrngSpi()
}

/**
 * The JDK's `SHA1PRNG`, byte for byte, so that a seed maps to the same stream the desktop
 * server sees. Mirrors `sun.security.provider.SecureRandom`.
 */
internal class JdkSha1PrngSpi : SecureRandomSpi() {

    private var state: ByteArray? = null
    private var remainder: ByteArray? = null
    private var remCount = 0

    override fun engineSetSeed(seed: ByteArray) {
        synchronized(this) {
            val digest = MessageDigest.getInstance(HASH)
            // A second seed supplements the first, exactly like the JDK: the state enters the
            // digest before the new seed is folded in.
            state?.let(digest::update)
            state = digest.digest(seed)
            remainder = null
            remCount = 0
        }
    }

    override fun engineNextBytes(bytes: ByteArray) {
        synchronized(this) {
            val digest = MessageDigest.getInstance(HASH)
            var index = 0
            var output = remainder
            var count = remCount

            if (count > 0 && output != null) {
                val todo = minOf(bytes.size - index, DIGEST_SIZE - count)
                for (i in 0 until todo) bytes[index + i] = output[count + i]
                for (i in 0 until todo) output[count + i] = 0
                index += todo
                count += todo
            }

            val current = state ?: digest.digest(ByteArray(DIGEST_SIZE).also { SecureRandom().nextBytes(it) })
                .also { state = it }

            while (index < bytes.size) {
                digest.update(current)
                output = digest.digest()
                addBlock(current, output)

                val todo = minOf(bytes.size - index, DIGEST_SIZE)
                for (i in 0 until todo) bytes[index + i] = output[i]
                index += todo
                count += todo
            }

            remainder = output
            remCount = count % DIGEST_SIZE
        }
    }

    override fun engineGenerateSeed(numBytes: Int): ByteArray =
        ByteArray(numBytes).also { SecureRandom().nextBytes(it) }

    /** `state = (state + block + 1) mod 2^160`, with `state` read as a little-endian integer. */
    private fun addBlock(state: ByteArray, block: ByteArray) {
        var carry = 1
        var changed = false
        for (i in state.indices) {
            val sum = (state[i].toInt() and 0xFF) + (block[i].toInt() and 0xFF) + carry
            val result = sum.toByte()
            changed = changed || state[i] != result
            state[i] = result
            carry = sum shr 8
        }
        // The JDK guarantees the state never repeats verbatim.
        if (!changed) state[0] = (state[0] + 1).toByte()
    }

    private companion object {
        const val HASH = "SHA-1"
        const val DIGEST_SIZE = 20
    }
}

/**
 * Publishes [JdkSha1PrngSpi] under `SHA1PRNG`, at position 1 so it wins over the platform
 * provider for `SecureRandom.getInstance("SHA1PRNG")`.
 */
internal class CompatProvider : Provider(
    JdkCompatibleSha1Prng.PROVIDER_NAME,
    1.0,
    "JDK compatible SHA1PRNG",
) {

    init {
        val spi = JdkSha1PrngSpi::class.java.name
        putService(object : Service(this, "SecureRandom", ALGORITHM, spi, null, null) {
            override fun newInstance(parameter: Any?): Any = JdkCompatibleSha1Prng.newSpi()
        })
    }

    private companion object {
        const val ALGORITHM = "SHA1PRNG"
    }
}
