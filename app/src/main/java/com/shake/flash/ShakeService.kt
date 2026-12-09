package com.shake.flash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.sqrt

class ShakeService : Service(), SensorEventListener {

    companion object {
        const val ACTION_STOP = "com.shake.flash.STOP"
        private const val CHANNEL_ID = "shake_flash"
        private const val NOTIF_ID = 1

        // حساسية الهزّة: ارفعها (3.2) إذا اشتغل بالخطأ، أو اخفضها (2.3) إذا احتاج هزّة قوية
        private const val THRESHOLD = 2.7f
        // أي قمم حركة متقاربة أقل من هذه المدة تُحسب هزّة واحدة
        private const val SAME_SHAKE_MS = 400L
        // أقصى مدة بين الهزّة الأولى والثانية
        private const val DOUBLE_WINDOW_MS = 1500L
        // انتظار بعد كل تشغيل/إيقاف قبل قبول هزّات جديدة
        private const val COOLDOWN_MS = 1500L

        var isRunning = false
            private set
    }

    private lateinit var sensors: SensorManager
    private lateinit var camera: CameraManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var flashId: String? = null
    private var torchOn = false

    private var lastPeak = 0L
    private var firstShake = 0L
    private var shakeCount = 0
    private var lastToggle = 0L

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == flashId) torchOn = enabled
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager

        flashId = try {
            camera.cameraIdList.firstOrNull { id ->
                val info = camera.getCameraCharacteristics(id)
                info.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK &&
                    info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            null
        }
        camera.registerTorchCallback(torchCallback, null)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        if (!isRunning) {
            isRunning = true
            // يُبقي المعالج يعمل حتى تستمر قراءة المستشعر والشاشة مطفأة
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShakeFlash::Sensor").apply {
                setReferenceCounted(false)
                acquire()
            }
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        sensors.unregisterListener(this)
        camera.unregisterTorchCallback(torchCallback)
        val id = flashId
        if (torchOn && id != null) {
            try { camera.setTorchMode(id, false) } catch (e: Exception) { }
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val force = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        if (force < THRESHOLD) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastToggle < COOLDOWN_MS) return

        // قمة قريبة من السابقة = نفس الهزّة
        val newShake = now - lastPeak > SAME_SHAKE_MS
        lastPeak = now
        if (!newShake) return

        if (shakeCount == 0 || now - firstShake > DOUBLE_WINDOW_MS) {
            shakeCount = 1
            firstShake = now
            return
        }

        // الهزّة الثانية داخل المهلة
        shakeCount = 0
        lastToggle = now
        toggleTorch()
    }

    private fun toggleTorch() {
        val id = flashId ?: return
        try {
            camera.setTorchMode(id, !torchOn)
        } catch (e: Exception) {
            // الكاميرا مستخدمة من تطبيق آخر
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "فلاش الهزّة", NotificationManager.IMPORTANCE_LOW)
            )
        }

        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), piFlags
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ShakeService::class.java).setAction(ACTION_STOP), piFlags
        )

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("فلاش الهزّة يعمل")
            .setContentText("هز الهاتف مرتين لتشغيل الفلاش أو إطفائه")
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }
}
