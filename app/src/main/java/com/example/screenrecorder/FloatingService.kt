package com.example.screenrecorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        private const val CHANNEL_ID = "panel"
        private const val NOTIF_ID = 2
        private const val PREFS = "panel_prefs"
        private var instance: FloatingService? = null

        fun setRecording(recording: Boolean) {
            instance?.applyRecording(recording)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var label: TextView? = null
    private var recording = false
    private var lastStart = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Панель записи активна")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        addPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addPanel() {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#1A1A1E"))
            cornerRadius = dp(20).toFloat()
        }
        val startText = TextView(this).apply {
            text = "● Старт"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(14), dp(8), dp(12), dp(8))
        }
        val timeText = TextView(this).apply {
            text = "--:--"
            setTextColor(Color.parseColor("#8A8A93"))
            textSize = 11f
            setPadding(0, 0, dp(14), 0)
        }
        label = timeText
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            addView(startText)
            addView(timeText)
        }
        root = layout

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", dp(16))
            y = prefs.getInt("y", dp(200))
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        layout.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        lp.x = clampX((startX + dx).toInt())
                        lp.y = clampY((startY + dy).toInt())
                        wm.updateViewLayout(layout, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                    } else {
                        onPanelClick()
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(layout, lp)
    }

    private fun clampX(x: Int): Int {
        val max = resources.displayMetrics.widthPixels - (root?.width ?: 0)
        return x.coerceIn(0, maxOf(0, max))
    }

    private fun clampY(y: Int): Int {
        val max = resources.displayMetrics.heightPixels - (root?.height ?: 0)
        return y.coerceIn(0, maxOf(0, max))
    }

    private fun onPanelClick() {
        if (recording) return
        startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun applyRecording(rec: Boolean) {
        handler.post {
            recording = rec
            val layout = root ?: return@post
            if (rec) {
                lastStart = System.currentTimeMillis()
                layout.visibility = View.GONE
            } else {
                label?.text = if (lastStart > 0)
                    "с " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastStart))
                else "--:--"
                layout.visibility = View.VISIBLE
            }
        }
    }

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "Панель записи", NotificationManager.IMPORTANCE_MIN)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    override fun onDestroy() {
        instance = null
        root?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        root = null
        super.onDestroy()
    }
}
