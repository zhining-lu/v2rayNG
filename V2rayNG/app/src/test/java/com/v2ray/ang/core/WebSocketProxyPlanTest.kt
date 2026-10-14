package com.v2ray.ang.core

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * WebSocketProxyPlan 的单元测试。
 *
 * 覆盖 WebSocketProxyManager 中不依赖 Android 与 Netty 的确定性部分：
 * 是否需要运行内置代理、绑定哪些本地端口，以及运行时文件布局。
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
}
