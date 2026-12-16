package com.aremote.camera

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import org.webrtc.CapturerObserver
import org.webrtc.JavaI420Buffer
import org.webrtc.VideoFrame
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraXFrameSource(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val observer: CapturerObserver
) {
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var executor: ExecutorService? = null

    fun start(onReady: (Throwable?) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val worker = Executors.newSingleThreadExecutor()
                executor = worker

                val useCase = ImageAnalysis.Builder()
                    .setTargetResolution(Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                useCase.setAnalyzer(worker) { image ->
                    try {
                        forwardFrame(image)
                    } catch (_: Throwable) {
                        // A malformed frame is dropped; the next CameraX frame can recover.
                    } finally {
                        image.close()
                    }
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    useCase
                )
                analysis = useCase
                onReady(null)
            } catch (error: Throwable) {
                onReady(error)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun forwardFrame(image: ImageProxy) {
        val width = image.width and -2
        val height = image.height and -2
        if (width <= 0 || height <= 0 || image.planes.size < 3) return

        val buffer = JavaI420Buffer.allocate(width, height)
        try {
            copyPlane(image.planes[0], buffer.dataY, width, height)
            copyPlane(image.planes[1], buffer.dataU, width / 2, height / 2)
            copyPlane(image.planes[2], buffer.dataV, width / 2, height / 2)

            val frame = VideoFrame(buffer, image.imageInfo.rotationDegrees, image.imageInfo.timestamp)
            observer.onFrameCaptured(frame)
            frame.release()
        } catch (error: Throwable) {
            buffer.release()
            throw error
        }
    }

    private fun copyPlane(
        plane: ImageProxy.PlaneProxy,
        output: ByteBuffer,
        width: Int,
        height: Int
    ) {
        val source = plane.buffer.duplicate()
        output.clear()
        for (row in 0 until height) {
            val rowStart = row * plane.rowStride
            for (column in 0 until width) {
                output.put(source.get(rowStart + column * plane.pixelStride))
            }
        }
        output.flip()
    }

    fun stop() {
        runCatching { provider?.unbindAll() }
        provider = null
        analysis = null
        executor?.shutdown()
        executor = null
    }
}
