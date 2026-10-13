package com.v2ray.ang.enums

import com.v2ray.ang.extension.isComplexType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * EConfigType 的协议名与类型映射测试。
 *
 * 重点覆盖 SOCKS-N：它在应用层是独立协议（独立的 value、展示名、分享 scheme），
 * 但下发给 Xray 内核时必须与 SOCKS 使用同一个协议名 `socks`，否则内核会拒绝启动。
 */
class EConfigTypeTest {

    @Test
    fun socksNDisplaysWithHyphen() {
        assertEquals("SOCKS-N", EConfigType.SOCKS_N.toString())
    }

    @Test
    fun socksNReportsSocksProtocolToXrayCore() {
        assertEquals("socks", EConfigType.SOCKS_N.xrayProtocol)
        assertEquals(
            EConfigType.SOCKS.xrayProtocol,
            EConfigType.SOCKS_N.xrayProtocol,
            "SOCKS-N 与 SOCKS 必须下发给内核同一个协议名",
        )
    }

    @Test
    fun otherProtocolsKeepNameAsXrayProtocol() {
        assertEquals("vmess", EConfigType.VMESS.xrayProtocol)
        assertEquals("vless", EConfigType.VLESS.xrayProtocol)
        assertEquals("shadowsocks", EConfigType.SHADOWSOCKS.xrayProtocol)
        assertEquals("socks", EConfigType.SOCKS.xrayProtocol)
        assertEquals("http", EConfigType.HTTP.xrayProtocol)
        assertEquals("trojan", EConfigType.TROJAN.xrayProtocol)
        assertEquals("wireguard", EConfigType.WIREGUARD.xrayProtocol)
    }

    @Test
    fun toStringStaysEqualToNameForEveryOtherProtocol() {
        EConfigType.entries
            .filter { it != EConfigType.SOCKS_N }
            .forEach { assertEquals(it.name, it.toString(), "协议 ${it.name} 的展示名应与枚举名一致") }
    }

    @Test
    fun socksNUsesItsOwnSchemeSoImportIsUnambiguous() {
        assertEquals("socks-n://", EConfigType.SOCKS_N.protocolScheme)
        assertNotEquals(
            EConfigType.SOCKS.protocolScheme,
            EConfigType.SOCKS_N.protocolScheme,
            "分享 scheme 必须独立，否则导入 socks:// 时无法区分两种协议",
        )
    }

    @Test
    fun socksNHasDistinctValue() {
        assertEquals(EConfigType.SOCKS_N, EConfigType.fromInt(12))
        assertEquals(EConfigType.MASQUE, EConfigType.fromInt(11))
        assertNotEquals(EConfigType.SOCKS.value, EConfigType.SOCKS_N.value)
        assertEquals(
            EConfigType.entries.size,
            EConfigType.entries.map { it.value }.distinct().size,
            "每个协议类型的 value 必须唯一（会随配置持久化）",
        )
    }

    @Test
    fun socksNIsNotAComplexType() {
        assertFalse(EConfigType.SOCKS_N.isComplexType())
    }
}
