package com.smc.overlay

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** ฟังคำเรียก "น้องเลขา" ตลอด แม้ไม่ได้สแกน */
class WakeService : Service() {
    companion object {
        @Volatile var appVisible = false
        /** เรียกตอนแอปอยู่บนจอเท่านั้น (ข้อกำหนดของ Android) */
        fun ensure(c: Context) {
            if (!WakeWord.trained(c) || c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try { c.startForegroundService(Intent(c, WakeService::class.java)) } catch (_: Throwable) { }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var girl: View? = null
    private val wm by lazy { getSystemService(WindowManager::class.java) }

    /** โชว์ตัวน้องตอนฟังหรือพูด (ตอนสแกน CaptureService เป็นคนโชว์) */
    private val tick = object : Runnable {
        override fun run() {
            val show = Voice.busy() && !appVisible && !CaptureService.active && Settings.canDrawOverlays(this@WakeService)
            if (show && girl == null) {
                val d = resources.displayMetrics.density
                val lp = WindowManager.LayoutParams((240 * d).toInt(), (320 * d).toInt(),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT)
                lp.gravity = Gravity.BOTTOM or Gravity.END
                lp.alpha = 0.8f
                try { AssistantView(this@WakeService).let { wm.addView(it, lp); girl = it } } catch (_: Throwable) { }
            } else if (!show) remove()
            main.postDelayed(this, 250)
        }
    }

    private fun remove() {
        girl?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        girl = null
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "off") { stopSelf(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("wake", "เรียกน้องเลขา", NotificationManager.IMPORTANCE_LOW))
        val off = PendingIntent.getService(this, 0, Intent(this, WakeService::class.java).setAction("off"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "wake").setContentTitle("น้องเลขากำลังรอฟังคำเรียก")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(null, "ปิดการฟัง", off).build()).build()
        try { startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        catch (_: Throwable) { stopSelf(); return START_NOT_STICKY }
        main.removeCallbacks(tick)
        main.post(tick)
        WakeWord.start(applicationContext) { main.post { Listener.start(this) } }
        return START_NOT_STICKY
    }

    /** ปัดแอปออก = ปิดน้องทั้งหมด */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (rootIntent?.component?.className == VoiceActivity::class.java.name) return
        stopService(Intent(this, CaptureService::class.java))
        stopSelf()
    }

    override fun onDestroy() {
        WakeWord.stop()
        Listener.close()
        main.removeCallbacks(tick)
        remove()
        super.onDestroy()
    }
}
