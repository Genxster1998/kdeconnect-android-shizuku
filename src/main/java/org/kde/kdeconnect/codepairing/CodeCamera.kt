/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.codepairing

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.core.content.getSystemService
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlin.math.abs
import kotlin.math.max

/** Finds the text of a QR code. */
object CodeReader {
    fun read(picture: LuminanceSource): String? = try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture))).text
    } catch (_: ReaderException) {
        null
    }
}

/**
 * Shows in [view] what the camera sees, and reads the codes in it. [onCode] and [onFailure] are called on the main
 * thread. The camera is closed as soon as this is stopped.
 */
class CodeCamera(
    context: Context,
    private val view: TextureView,
    private val onCode: (String) -> Unit,
    private val onFailure: () -> Unit
) : TextureView.SurfaceTextureListener {
    private val manager = context.getSystemService<CameraManager>()
    private var run: Run? = null

    fun start() {
        view.surfaceTextureListener = this
        if (view.isAvailable) open()
    }

    fun stop() {
        view.surfaceTextureListener = null
        close()
    }

    private fun open() {
        if (run != null) return
        val manager = manager ?: return onFailure()
        val texture = view.surfaceTexture ?: return
        try {
            val id = manager.cameraIdList.firstOrNull { manager.facing(it) == CameraCharacteristics.LENS_FACING_BACK }
                ?: manager.cameraIdList.firstOrNull()
                ?: return onFailure()
            val traits = manager.getCameraCharacteristics(id)
            val sizes = traits[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return onFailure()
            val shown = sizes.getOutputSizes(SurfaceTexture::class.java).toSet()
            // Enough for a code at arm's length, and little to read.
            val size = sizes.getOutputSizes(ImageFormat.YUV_420_888).filter { it in shown }
                .minByOrNull { abs(it.width - 1280) + abs(it.height - 720) } ?: return onFailure()
            val isSideways = (traits[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90) % 180 != 0
            fit(size, isSideways)
            texture.setDefaultBufferSize(size.width, size.height)
            run = Run(manager, id, traits, texture, size)
        } catch (e: CameraAccessException) {
            fail(e)
        } catch (e: IllegalArgumentException) {
            fail(e)
        } catch (e: SecurityException) {
            fail(e)
        }
    }

    private fun fail(problem: Exception) {
        Log.w(TAG, "The camera can't be used", problem)
        close()
        onFailure()
    }

    private fun close() {
        run?.end()
        run = null
    }

    private fun CameraManager.facing(id: String) = getCameraCharacteristics(id)[CameraCharacteristics.LENS_FACING]

    /** The picture fills the view, whichever way the phone is held. A TextureView would stretch it. */
    private fun fit(size: Size, isSideways: Boolean) {
        val width = view.width.toFloat()
        val height = view.height.toFloat()
        if (width <= 0 || height <= 0) return
        val rotation = view.display?.rotation ?: Surface.ROTATION_0
        val pictureWidth = (if (isSideways) size.height else size.width).toFloat()
        val pictureHeight = (if (isSideways) size.width else size.height).toFloat()
        val picture = RectF(0f, 0f, pictureWidth, pictureHeight).apply { offset((width - pictureWidth) / 2, (height - pictureHeight) / 2) }
        val isTurned = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val scale = if (isTurned) max(width / pictureHeight, height / pictureWidth) else max(width / pictureWidth, height / pictureHeight)
        view.setTransform(Matrix().apply {
            setRectToRect(RectF(0f, 0f, width, height), picture, Matrix.ScaleToFit.FILL)
            postScale(scale, scale, width / 2, height / 2)
            postRotate(-90f * rotation, width / 2, height / 2)
        })
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = open()

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        close()
        open()
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    /** From opening the camera to closing it. All of it happens on a thread of its own. */
    @SuppressLint("MissingPermission")
    private inner class Run(manager: CameraManager, id: String, private val traits: CameraCharacteristics, texture: SurfaceTexture, private val size: Size) :
        CameraDevice.StateCallback() {
        private val thread = HandlerThread("codes").apply { start() }
        private val handler = Handler(thread.looper)
        private val surface = Surface(texture)
        private val pictures = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        private var camera: CameraDevice? = null
        private var brightness = ByteArray(0)
        private var hasEnded = false

        init {
            pictures.setOnImageAvailableListener({ it.acquireLatestImage()?.use(::look) }, handler)
            try {
                manager.openCamera(id, this, handler)
            } catch (e: Exception) {
                end()
                throw e
            }
        }

        fun end() {
            handler.post {
                hasEnded = true
                camera?.close()
                camera = null
                pictures.close()
                surface.release()
                thread.quitSafely()
            }
        }

        private fun look(picture: Image) {
            if (hasEnded) return
            val plane = picture.planes[0]
            val needed = plane.rowStride * size.height
            if (brightness.size != needed) brightness = ByteArray(needed)
            // The last row may be shorter than the others.
            plane.buffer.get(brightness, 0, minOf(needed, plane.buffer.remaining()))
            val text = CodeReader.read(PlanarYUVLuminanceSource(brightness, plane.rowStride, size.height, 0, 0, size.width, size.height, false)) ?: return
            view.post { if (run === this) onCode(text) }
        }

        override fun onOpened(camera: CameraDevice) {
            if (hasEnded) return camera.close()
            this.camera = camera
            try {
                @Suppress("DEPRECATION") // Its replacement needs Android 9.
                camera.createCaptureSession(listOf(surface, pictures.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) = show(camera, session)

                    override fun onConfigureFailed(session: CameraCaptureSession) = give(null)
                }, handler)
            } catch (e: CameraAccessException) {
                give(e)
            } catch (e: IllegalStateException) {
                give(e)
            } catch (e: IllegalArgumentException) {
                give(e)
            }
        }

        private fun show(camera: CameraDevice, session: CameraCaptureSession) {
            if (hasEnded) return
            try {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                request.addTarget(surface)
                request.addTarget(pictures.surface)
                val focus = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                if (traits[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.contains(focus) == true) request[CaptureRequest.CONTROL_AF_MODE] = focus
                session.setRepeatingRequest(request.build(), null, handler)
            } catch (e: CameraAccessException) {
                give(e)
            } catch (e: IllegalStateException) {
                give(e)
            }
        }

        override fun onDisconnected(camera: CameraDevice) = give(null)

        override fun onError(camera: CameraDevice, error: Int) = give(null)

        private fun give(problem: Exception?) {
            Log.w(TAG, "The camera stopped", problem)
            view.post {
                if (run === this) {
                    close()
                    onFailure()
                }
            }
        }
    }

    private companion object {
        const val TAG = "CodeCamera"
    }
}
