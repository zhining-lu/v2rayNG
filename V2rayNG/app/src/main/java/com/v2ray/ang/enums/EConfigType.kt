package com.v2ray.ang.enums

import com.v2ray.ang.AppConfig

enum class EConfigType(val value: Int, val protocolScheme: String) {
    VMESS(1, AppConfig.VMESS),
    CUSTOM(2, AppConfig.CUSTOM),
    SHADOWSOCKS(3, AppConfig.SHADOWSOCKS),
    SOCKS(4, AppConfig.SOCKS),
    VLESS(5, AppConfig.VLESS),
    TROJAN(6, AppConfig.TROJAN),
    WIREGUARD(7, AppConfig.WIREGUARD),

    //    TUIC(8, AppConfig.TUIC),
    HYSTERIA2(9, AppConfig.HYSTERIA2),
    HYSTERIA(900, AppConfig.HYSTERIA),
    HTTP(10, AppConfig.HTTP),
    MASQUE(11, AppConfig.MASQUE),
    SOCKS_N(12, AppConfig.SOCKS_N),
    POLICYGROUP(101, AppConfig.CUSTOM),
    PROXYCHAIN(102, AppConfig.CUSTOM),
    CUSTOM_OUTBOUND(103, AppConfig.CUSTOM);

    /**
     * 下发给 Xray 内核的出站协议名。
     *
     * SOCKS-N 在应用层是独立协议（便于区分用途、参与分流与统计），但内核侧完全复用
     * `socks` 出站实现，因此协议名必须与 SOCKS 保持一致，否则内核会报 unknown protocol。
     */
    val xrayProtocol: String
        get() = if (this == SOCKS_N) SOCKS.name.lowercase() else name.lowercase()

    /** 界面展示名称。SOCKS-N 需要连字符，其余与枚举名保持一致。 */
    override fun toString(): String = if (this == SOCKS_N) "SOCKS-N" else name

    companion object {
        fun fromInt(value: Int) = entries.firstOrNull { it.value == value }
    }
}
