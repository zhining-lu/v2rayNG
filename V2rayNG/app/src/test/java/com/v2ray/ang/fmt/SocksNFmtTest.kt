package com.v2ray.ang.fmt

import android.util.Base64
import android.util.Log
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.MockedStatic
import org.mockito.Mockito
import org.mockito.Mockito.mockStatic
import java.util.Base64 as JavaBase64

/**
 * SocksNFmt 的单元测试。
 *
 * 解析/导出逻辑与 SocksFmt 完全一致，因此这里只覆盖 SOCKS-N 特有的部分：
 * 产出的配置类型、分享链接 scheme 前缀，以及往返解析是否保真。
 */
class SocksNFmtTest {

    companion object {
        private const val SOCKS_N_SCHEME = "socks-n://"
    }

    private lateinit var mockBase64: MockedStatic<Base64>
    private lateinit var mockLog: MockedStatic<Log>

    @BeforeEach
    fun setUp() {
        // 单元测试环境没有 Android 运行时，静态替换 Base64 / Log，与 ShadowsocksFmtTest 保持一致。
        mockLog = mockStatic(Log::class.java, Mockito.RETURNS_DEFAULTS)

        mockBase64 = mockStatic(Base64::class.java)
        mockBase64.`when`<ByteArray> {
            Base64.decode(Mockito.anyString(), Mockito.anyInt())
        }.thenAnswer { invocation ->
            val input = invocation.arguments[0] as String
            val flags = invocation.arguments[1] as Int
            val isUrlSafe = (flags and Base64.URL_SAFE) != 0
            val decoder = if (isUrlSafe) JavaBase64.getUrlDecoder() else JavaBase64.getDecoder()
            decoder.decode(input)
        }
        mockBase64.`when`<String> {
            Base64.encodeToString(Mockito.any(ByteArray::class.java), Mockito.anyInt())
        }.thenAnswer { invocation ->
            val input = invocation.arguments[0] as ByteArray
            val flags = invocation.arguments[1] as Int
            val isUrlSafe = (flags and Base64.URL_SAFE) != 0
            val noPadding = (flags and Base64.NO_PADDING) != 0
            var encoder = if (isUrlSafe) JavaBase64.getUrlEncoder() else JavaBase64.getEncoder()
            if (noPadding) {
                encoder = encoder.withoutPadding()
            }
            encoder.encodeToString(input)
        }
    }

    @AfterEach
    fun tearDown() {
        mockLog.close()
        mockBase64.close()
    }

    @Test
    fun parse_producesSocksNConfigType() {
        val config = SocksNFmt.parse("${SOCKS_N_SCHEME}user1:pass1@1.2.3.4:1080#node-a")

        assertNotNull(config)
        assertEquals(EConfigType.SOCKS_N, config!!.configType)
        assertEquals("1.2.3.4", config.server)
        assertEquals("1080", config.serverPort)
        assertEquals("user1", config.username)
        assertEquals("pass1", config.password)
        assertEquals("node-a", config.remarks)
    }

    @Test
    fun parse_withoutCredentialsLeavesUsernameAndPasswordNull() {
        val config = SocksNFmt.parse("${SOCKS_N_SCHEME}1.2.3.4:1080#node-b")

        assertNotNull(config)
        assertEquals(EConfigType.SOCKS_N, config!!.configType)
        assertEquals("1.2.3.4", config.server)
        assertNull(config.username)
        assertNull(config.password)
    }

    @Test
    fun parse_returnsNullForNonPositivePort() {
        assertNull(SocksNFmt.parse("${SOCKS_N_SCHEME}1.2.3.4:0#node-c"))
    }

    @Test
    fun toUri_producesSocksNSchemePayload() {
        val config = ProfileItem.create(EConfigType.SOCKS_N).apply {
            remarks = "node-d"
            server = "1.2.3.4"
            serverPort = "1080"
            username = "u"
            password = "p"
        }

        val payload = SocksNFmt.toUri(config)

        // 凭据以 base64 编码后写入 userInfo（与 SOCKS 一致），不应出现明文
        assertTrue(payload.endsWith("@1.2.3.4:1080#node-d"), "实际输出: $payload")
        assertFalse(payload.startsWith("u:p@"), "凭据不应以明文出现: $payload")

        val parsed = SocksNFmt.parse(EConfigType.SOCKS_N.protocolScheme + payload)
        assertNotNull(parsed)
        assertEquals("u", parsed!!.username)
        assertEquals("p", parsed.password)
        assertEquals("node-d", parsed.remarks)
    }

    @Test
    fun parseAndToUri_roundTripPreservesData() {
        val original = ProfileItem.create(EConfigType.SOCKS_N).apply {
            remarks = "round trip"
            server = "example.com"
            serverPort = "1081"
            username = "user"
            password = "p@ss"
        }

        val parsed = SocksNFmt.parse(SOCKS_N_SCHEME + SocksNFmt.toUri(original))

        assertNotNull(parsed)
        assertEquals(EConfigType.SOCKS_N, parsed!!.configType)
        assertEquals(original.server, parsed.server)
        assertEquals(original.serverPort, parsed.serverPort)
        assertEquals(original.username, parsed.username)
        assertEquals(original.password, parsed.password)
        assertEquals(original.remarks, parsed.remarks)
    }
}
