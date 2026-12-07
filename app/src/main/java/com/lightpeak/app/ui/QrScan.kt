package com.lightpeak.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Only QR codes are accepted; the clipboard/manual paths remain for other formats. */
private fun qrScanOptions(): ScanOptions = ScanOptions().apply {
    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
    setPrompt("将二维码放入取景框内")
    setBeepEnabled(false)
    setOrientationLocked(false)
}

/**
 * Returns an action that opens the QR scanner. The camera permission is
 * requested on first use (when the action is invoked), never at startup; a
 * denied request is reported through [onPermissionDenied].
 */
@Composable
fun rememberQrScanAction(
    onDecoded: (String) -> Unit,
    onPermissionDenied: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val currentDecoded = rememberUpdatedState(onDecoded)
    val currentDenied = rememberUpdatedState(onPermissionDenied)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.trim()?.takeIf { it.isNotEmpty() }?.let { currentDecoded.value(it) }
    }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scanner.launch(qrScanOptions())
        } else {
            currentDenied.value()
        }
    }
    return {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) scanner.launch(qrScanOptions()) else permission.launch(Manifest.permission.CAMERA)
    }
}
