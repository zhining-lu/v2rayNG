package com.v2ray.ang.core

import com.google.gson.JsonParser
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.logging.Level

/**
 * WebSocketProxyPlan 的单元测试。
 *
 * 覆盖 WebSocketProxyManager 中不依赖 Android 与 Netty 的确定性部分：
 * 是否需要运行内置代理、由 SOCKS-N 节点生成什么样的客户端配置、绑定哪些本地端口、
 * 运行时文件布局，以及日志级别映射。
 */
class WebSocketProxyPlanTest {

    @TempDir
    lateinit var filesDir: File

    @Test
    fun shouldRun_onlyForSocksN() {
        assertTrue(WebSocketProxyPlan.shouldRun(EConfigType.SOCKS_N))
    }

    @Test
    fun shouldRun_isFalseForEveryOtherProtocol() {
        assertFalse(WebSocketProxyPlan.shouldRun(EConfigType.SOCKS))
        assertFalse(WebSocketProxyPlan.shouldRun(EConfigType.VMESS))
        assertFalse(WebSocketProxyPlan.shouldRun(EConfigType.HTTP))
        assertFalse(WebSocketProxyPlan.shouldRun(null))
    }

    @Test
    fun buildConfJson_takesTheRemoteEndpointFromTheNodeAndTheListenerFromTheApp() {
        val json = JsonParser.parseString(WebSocketProxyPlan.buildConfJson(node())!!).asJsonObject

        assertEquals("sw.example.com", json["server"].asString)
        assertEquals("889900", json["port_password"].asJsonObject["80"].asString)
        assertEquals(WebSocketProxyPlan.LOCAL_ADDRESS, json["local_address"].asString)
        assertEquals(WebSocketProxyPlan.LOCAL_PORT, json["local_port"].asInt)
    }

    @Test
    fun buildConfJson_keepsTheCredentialsOutOfTheRemoteAddress() {
        val json = JsonParser.parseString(
            WebSocketProxyPlan.buildConfJson(node(server = "  sw.example.com  "))!!
        ).asJsonObject

        assertEquals("sw.example.com", json["server"].asString)
    }

    @Test
    fun buildConfJson_isNullWhenTheNodeCannotDescribeARemoteEndpoint() {
        assertNull(WebSocketProxyPlan.buildConfJson(node(server = null)))
        assertNull(WebSocketProxyPlan.buildConfJson(node(server = "   ")))

        assertNull(WebSocketProxyPlan.buildConfJson(node(port = null)))
        assertNull(WebSocketProxyPlan.buildConfJson(node(port = "")))
        assertNull(WebSocketProxyPlan.buildConfJson(node(port = "eighty")))
        assertNull(WebSocketProxyPlan.buildConfJson(node(port = "0")))
        assertNull(WebSocketProxyPlan.buildConfJson(node(port = "65536")))

        assertNull(WebSocketProxyPlan.buildConfJson(node(password = null)))
        assertNull(WebSocketProxyPlan.buildConfJson(node(password = "")))
    }

    @Test
    fun buildConfJson_feedsTheListenerTheClientBinds() {
        val confJson = WebSocketProxyPlan.buildConfJson(node())!!

        assertEquals(listOf(WebSocketProxyPlan.LOCAL_PORT), WebSocketProxyPlan.localListenPorts(confJson))
    }

    @Test
    fun localListenPorts_assignsOneAscendingPortPerRemotePort() {
        val ports = WebSocketProxyPlan.localListenPorts(
            """{"server":"example.com","port_password":{"443":"b","80":"a"},"local_port":18080}"""
        )

        assertEquals(listOf(18080, 18081), ports)
    }

    @Test
    fun localListenPorts_isEmptyWhenLocalPortIsMissing() {
        val ports = WebSocketProxyPlan.localListenPorts("""{"server":"example.com","port_password":{"80":"a"}}""")

        assertEquals(emptyList<Int>(), ports)
    }

    @Test
    fun localListenPorts_isEmptyForUnparsableConfig() {
        assertEquals(emptyList<Int>(), WebSocketProxyPlan.localListenPorts("not json"))
        assertEquals(emptyList<Int>(), WebSocketProxyPlan.localListenPorts("""{"local_port":"eighty"}"""))
    }

    @Test
    fun runtimeFiles_liveUnderTheDistributionDirectoryName() {
        val root = File(filesDir, "netty-websocket-proxy")

        assertEquals(root, WebSocketProxyPlan.rootDir(filesDir))
        assertEquals(File(root, "conf/config.json"), WebSocketProxyPlan.confFile(filesDir))
    }

    @Test
    fun julLevel_followsTheAppLogLevel() {
        assertEquals(Level.FINEST, WebSocketProxyPlan.julLevel("verbose"))
        assertEquals(Level.FINE, WebSocketProxyPlan.julLevel("debug"))
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel("info"))
        assertEquals(Level.SEVERE, WebSocketProxyPlan.julLevel("error"))
        assertEquals(Level.OFF, WebSocketProxyPlan.julLevel("none"))
        assertEquals(Level.OFF, WebSocketProxyPlan.julLevel("off"))
    }

    @Test
    fun julLevel_keepsTheBundledLog4j2RootLevelWhenTheAppLevelAsksForLessDetail() {
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel(null))
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel(""))
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel("warning"))
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel("WARN"))
        assertEquals(Level.INFO, WebSocketProxyPlan.julLevel("unexpected"))
        assertEquals(Level.FINE, WebSocketProxyPlan.julLevel(" Debug "))
    }

    /** 一个完整的 SOCKS-N 节点：远端 swserver 地址、端口与密码。 */
    private fun node(
        server: String? = "sw.example.com",
        port: String? = "80",
        password: String? = "889900"
    ): ProfileItem = ProfileItem.create(EConfigType.SOCKS_N).apply {
        this.server = server
        this.serverPort = port
        this.password = password
    }
}
