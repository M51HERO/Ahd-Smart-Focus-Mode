package io.github.m51hero.covenant

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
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

/**
 * A user-started, visible CameraX preview for the M2 guardian surface.
 * Face detection and automatic locking are deliberately not part of this preview yet.
 */
@Composable
fun CameraPreview(
    modifier: Modifier = Modifier,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            contentDescription = "Covenant camera preview"
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        var disposed = false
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
                        provider.unbindAll()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview)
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
            if (providerFuture?.isDone == true) {
                runCatching { providerFuture.get().unbindAll() }
            }
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
