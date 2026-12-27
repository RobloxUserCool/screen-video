package com.example.screenrecorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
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
        const val SETTINGS = "rec_settings"
        const val KEY_FPS = "fps"
        const val KEY_AUDIO = "audio"
        private var instance: FloatingService? = null

        fun setRecording(recording: Boolean) {
            instance?.applyRecording(recording)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var settings: SharedPreferences
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop }

    private var root: LinearLayout? = null
    private var rootLp: WindowManager.LayoutParams? = null
    private var rowView: LinearLayout? = null
    private var recIcon: View? = null
    private var timerView: TextView? = null
    private var startedView: TextView? = null
    private var gearView: ImageView? = null
    private var menuView: LinearLayout? = null
    private var stopZoneView: View? = null
    private var menuOpen = false
    private var recording = false
    private var startTime = 0L

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragMoved = false

    private val fpsChips = HashMap<Int, TextView>()
    private val audioChips = HashMap<String, TextView>()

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
        settings = getSharedPreferences(SETTINGS, MODE_PRIVATE)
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

    private fun roundRect(color: String, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(color))
        }

    private fun pulse(v: View) {
        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(160)
                .setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    private fun setIconSquare(square: Boolean) {
        val icon = recIcon ?: return
        val size = if (square) dp(12) else dp(11)
        icon.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
        icon.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (square) dp(2).toFloat() else dp(6).toFloat()
            setColor(Color.WHITE)
        }
        icon.requestLayout()
    }

    private fun hit(v: View, x: Float, y: Float): Boolean {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    private fun buildRow(): LinearLayout {
        val rec = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF3B3B"))
            }
        }
        val icon = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.WHITE)
            }
        }
        rec.addView(icon, FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
        recIcon = icon

        val timer = TextView(this).apply {
            text = "00:00"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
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

        val gear = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_manage)
            setColorFilter(Color.parseColor("#8A8A93"))
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        gearView = gear

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(8), dp(3))
            background = roundRect("#1A1A1E", 20)
            addView(rec, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(info)
            addView(gear, LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = dp(6) })
        }
    }

    private fun chip(label: String, onPick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = roundRect("#2A2A30", 12)
        setOnClickListener {
            pulse(this)
            onPick()
        }
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        setTextColor(Color.parseColor("#8A8A93"))
        setPadding(dp(2), dp(6), 0, dp(6))
    }

    private fun chipRow(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (i > 0) leftMargin = dp(6) })
        }
    }

    private fun pickFps(v: Int) {
        settings.edit().putInt(KEY_FPS, v).apply()
        refreshChips()
    }

    private fun pickAudio(v: String) {
        settings.edit().putString(KEY_AUDIO, v).apply()
        refreshChips()
    }

    private fun refreshChips() {
        val fps = settings.getInt(KEY_FPS, 60)
        val audio = settings.getString(KEY_AUDIO, "all") ?: "all"
        fpsChips.forEach { (v, tv) -> tv.background = roundRect(if (v == fps) "#FF3B3B" else "#2A2A30", 12) }
        audioChips.forEach { (k, tv) -> tv.background = roundRect(if (k == audio) "#FF3B3B" else "#2A2A30", 12) }
    }

    private fun buildMenu(): LinearLayout {
        val f30 = chip("30") { pickFps(30) }.also { fpsChips[30] = it }
        val f60 = chip("60") { pickFps(60) }.also { fpsChips[60] = it }
        val aOff = chip("Отключен") { pickAudio("off") }.also { audioChips["off"] = it }
        val aMic = chip("Устройство") { pickAudio("mic") }.also { audioChips["mic"] = it }
        val aSys = chip("Динамик") { pickAudio("sys") }.also { audioChips["sys"] = it }
        val aAll = chip("Все") { pickAudio("all") }.also { audioChips["all"] = it }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = roundRect("#1A1A1E", 16)
            addView(label("Кадры в секунду"))
            addView(chipRow(f30, f60))
            addView(label("Звук"))
            addView(chipRow(aOff, aMic), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) })
            addView(chipRow(aSys, aAll), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }
    }

    private fun addPanel() {
        val row = buildRow()
        rowView = row
        val menu = buildMenu()
        menu.visibility = View.GONE
        menuView = menu

        val rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(menu, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
        }
        root = rootView

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", screenW - dp(180))
            y = prefs.getInt("y", screenH - dp(130))
        }
        rootLp = lp

        rootView.setOnTouchListener { _, e -> onRootTouch(e) }
        wm.addView(rootView, lp)
        refreshChips()
    }

    private fun onRootTouch(e: MotionEvent): Boolean {
        val r = root ?: return false
        val lp = rootLp ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX
                downRawY = e.rawY
                startX = lp.x
                startY = lp.y
                dragMoved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX
                val dy = e.rawY - downRawY
                if (!dragMoved && (abs(dx) > slop || abs(dy) > slop)) dragMoved = true
                if (dragMoved) {
                    lp.x = (startX + dx).toInt().coerceIn(0, maxOf(0, resources.displayMetrics.widthPixels - r.width))
                    lp.y = (startY + dy).toInt().coerceIn(0, maxOf(0, resources.displayMetrics.heightPixels - r.height))
                    wm.updateViewLayout(r, lp)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragMoved) {
                    prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                } else {
                    handleTap(e.rawX, e.rawY)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return false
    }

    private fun handleTap(x: Float, y: Float) {
        val g = gearView
        val row = rowView
        if (g != null && hit(g, x, y)) {
            toggleMenu()
            return
        }
        if (row != null && hit(row, x, y) && !recording) {
            closeMenu()
            startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun toggleMenu() {
        if (menuOpen) closeMenu() else openMenu()
    }

    private fun openMenu() {
        val m = menuView ?: return
        menuOpen = true
        refreshChips()
        m.visibility = View.VISIBLE
        m.alpha = 0f
        m.scaleX = 0.92f
        m.scaleY = 0.92f
        m.pivotX = 0f
        m.pivotY = 0f
        m.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(260).setInterpolator(DecelerateInterpolator()).start()
        gearView?.animate()?.rotation(60f)?.setDuration(300)?.start()
        root?.post { clampIntoScreen() }
    }

    private fun closeMenu() {
        val m = menuView ?: return
        if (!menuOpen && m.visibility != View.VISIBLE) return
        menuOpen = false
        gearView?.animate()?.rotation(0f)?.setDuration(300)?.start()
        m.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(200)
            .withEndAction { if (!menuOpen) m.visibility = View.GONE }
            .start()
    }

    private fun clampIntoScreen() {
        val r = root ?: return
        val lp = rootLp ?: return
        lp.x = lp.x.coerceIn(0, maxOf(0, resources.displayMetrics.widthPixels - r.width))
        lp.y = lp.y.coerceIn(0, maxOf(0, resources.displayMetrics.heightPixels - r.height))
        wm.updateViewLayout(r, lp)
        prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
    }

    // Невидимый квадрат в правом нижнем углу: тап по нему останавливает запись.
    // Пока запись идёт, панель скрыта и в видео не попадает.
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
            val r = root ?: return@post
            if (rec) {
                menuOpen = false
                menuView?.visibility = View.GONE
                gearView?.rotation = 0f
                startTime = System.currentTimeMillis()
                startedView?.text = "с " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(startTime))
                setIconSquare(true)
                r.visibility = View.GONE
                stopZoneView?.visibility = View.VISIBLE
                handler.removeCallbacks(tick)
                handler.post(tick)
            } else {
                handler.removeCallbacks(tick)
                timerView?.text = "00:00"
                startedView?.text = ""
                setIconSquare(false)
                r.visibility = View.VISIBLE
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
        root?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        stopZoneView?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        root = null
        stopZoneView = null
        super.onDestroy()
    }
}
