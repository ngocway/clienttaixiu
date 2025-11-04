package com.luki.screenshot

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class ScreenshotService : Service() {

    private val TAG = "ScreenshotService"

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // Configurable fields
    private lateinit var serverUrl: String
    private lateinit var fieldName: String
    private var authHeaderName: String? = null
    private var authHeaderValue: String? = null
    private var intervalMillis: Long = 10000L // Default to 10 seconds

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastCaptureTime = 0L

    private val mediaProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            Log.w(TAG, "MediaProjection stopped. Stopping service.")
            stopSelf()
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand received")

        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, "screenshot_channel")
            .setContentTitle("Screenshot Service")
            .setContentText("Starting...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .build()
        startForeground(1, notification)

        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // --- Read configurable fields from Intent --- //
        serverUrl = intent.getStringExtra("SERVER_URL") ?: ""
        fieldName = intent.getStringExtra("FIELD_NAME") ?: "screenshot"
        authHeaderName = intent.getStringExtra("AUTH_HEADER_NAME")
        authHeaderValue = intent.getStringExtra("AUTH_HEADER_VALUE")
        intervalMillis = intent.getLongExtra("INTERVAL_SECONDS", 10L) * 1000
        Log.d(TAG, "Upload interval set to ${intervalMillis / 1000} seconds.")
        // --- End --- //

        val resultCode = intent.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("DATA")
        }

        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, data)
            mediaProjection?.registerCallback(mediaProjectionCallback, handler)

            setupVirtualDisplay()

        } catch (e: Exception) {
            Log.e(TAG, "Failed to setup MediaProjection", e)
            stopSelf()
            return START_NOT_STICKY
        }

        val runningNotification = NotificationCompat.Builder(this, "screenshot_channel")
            .setContentTitle("Screenshot Service")
            .setContentText("Running...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .build()
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(1, runningNotification)

        return START_STICKY
    }

    private fun setupVirtualDisplay() {
        val metrics = Resources.getSystem().displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenCapture",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, handler
        )

        imageReader?.setOnImageAvailableListener(imageAvailableListener, handler)
    }

    private val imageAvailableListener = ImageReader.OnImageAvailableListener {
        val now = System.currentTimeMillis()
        // --- Use configurable interval --- //
        if (now - lastCaptureTime < intervalMillis) {
            it.acquireLatestImage()?.close()
            return@OnImageAvailableListener
        }
        // ----------------------------- //
        lastCaptureTime = now

        val image = it.acquireLatestImage()
        if (image != null) {
            try {
                val planes = image.planes
                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * width

                val bitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                
                Log.d(TAG, "Capture screenshot successful!")

                Thread {
                    sendScreenshot(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                }.start()

            } catch (e: Exception) {
                Log.e(TAG, "Exception while processing image", e)
            } finally {
                image.close()
            }
        }
    }

    private fun sendScreenshot(bitmap: Bitmap) {
        if (serverUrl.isEmpty()) {
            return
        }

        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        val byteArray = stream.toByteArray()

        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(fieldName, "screenshot.png", byteArray.toRequestBody("image/png".toMediaType()))
            .build()

        val requestBuilder = Request.Builder().url(serverUrl).post(requestBody)

        if (!authHeaderName.isNullOrBlank() && !authHeaderValue.isNullOrBlank()) {
            requestBuilder.addHeader(authHeaderName!!, authHeaderValue!!)
        }

        val request = requestBuilder.build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Failed to upload to '$serverUrl'. Server responded with: ${response.code} ${response.message}")
                } else {
                    Log.d(TAG, "Screenshot uploaded successfully to '$serverUrl'.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception while sending screenshot to '$serverUrl'", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.unregisterCallback(mediaProjectionCallback)
        mediaProjection?.stop()
        Log.d(TAG, "Service destroyed.")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Screenshot Service Channel"
            val descriptionText = "Channel for Screenshot Service"
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel("screenshot_channel", name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private val width: Int
        get() = Resources.getSystem().displayMetrics.widthPixels

    private val height: Int
        get() = Resources.getSystem().displayMetrics.heightPixels
}
