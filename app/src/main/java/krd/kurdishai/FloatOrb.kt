package krd.kurdishai

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * The floating assistant button that stays on top of every app (an accessibility overlay, so no extra permission).
 * Tap: the quick voice sheet opens over the current app. Hold: the full app opens. Drag: move it; it sticks to the edge.
 * It hides while the assistant works, while the app itself is open and on the lock screen.
 */
class FloatOrb(private val svc: AccessibilityService) {
    private val ui = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val store = Store(svc)
    private val size = dp(54)
    private var view: Badge? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shown = false

    /** The quick sheet is on screen (it has its own orb). */
    @Volatile var sheetOpen = false

    /** Screen off / unlocked: hide on the lock screen, come back after unlocking. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { sync() }
    }
    private var listening = false

    fun attach() {
        if (listening) return
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED) else svc.registerReceiver(screen, f)
            listening = true
        } catch (e: Exception) {
        }
        sync()
    }

    fun detach() {
        hide()
        if (listening) try { svc.unregisterReceiver(screen) } catch (e: Exception) { }
        listening = false
    }

    private fun dp(v: Int): Int = (v * svc.resources.displayMetrics.density).toInt()

    /** Shows or hides the button to match the settings and what is happening now. Main thread. */
    fun sync() {
        val locked = (svc.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        val on = (svc.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        val want = store.floatOrb && !Agent.busy && !Agent.foreground && !sheetOpen && !locked && on
        if (want == shown) return
        if (want) show() else hide()
    }

    fun hide() {
        if (!shown) return
        try { wm.removeViewImmediate(view) } catch (e: Exception) { }
        shown = false
    }

    /** After the screen turns: keep the button on its edge and inside the screen. */
    fun resnap() {
        val p = lp ?: return
        place(p)
        if (shown) try { wm.updateViewLayout(view, p) } catch (e: Exception) { }
    }

    private fun place(p: WindowManager.LayoutParams) {
        val dm = svc.resources.displayMetrics
        val y = store.orbY.let { if (it < 0) (dm.heightPixels * 0.58f).toInt() else it }
        p.y = y.coerceIn(dp(60), maxOf(dp(60), dm.heightPixels - size - dp(60)))
        p.x = if (store.orbLeft) -dp(4) else dm.widthPixels - size + dp(4)
    }

    private fun show() {
        val v = view ?: Badge(svc).also { b ->
            b.contentDescription = "زیرەکی کوردی: دەست لێبدە و قسە بکە"
            b.setOnTouchListener(Drag())
            view = b
        }
        val p = lp ?: WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.also { lp = it }
        place(p)
        v.alpha = 0f
        try {
            wm.addView(v, p)
            shown = true
            v.animate().alpha(0.94f).setDuration(220).start()
        } catch (e: Exception) {
        }
    }

    private fun open(target: Class<*>) {
        try {
            svc.startActivity(Intent(svc, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) {
        }
    }

    private inner class Drag : View.OnTouchListener {
        private val slop = ViewConfiguration.get(svc).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        private var held = false
        private val hold = Runnable {
            held = true
            view?.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            open(MainActivity::class.java)
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = lp ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    moved = false; held = false
                    v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                    ui.postDelayed(hold, 550)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        ui.removeCallbacks(hold)
                    }
                    if (moved && !held) {
                        p.x = (startX + dx).toInt()
                        p.y = (startY + dy).toInt()
                        try { wm.updateViewLayout(v, p) } catch (x: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(hold)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (moved) {
                        val w = svc.resources.displayMetrics.widthPixels
                        store.orbLeft = p.x + size / 2 < w / 2
                        store.orbY = p.y
                        place(p)
                        try { wm.updateViewLayout(v, p) } catch (x: Exception) { }
                    } else if (!held && e.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                        open(AssistActivity::class.java)
                    }
                }
            }
            return true
        }
    }

    /** The orb drawn once (no animation, so it costs no battery while it waits). */
    private class Badge(ctx: Context) : View(ctx) {
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val core = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ribbon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
        private val coreColors = intArrayOf(
            Color.parseColor("#FF9FDDFF"), Color.parseColor("#FF3F6DFF"),
            Color.parseColor("#FF0C1546"), Color.parseColor("#FF04060D")
        )
        private val coreStops = floatArrayOf(0f, 0.28f, 0.72f, 1f)

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.36f
            glow.shader = RadialGradient(cx, cy, r * 1.38f, Color.parseColor("#773F6DFF"), Color.parseColor("#003F6DFF"), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 1.38f, glow)
            core.shader = RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.45f, coreColors, coreStops, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, core)
            ribbon.strokeWidth = r * 0.06f
            ribbon.color = Color.parseColor("#B045D4FF")
            c.save(); c.rotate(-28f, cx, cy); c.drawOval(cx - r * 0.86f, cy - r * 0.26f, cx + r * 0.86f, cy + r * 0.26f, ribbon); c.restore()
            ribbon.color = Color.parseColor("#998B6CFF")
            c.save(); c.rotate(32f, cx, cy); c.drawOval(cx - r * 0.74f, cy - r * 0.42f, cx + r * 0.74f, cy + r * 0.42f, ribbon); c.restore()
            rim.strokeWidth = r * 0.06f
            rim.color = Color.parseColor("#9945D4FF")
            c.drawCircle(cx, cy, r, rim)
            shine.shader = RadialGradient(cx - r * 0.38f, cy - r * 0.42f, r * 0.3f, Color.parseColor("#CCFFFFFF"), Color.parseColor("#00FFFFFF"), Shader.TileMode.CLAMP)
            c.drawCircle(cx - r * 0.38f, cy - r * 0.42f, r * 0.3f, shine)
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
