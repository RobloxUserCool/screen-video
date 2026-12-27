package com.example.screenrecorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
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
    private lateinit var prefs: SharedPreferences
    private var panelView: LinearLayout? = null
    private var timerView: TextView? = null
    private var startedView: TextView? = null
    private var stopZoneView: View? = null
    private var recording = false
    private var startTime = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!recording) return
            timerView?.text = fmtDuration(System.currentTimeMillis() - startTime)
            handler.postDelayed(this, 250)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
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
        addStopZone()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmtDuration(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    private fun addPanel() {
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF3B3B"))
            }
        }
        val timer = TextView(this).apply {
            text = "00:00"
            setTextColor(Color.WHITE)
            textSize = 15f
        }
        val started = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#8A8A93"))
            textSize = 11f
        }
        timerView = timer
        startedView = started

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(9), 0, 0, 0)
            addView(timer)
            addView(started, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(12), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#1A1A1E"))
            }
            addView(dot, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(info)
        }
        panelView = row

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

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        row.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        val maxX = maxOf(0, resources.displayMetrics.widthPixels - row.width)
                        val maxY = maxOf(0, resources.displayMetrics.heightPixels - row.height)
                        lp.x = (startX + dx).toInt().coerceIn(0, maxX)
                        lp.y = (startY + dy).toInt().coerceIn(0, maxY)
                        wm.updateViewLayout(row, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                    } else {
                        onPanelTap()
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(row, lp)
    }

    private fun onPanelTap() {
        if (recording) return
        startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Невидимый квадрат в правом нижнем углу: тап по нему останавливает запись,
    // пока панель скрыта и не попадает в видео
    private fun addStopZone() {
        val zone = View(this).apply {
            visibility = View.GONE
            setOnClickListener {
                startService(Intent(this@FloatingService, RecorderService::class.java).apply {
                    action = RecorderService.ACTION_STOP
                })
            }
        }
        val zoneLp = WindowManager.LayoutParams(
            dp(72), dp(72),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.END }
        wm.addView(zone, zoneLp)
        stopZoneView = zone
    }

    private fun applyRecording(rec: Boolean) {
        handler.post {
            recording = rec
            if (rec) {
                startTime = System.currentTimeMillis()
                startedView?.text = "с " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(startTime))
                panelView?.visibility = View.GONE
                stopZoneView?.visibility = View.VISIBLE
                handler.removeCallbacks(tick)
                handler.post(tick)
            } else {
                handler.removeCallbacks(tick)
                timerView?.text = "00:00"
                startedView?.text = ""
                panelView?.visibility = View.VISIBLE
                stopZoneView?.visibility = View.GONE
            }
        }
    }

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "Панель записи", NotificationManager.IMPORTANCE_MIN)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        panelView?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        stopZoneView?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        panelView = null
        stopZoneView = null
        super.onDestroy()
    }
}
