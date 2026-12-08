package com.lightpeak.app.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.robinpcrd.cupertino.CupertinoActionSheet
import io.github.robinpcrd.cupertino.CupertinoActivityIndicator
import io.github.robinpcrd.cupertino.CupertinoText
import io.github.robinpcrd.cupertino.ExperimentalCupertinoApi
import io.github.robinpcrd.cupertino.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把文本编码成二维码位图，复用扫描用的 ZXing core。
 *
 * 容错率固定为 L（最低）：二维码只在屏幕上显示，不会经历打印、磨损或涂改，
 * 用最低容错率可以让码点更大、更易被摄像头识别。
 */
private suspend fun encodeQr(text: String, sizePx: Int = 1024): Bitmap? =
    withContext(Dispatchers.Default) {
        runCatching {
            val matrix = QRCodeWriter().encode(
                text,
                BarcodeFormat.QR_CODE,
                sizePx,
                sizePx,
                mapOf(
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                    EncodeHintType.MARGIN to 2,
                ),
            )
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    pixels[row + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
                }
            }
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

/**
 * iOS 风格底部弹出的二维码分享层（CupertinoActionSheet）。
 *
 * 分享链接含明文凭据，因此只显示二维码，不在界面或日志里重复明文。
 */
@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun QrShareSheet(
    visible: Boolean,
    text: String,
    title: String,
    message: String,
    onDismiss: () -> Unit,
) {
    val bitmap by produceState<Bitmap?>(null, text, visible) {
        if (visible) value = encodeQr(text)
    }

    CupertinoActionSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = { CupertinoText(title) },
        message = { CupertinoText(message) },
        content = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                // 二维码始终保持白底黑点，不跟随深色模式，保证对比度可扫。
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val image = bitmap
                    if (image == null) {
                        CupertinoActivityIndicator()
                    } else {
                        Image(
                            bitmap = image.asImageBitmap(),
                            contentDescription = "二维码",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None,
                        )
                    }
                }
            }
        },
        buttons = {
            cancel(onClick = onDismiss) { CupertinoText("关闭") }
        },
    )
}
