package com.lightpeak.app.ui

import android.app.StatusBarManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import com.lightpeak.app.R
import com.lightpeak.app.vpn.VpnTileService

/**
 * 请求系统把「LightPeak VPN」快捷开关放进控制中心。
 *
 * 只有 Android 13（API 33）起才有公开的 requestAddTileService；
 * 更低版本由调用方提示用户手动编辑控制中心。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun requestVpnTile(context: Context, onResult: (String) -> Unit) {
    val manager = context.getSystemService(StatusBarManager::class.java)
    if (manager == null) {
        onResult("当前系统不支持自动添加，请在控制中心编辑页手动添加")
        return
    }
    manager.requestAddTileService(
        VpnTileService.component(context),
        VpnTileService.LABEL,
        Icon.createWithResource(context, R.drawable.ic_vpn_tile),
        context.mainExecutor,
    ) { result ->
        onResult(
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "已添加 VPN 开关到控制中心"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "VPN 开关已经在控制中心"
                else ->
                    "未能自动添加 VPN 开关，请在控制中心编辑页手动添加"
            },
        )
    }
}
