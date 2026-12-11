package com.example.poolaimassist

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val TAG = "PoolAimAssist"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "pool_aim_assist_channel"
    }

    private var windowManager: WindowManager? = null
    private var overlayView: OverlayView? = null
    private var controlPanelView: ControlPanelView? = null
    private var calibrationOverlay: CalibrationOverlay? = null
    private var mediaProjection: MediaProjection? = null
    private var captureEngine: CaptureEngine? = null
    private var calibrating = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        startForeground(NOTIFICATION_ID, buildNotification())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED

        val resultData: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Log.e(TAG, "Invalid screen capture permission result")
            Toast.makeText(this, "Screen capture permission failed", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            Log.e(TAG, "Overlay permission is not granted")
            Toast.makeText(this, "Please enable Display over other apps", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val projectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

            mediaProjection =
                projectionManager.getMediaProjection(resultCode, resultData)

            mediaProjection?.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.d(TAG, "MediaProjection stopped")
                        stopSelf()
                    }
                },
                null
            )

            addOverlayWindow()
            addControlPanel()

            if (!CalibrationStore.hasCalibration(this)) {
                startCalibration()
            }

            captureEngine = CaptureEngine(
                mediaProjection = mediaProjection!!,
                onFrame = { bitmap ->
                    // Frame processing
                }
            )

            captureEngine?.start()

            Toast.makeText(this, "Aim Assist started", Toast.LENGTH_SHORT).show()
            Log.d(TAG, "Overlay service started successfully")

        } catch (e: Exception) {
            Log.e(TAG, "Error starting overlay service", e)
            Toast.makeText(
                this,
                "Overlay error: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun addOverlayWindow() {
        val wm = windowManager ?: return

        overlayView = OverlayView(this)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        params.gravity = Gravity.TOP or Gravity.START
        wm.addView(overlayView, params)

        Log.d(TAG, "Overlay window added")
    }

    private fun addControlPanel() {
        val wm = windowManager ?: return

        controlPanelView = ControlPanelView(
            context = this,
            onCalibrate = { startCalibration() },
            onStop = { stopSelf() }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )

        params.gravity = Gravity.TOP or Gravity.END
        params.x = 30
        params.y = 150

        wm.addView(controlPanelView, params)

        Log.d(TAG, "Control panel added")
    }

    private fun startCalibration() {
        if (calibrating) return

        calibrating = true

        val wm = windowManager ?: return

        calibrationOverlay = CalibrationOverlay(
            context = this,
            onCalibrationComplete = { points ->
                CalibrationStore.saveCalibration(this, points)

                calibrationOverlay?.let {
                    wm.removeView(it)
                }

                calibrationOverlay = null
                calibrating = false

                Toast.makeText(this, "Calibration completed", Toast.LENGTH_SHORT).show()
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        params.gravity = Gravity.TOP or Gravity.START

        wm.addView(calibrationOverlay, params)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pool Aim Assist",
                NotificationManager.IMPORTANCE_LOW
            )

            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Pool Aim Assist")
                .setContentText("Aim Assist is running")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Pool Aim Assist")
                .setContentText("Aim Assist is running")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build()
        }
    }

    override fun onDestroy() {
        super.onDestroy()

        try {
            captureEngine?.stop()
            captureEngine = null

            calibrationOverlay?.let {
                windowManager?.removeView(it)
            }

            controlPanelView?.let {
                windowManager?.removeView(it)
            }

            overlayView?.let {
                windowManager?.removeView(it)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error removing overlay views", e)
        }

        calibrationOverlay = null
        controlPanelView = null
        overlayView = null

        mediaProjection?.stop()
        mediaProjection = null

        Log.d(TAG, "Overlay service destroyed")
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
