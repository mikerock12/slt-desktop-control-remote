package br.com.smellsliketech.desktopcontrolremote.ui

import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.smellsliketech.desktopcontrolremote.protocol.FrameCodec
import br.com.smellsliketech.desktopcontrolremote.protocol.QrConnectionPayload
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrScannerScreen(
    onQrScanned: (QrConnectionPayload) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val handled = remember { AtomicBoolean(false) }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var scanHint by remember { mutableStateOf("Aponte a câmera para o QR Code exibido no PC") }

    DisposableEffect(Unit) {
        onDispose { analyzerExecutor.shutdown() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }

                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    try {
                        val cameraProvider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val reader = MultiFormatReader().apply {
                            setHints(
                                mapOf(
                                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                                    DecodeHintType.TRY_HARDER to true
                                )
                            )
                        }

                        val analysis = ImageAnalysis.Builder()
                            .setTargetResolution(Size(1280, 720))
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                            decodeQrFromProxy(imageProxy, reader)?.let { raw ->
                                val payload = FrameCodec.parseQrPayload(raw)
                                if (payload != null && handled.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(ctx).execute {
                                        onQrScanned(payload)
                                    }
                                } else if (payload == null) {
                                    ContextCompat.getMainExecutor(ctx).execute {
                                        scanHint = "QR Code não reconhecido como SLT Desktop Control Remote"
                                    }
                                }
                            }
                        }

                        cameraProvider.unbindAll()
                        camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } catch (e: Exception) {
                        scanHint = "Não foi possível abrir a câmera: ${e.message}"
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            }
        )

        // Viewfinder dim overlay with cutout & orange corners
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            val boxSize = size.minDimension * 0.68f
            val left = (size.width - boxSize) / 2f
            val top = (size.height - boxSize) / 2f
            val rect = Rect(left, top, left + boxSize, top + boxSize)

            drawRect(Color.Black.copy(alpha = 0.62f))
            drawRoundRect(
                color = Color.Transparent,
                topLeft = rect.topLeft,
                size = rect.size,
                cornerRadius = CornerRadius(24.dp.toPx()),
                blendMode = BlendMode.Clear
            )

            val cornerLen = 36.dp.toPx()
            val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
            val accent = SltColors.AccentOrange

            // Top-left
            drawLine(accent, Offset(rect.left, rect.top + cornerLen), Offset(rect.left, rect.top), stroke.width, StrokeCap.Round)
            drawLine(accent, Offset(rect.left, rect.top), Offset(rect.left + cornerLen, rect.top), stroke.width, StrokeCap.Round)
            // Top-right
            drawLine(accent, Offset(rect.right - cornerLen, rect.top), Offset(rect.right, rect.top), stroke.width, StrokeCap.Round)
            drawLine(accent, Offset(rect.right, rect.top), Offset(rect.right, rect.top + cornerLen), stroke.width, StrokeCap.Round)
            // Bottom-left
            drawLine(accent, Offset(rect.left, rect.bottom - cornerLen), Offset(rect.left, rect.bottom), stroke.width, StrokeCap.Round)
            drawLine(accent, Offset(rect.left, rect.bottom), Offset(rect.left + cornerLen, rect.bottom), stroke.width, StrokeCap.Round)
            // Bottom-right
            drawLine(accent, Offset(rect.right - cornerLen, rect.bottom), Offset(rect.right, rect.bottom), stroke.width, StrokeCap.Round)
            drawLine(accent, Offset(rect.right, rect.bottom), Offset(rect.right, rect.bottom - cornerLen), stroke.width, StrokeCap.Round)
        }

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = SltColors.BgCard.copy(alpha = 0.85f),
                shape = RoundedCornerShape(12.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Voltar",
                        tint = SltColors.TextPrimary
                    )
                }
            }

            Surface(
                color = SltColors.BgCard.copy(alpha = 0.85f),
                shape = RoundedCornerShape(12.dp)
            ) {
                IconButton(onClick = {
                    val next = !torchOn
                    torchOn = next
                    camera?.cameraControl?.enableTorch(next)
                }) {
                    Icon(
                        imageVector = if (torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        contentDescription = "Lanterna",
                        tint = if (torchOn) SltColors.AccentOrange else SltColors.TextPrimary
                    )
                }
            }
        }

        // Bottom Hint Card
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 24.dp, vertical = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                color = SltColors.BgCard.copy(alpha = 0.90f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Escanear QR Code do PC",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SltColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = scanHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = SltColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

private fun decodeQrFromProxy(imageProxy: ImageProxy, reader: MultiFormatReader): String? {
    return try {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val data = ByteArray(buffer.remaining())
        buffer.get(data)
        val width = imageProxy.width
        val height = imageProxy.height
        val rowStride = plane.rowStride

        val normalized = if (rowStride == width) {
            data
        } else {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                val srcPos = y * rowStride
                if (srcPos + width <= data.size) {
                    System.arraycopy(data, srcPos, out, y * width, width)
                }
            }
            out
        }

        val source = PlanarYUVLuminanceSource(normalized, width, height, 0, 0, width, height, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val result = reader.decodeWithState(bitmap)
        result.text
    } catch (_: Exception) {
        null
    } finally {
        reader.reset()
        imageProxy.close()
    }
}
