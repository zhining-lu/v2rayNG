package com.v2ray.ang.ui.mobile.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.toast
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * SOCKS-N 节点编辑页。
 *
 * 这个协议的节点描述的是内置 `netty-websocket-proxy` 客户端要连接的**远端 swserver**：
 * 地址、端口、密码就是客户端配置（原先随包分发的 `conf/config.json`）里的
 * `server` 与 `port_password`，运行时由 App 按当前节点生成，不再需要手工改文件。
 * 本地 SOCKS5 监听地址由 App 固定（见 `WebSocketProxyPlan.LOCAL_ADDRESS` /
 * `LOCAL_PORT`），内核的 socks 出站固定指向它，所以不出现在界面上。
 *
 * 因此这里没有用户名：客户端只按密码派生出与 swserver 共享的密钥，协议里不存在用户名。
 */
class ServerSocksNActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.SOCKS_N

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(
                initialConfig = initialConfig
            )
        }.apply {
            configType = serverConfigType
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormTextField(
                    label = stringResource(R.string.server_lab_remarks),
                    value = uiState.remarks,
                    onValueChange = { uiState.remarks = it },
                    isError = uiState.isRemarksError
                )
                FormTextField(
                    label = stringResource(R.string.server_lab_socks_n_address),
                    value = uiState.address,
                    onValueChange = { uiState.address = it },
                    isError = uiState.isAddressError
                )
                FormTextField(
                    label = stringResource(R.string.server_lab_socks_n_port),
                    value = uiState.port,
                    onValueChange = { uiState.port = it },
                    keyboardType = KeyboardType.Number,
                    isError = uiState.isPortError
                )
                FormTextField(
                    label = stringResource(R.string.server_lab_socks_n_password),
                    value = uiState.password,
                    onValueChange = { uiState.password = it },
                    isError = uiState.isPasswordError
                )
            }
        }
    }

    /**
     * 密码缺失时客户端无法与 swserver 握手，所以在保存时就拦下，而不是让它以一次必然失败
     * 的内核启动收场。
     */
    override fun validateCommonConfig(state: ServerUiState, config: ProfileItem): Boolean {
        if (!super.validateCommonConfig(state, config)) return false
        if (config.password.isNullOrBlank()) {
            state.isPasswordError = true
            toast(R.string.server_lab_socks_n_password)
            return false
        }
        return true
    }
}
