package io.github.m51hero.covenant

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner

/** The manual preview consumes frames only on explicit requests. */
@Composable
internal fun CameraPreview(
    modifier: Modifier = Modifier,
    onError: (String) -> Unit,
    onCaptureChanged: (ManualFaceCapture?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            contentDescription = "Covenant camera preview"
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        var disposed = false
        val capture = ManualFaceCapture()
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        val providerFuture = if (lifecycleOwner == null) {
            null
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onError("permission_missing")
            null
        } else {
            val owner = lifecycleOwner
            ProcessCameraProvider.getInstance(context).also { future ->
                future.addListener({
                    if (disposed) return@addListener
                    try {
                        val provider = future.get()
                        capture.initialize(context.assets) { ready ->
                            if (!disposed) {
                                try {
                                    if (ready) {
                                        analysis.setAnalyzer(capture.worker, capture::analyze)
                                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
                                        onCaptureChanged(capture)
                                    } else {
                                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview)
                                    }
                                } catch (_: Exception) {
                                    onError("camera_analysis_unavailable")
                                }
                            }
                        }
                    } catch (error: Exception) {
                        onError(error.javaClass.simpleName.ifBlank { "camera_unavailable" })
                    }
                }, ContextCompat.getMainExecutor(context))
            }
        }
        if (lifecycleOwner == null) {
            onError("lifecycle_owner_missing")
        }
        onDispose {
            disposed = true
            onCaptureChanged(null)
            analysis.clearAnalyzer()
            if (providerFuture?.isDone == true) {
                runCatching { providerFuture.get().unbind(preview, analysis) }
            }
            capture.close()
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
