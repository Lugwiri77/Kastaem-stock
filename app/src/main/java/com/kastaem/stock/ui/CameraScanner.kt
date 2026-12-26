package com.kastaem.stock.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.camera.core.CameraSelector
import android.util.Size
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import timber.log.Timber
import java.util.concurrent.Executors

/**
 * The phone's camera as a barcode scanner, for devices without a scan engine (Guard's
 * approach: CameraX frames, ZXing on the brightness plane).
 *
 * Two things differ from the door's QR scanner:
 *
 * - **Product barcodes are lines**, read across. A camera frame lies sideways to a phone
 *   held upright, so a frame that has no code is tried again turned a quarter.
 * - **The same product is scanned again on purpose** when counting. A code is taken once,
 *   then again only after it has left the picture ([GONE_FRAMES] frames without it) and
 *   at least [SAME_CODE_MS] later, so a can held under the lens counts once.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CameraScanner(onCode: (String) -> Unit, modifier: Modifier = Modifier) {
    // Asked once by itself when the camera first shows. Refused with "don't ask again"
    // (Android then answers no without asking), only Settings can allow it.
    var asked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberPermissionState(Manifest.permission.CAMERA) { asked = true }
    val status = permission.status
    LaunchedEffect(status) {
        if (status is PermissionStatus.Denied && !asked) permission.launchPermissionRequest()
    }
    when (status) {
        is PermissionStatus.Granted -> Box(modifier) {
            CameraPreview(onCode, Modifier.matchParentSize())
            // Where to hold the barcode: only over the camera's picture
            Box(Modifier.align(Alignment.Center).fillMaxWidth(0.8f).height(2.dp).background(Color.Red.copy(alpha = 0.7f)))
        }
        is PermissionStatus.Denied -> Denied(
            onRequest = { permission.launchPermissionRequest() },
            settingsOnly = asked && !status.shouldShowRationale,
            modifier = modifier,
        )
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val future = remember { ProcessCameraProvider.getInstance(context) }
    val analyzer = remember { ProductCodeAnalyzer(onCode) }
    LaunchedEffect(onCode) { analyzer.onCode = onCode }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
            future.addListener({
                runCatching {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                    // 1280 × 720: at the default 640 × 480 an EAN's thin bars are a pixel or two
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(
                            ResolutionSelector.Builder().setResolutionStrategy(
                                ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                            ).build(),
                        )
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(Executors.newSingleThreadExecutor(), analyzer) }
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onFailure { Timber.e(it, "Camera binding failed") }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

private class ProductCodeAnalyzer(@field:Volatile var onCode: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(
                    // No ITF: it reads part of an EAN as a code of its own. No UPC-A: the EAN-13
                    // reader gives the same bars as 13 digits (a leading 0), and Kastaem
                    // matches a 12-digit code saved either way.
                    BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_E,
                    BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.QR_CODE,
                ),
                DecodeHintType.TRY_HARDER to true,
            )
        )
    }
    private var last: String? = null
    private var lastAt = 0L
    private var emptyFrames = 0
    // A read is taken only when two frames in a row agree: a blurred frame can decode
    // to the wrong code, two seldom to the same wrong one
    private var seen: String? = null
    private var seenAt = 0L

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        val media = image.image ?: run { image.close(); return }
        try {
            val plane = media.planes[0]
            val w = media.width
            val h = media.height
            val stride = plane.rowStride
            val buf = plane.buffer
            val raw = ByteArray(buf.remaining()).also { buf.get(it) }
            // Rows may be padded: copy out exactly w × h
            val y = if (stride == w) raw else ByteArray(w * h).also { out ->
                for (r in 0 until h) System.arraycopy(raw, r * stride, out, r * w, w)
            }
            val text = decode(y, w, h) ?: decode(rotate(y, w, h), h, w)
            val now = System.currentTimeMillis()
            if (text == null) {
                emptyFrames++
                seen = null
                return
            }
            if (text != seen || now - seenAt > CONFIRM_MS) {
                seen = text
                seenAt = now
                return
            }
            seenAt = now
            val again = text == last && (emptyFrames < GONE_FRAMES || now - lastAt < SAME_CODE_MS)
            if (text == last) emptyFrames = 0
            if (!again && now - lastAt > ANY_CODE_MS) {
                last = text
                lastAt = now
                emptyFrames = 0
                onCode(text)
            }
        } catch (e: Exception) {
            Timber.w(e, "Frame not decoded")
        } finally {
            image.close()
        }
    }

    private fun decode(y: ByteArray, w: Int, h: Int): String? = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false)))).text
    } catch (_: NotFoundException) {
        null
    } finally {
        reader.reset()
    }

    /** A quarter turn clockwise */
    private fun rotate(y: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (r in 0 until h) for (c in 0 until w) out[c * h + (h - 1 - r)] = y[r * w + c]
        return out
    }

    private companion object {
        const val SAME_CODE_MS = 1_200L
        const val ANY_CODE_MS = 700L
        const val GONE_FRAMES = 4
        const val CONFIRM_MS = 800L
    }
}

@Composable
private fun Denied(onRequest: () -> Unit, settingsOnly: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val settings = {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.fromParts("package", context.packageName, null) })
    }
    // Fits the scanning box (170 dp): a line and one button
    Column(modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(
            if (settingsOnly) "Camera access is off for Kastaem Stock. Turn it on in Settings, under Permissions."
            else "Allow the camera to scan with this phone. The scanner's trigger and typing work without it.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        if (settingsOnly) Button(onClick = settings) { Text("Open settings") }
        else Button(onClick = onRequest) { Text("Allow camera") }
    }
}
