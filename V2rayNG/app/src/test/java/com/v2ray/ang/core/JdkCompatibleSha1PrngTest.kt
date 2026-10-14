package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * The bundled websocket proxy authenticates with a DES token whose key the desktop server
 * derives from `SHA1PRNG`. These cases pin the exact stream, so a regression that silently
 * breaks every request through the tunnel fails here instead of on a device.
 *
 * The expected values were produced by the JDK (`SecureRandom.getInstance("SHA1PRNG")` seeded
 * with the password, `KeyGenerator.getInstance("DES")`), and the DES tokens by the same token
 * computation `cn.wowspeeder.encryption.Base64Encrypt` performs.
 */
class JdkCompatibleSha1PrngTest {

    @Test
    fun `seeded stream matches the jdk for 889900`() {
        assertEquals("55f204bc8827d404", seededHex("889900"))
    }

    @Test
    fun `seeded stream matches the jdk for abc`() {
        assertEquals("0d3ced9bec10a777", seededHex("abc"))
    }

    @Test
    fun `seeded stream matches the jdk for test1234`() {
        assertEquals("3d3b92f242033365", seededHex("test1234"))
    }

    @Test
    fun `token matches the jdk for a short target`() {
        assertEquals("HYmOlHT2faEvz0nFCI3cUQ==", token("889900", "1.1.1.1:80"))
    }

    @Test
    fun `token matches the jdk for a domain target`() {
        assertEquals("+Vxr47mJDakjFSD9Yk+U9i/PScUIjdxR", token("889900", "www.gstatic.com:80"))
    }

    @Test
    fun `token matches the jdk across des block boundaries`() {
        assertEquals(
            "ktxxP7puA+kU+ZW56HWjKzCmvjmLmLtVbJwU8WmH9CKIo+WTIV7CgQ==",
            token("889900", "verylongtargetname.example.com:80"),
        )
    }

    @Test
    fun `stream is deterministic for the same password`() {
        assertArrayEquals(rawKeyBytes("889900"), rawKeyBytes("889900"))
    }

    private fun rawKeyBytes(password: String): ByteArray {
        // Drives the SPI through the public API, the same way the bundled client does once the
        // provider is installed.
        val random = SecureRandom.getInstance("SHA1PRNG", CompatProvider())
        random.setSeed(password.toByteArray(Charsets.UTF_8))
        return ByteArray(DES_KEY_BYTES).also(random::nextBytes)
    }

    private fun seededHex(password: String): String =
        rawKeyBytes(password).joinToString("") { "%02x".format(it) }

    /** The token exactly as the bundled client builds it: DES/ECB/PKCS5 then Base64. */
    private fun token(password: String, target: String): String {
        // Parity is irrelevant to DES, so the raw stream is used as the key directly.
        val key = SecretKeySpec(rawKeyBytes(password), "DES")
        val cipher = Cipher.getInstance("DES")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return Base64.getEncoder().encodeToString(cipher.doFinal(target.toByteArray(Charsets.UTF_8)))
    }

    private companion object {
        const val DES_KEY_BYTES = 8
    }
}
