package com.tas.autobuyer.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.tas.autobuyer.data.NormPoint
import com.tas.autobuyer.data.NormRect
import com.tas.autobuyer.data.PrefsStore
import com.tas.autobuyer.engine.AutomationEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_SHOW_HUD = "tas.overlay.SHOW_HUD"
        const val ACTION_HIDE_HUD = "tas.overlay.HIDE_HUD"
        const val ACTION_SHOW_CALIB = "tas.overlay.SHOW_CALIB"
    }

    private lateinit var wm: WindowManager
    private lateinit var engine: AutomationEngine
    private lateinit var store: PrefsStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var hudView: View? = null
    private var hudJob: Job? = null
    private val calibViews = mutableListOf<View>()

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        engine = AutomationEngine.getInstance(this)
        store = PrefsStore(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_HUD -> showHud()
            ACTION_HIDE_HUD -> hideHud()
            ACTION_SHOW_CALIB -> showCalibrationOverlay()
        }
        return START_NOT_STICKY
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun overlayParams(x: Int, y: Int, w: Int = WindowManager.LayoutParams.WRAP_CONTENT, h: Int = WindowManager.LayoutParams.WRAP_CONTENT) =
        WindowManager.LayoutParams(
            w, h,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    @SuppressLint("ClickableViewAccessibility")
    private fun showHud() {
        if (hudView != null) return
        val params = overlayParams(24, 180)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6121826"))
                cornerRadius = 28f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }

        val tvStatus = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "TAS AUTO BUYER"
        }
        val tvStats = TextView(this).apply {
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            text = "0 / 0 unit"
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 0)
        }
        fun miniBtn(label: String, colorHex: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 10f
            setTextColor(Color.WHITE)
            minWidth = 0; minimumWidth = 0
            minHeight = 0; minimumHeight = 0
            setPadding(18, 8, 18, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(colorHex))
                cornerRadius = 16f
            }
            setOnClickListener { onClick() }
        }

        val bStart = miniBtn("START", "#059669") { engine.start() }
        val bPause = miniBtn("PAUSE", "#D97706") { engine.pause() }
        val bResume = miniBtn("RESUME", "#2563EB") { engine.resume() }
        val bStop = miniBtn("STOP", "#DC2626") { engine.stop() }
        val bClose = miniBtn("×", "#475569") { hideHud() }

        listOf(bStart, bPause, bResume, bStop, bClose).forEach {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(4, 0, 4, 0) }
            btnRow.addView(it, lp)
        }

        container.addView(tvStatus)
        container.addView(tvStats)
        container.addView(btnRow)

        // Geser HUD agar tidak menutupi area OCR
        var startX = 0; var startY = 0
        var touchX = 0f; var touchY = 0f
        container.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y
                    touchX = ev.rawX; touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX - touchX).toInt()
                    params.y = startY + (ev.rawY - touchY).toInt()
                    wm.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        wm.addView(container, params)
        hudView = container

        hudJob = scope.launch {
            engine.snapshot.collectLatest { snap ->
                tvStatus.text = "${snap.state.label} • ${snap.statusMessage.take(32)}"
                tvStats.text = "${snap.totalBought}/${snap.targetTotal} unit | TX: ${snap.successfulTx} | Sisa: ${snap.remaining}"
                bStart.visibility = if (!snap.isRunning) View.VISIBLE else View.GONE
                bPause.visibility = if (snap.isRunning && !snap.isPaused) View.VISIBLE else View.GONE
                bResume.visibility = if (snap.isRunning && snap.isPaused) View.VISIBLE else View.GONE
            }
        }
    }

    private fun hideHud() {
        hudJob?.cancel()
        hudJob = null
        hudView?.let { runCatching { wm.removeView(it) } }
        hudView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showCalibrationOverlay() {
        clearCalibrationViews()
        val (sw, sh) = screenSize()
        val cur = store.loadCalibration()

        val pointMap = mutableMapOf(
            "MARKET" to cur.marketBtn,
            "PESAWAT" to cur.aircraftCard,
            "PLUS(+)" to cur.plusBtn,
            "BUY" to cur.buyBtn,
            "HOME" to cur.backOrHomeBtn,
            "TUTUP" to cur.closeShowcaseBtn,
            "SCRL↑" to cur.scrollStart,
            "SCRL↓" to cur.scrollEnd
        )
        val rectMap = mutableMapOf(
            "AREA HOME" to cur.homeIndicatorRect,
            "AREA MKT" to cur.marketIndicatorRect,
            "AREA QTY" to cur.qtyReadRect,
            "AREA TX" to cur.txConfirmRect,
            "AREA SHOW" to cur.showcaseRect
        )

        // Tambahkan 5 kotak OCR yang bisa digeser
        rectMap.forEach { (label, rect) ->
            val rw = (rect.width * sw).toInt().coerceAtLeast(110)
            val rh = (rect.height * sh).toInt().coerceAtLeast(70)
            val lp = overlayParams((rect.left * sw).toInt(), (rect.top * sh).toInt(), rw, rh)
            val box = TextView(this).apply {
                text = label
                textSize = 9f
                gravity = Gravity.TOP or Gravity.START
                setPadding(8, 4, 8, 4)
                setTextColor(Color.parseColor("#FEF08A"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#26FACC15"))
                    setStroke(3, Color.parseColor("#FACC15"))
                    cornerRadius = 8f
                }
            }
            var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
            box.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = lp.x; sy = lp.y; tx = ev.rawX; ty = ev.rawY; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = (sx + (ev.rawX - tx).toInt()).coerceIn(0, sw - rw)
                        lp.y = (sy + (ev.rawY - ty).toInt()).coerceIn(0, sh - rh)
                        wm.updateViewLayout(box, lp)
                        rectMap[label] = NormRect(
                            lp.x.toFloat() / sw,
                            lp.y.toFloat() / sh,
                            (lp.x + rw).toFloat() / sw,
                            (lp.y + rh).toFloat() / sh
                        )
                        true
                    }
                    else -> false
                }
            }
            wm.addView(box, lp)
            calibViews.add(box)
        }

        // Tambahkan 8 pin sentuh bundar
        val pinSize = 84
        pointMap.forEach { (label, pt) ->
            val lp = overlayParams(
                (pt.x * sw).toInt() - pinSize / 2,
                (pt.y * sh).toInt() - pinSize / 2,
                pinSize, pinSize
            )
            val pin = TextView(this).apply {
                text = label
                textSize = 8f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#CC0EA5E9"))
                    setStroke(3, Color.WHITE)
                }
            }
            var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
            pin.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = lp.x; sy = lp.y; tx = ev.rawX; ty = ev.rawY; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = sx + (ev.rawX - tx).toInt()
                        lp.y = sy + (ev.rawY - ty).toInt()
                        wm.updateViewLayout(pin, lp)
                        pointMap[label] = NormPoint(
                            ((lp.x + pinSize / 2f) / sw).coerceIn(0.01f, 0.99f),
                            ((lp.y + pinSize / 2f) / sh).coerceIn(0.01f, 0.99f)
                        )
                        true
                    }
                    else -> false
                }
            }
            wm.addView(pin, lp)
            calibViews.add(pin)
        }

        // Bilah Simpan / Batal
        val barLp = overlayParams(24, 90)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F00F172A"))
                cornerRadius = 24f
            }
        }
        val btnSave = Button(this).apply {
            text = "Simpan Kalibrasi"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#059669"))
            setOnClickListener {
                store.saveCalibration(
                    cur.copy(
                        marketBtn = pointMap.getValue("MARKET"),
                        aircraftCard = pointMap.getValue("PESAWAT"),
                        plusBtn = pointMap.getValue("PLUS(+)"),
                        buyBtn = pointMap.getValue("BUY"),
                        backOrHomeBtn = pointMap.getValue("HOME"),
                        closeShowcaseBtn = pointMap.getValue("TUTUP"),
                        scrollStart = pointMap.getValue("SCRL↑"),
                        scrollEnd = pointMap.getValue("SCRL↓"),
                        homeIndicatorRect = rectMap.getValue("AREA HOME"),
                        marketIndicatorRect = rectMap.getValue("AREA MKT"),
                        qtyReadRect = rectMap.getValue("AREA QTY"),
                        txConfirmRect = rectMap.getValue("AREA TX"),
                        showcaseRect = rectMap.getValue("AREA SHOW"),
                        isCalibrated = true
                    )
                )
                clearCalibrationViews()
            }
        }
        val btnCancel = Button(this).apply {
            text = "Batal"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#64748B"))
            setOnClickListener { clearCalibrationViews() }
        }
        bar.addView(btnSave)
        bar.addView(btnCancel)
        wm.addView(bar, barLp)
        calibViews.add(bar)
    }

    private fun clearCalibrationViews() {
        calibViews.forEach { runCatching { wm.removeView(it) } }
        calibViews.clear()
    }

    override fun onDestroy() {
        hideHud()
        clearCalibrationViews()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
