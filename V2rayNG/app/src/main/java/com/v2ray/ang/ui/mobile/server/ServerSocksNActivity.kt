package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * SOCKS-N 节点编辑页。
 *
 * 与 [ServerSocksActivity] 逐行同构：字段、校验、保存行为完全一致，
 * 仅协议类型（[EConfigType.SOCKS_N]）不同，便于在列表/分流中区分用途。
 */
class ServerSocksNActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.SOCKS_N

    @Composable
    override fun ScreenContent() {
        val scope = rememberCoroutineScope()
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
            CommonBasicFields(uiState)
            SocksNProtocolFields(uiState)

        }
    }

    @Composable
    private fun SocksNProtocolFields(state: ServerUiState) {
        FormTextField(
            stringResource(R.string.server_lab_security4),
            state.username,
            { state.username = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_id4),
            state.password,
            { state.password = it }
        )
    }
}
