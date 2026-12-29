package krd.kurdishai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/** The glowing AI orb, the same idea as the web app's orb, drawn with Canvas. */
class OrbView(ctx: Context) : View(ctx) {
    companion object {
        const val IDLE = 0
        const val LISTEN = 1
        const val THINK = 2
        const val SPEAK = 3
    }

    var state = IDLE

    /** Loudness of the voice being heard, 0…1: the orb breathes with it while listening. */
    var level = 0f
        set(v) { field = field * 0.6f + v.coerceIn(0f, 1f) * 0.4f }

    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val start = System.nanoTime()

    private val cGlow = Color.parseColor("#663F6DFF")
    private val cClear = Color.parseColor("#003F6DFF")
    private val cCyan = Color.parseColor("#B045D4FF")
    private val cViolet = Color.parseColor("#998B6CFF")
    private val cRim = Color.parseColor("#9945D4FF")
    private val coreColors = intArrayOf(
        Color.parseColor("#FF9FDDFF"), Color.parseColor("#FF3F6DFF"),
        Color.parseColor("#FF0C1546"), Color.parseColor("#FF04060D")
    )
    private val coreStops = floatArrayOf(0f, 0.28f, 0.72f, 1f)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val t = (System.nanoTime() - start) / 1_000_000_000f
        val pulse = when (state) {
            LISTEN -> 1f + 0.03f * sin(t * 7f) + 0.14f * level
            SPEAK -> 1f + 0.05f * sin(t * 9f) * sin(t * 2.3f)
            THINK -> 1f + 0.035f * sin(t * 3.2f)
            else -> 1f + 0.018f * sin(t * 1.4f)
        }
        val r = min(w, h) * 0.30f * pulse

        glow.shader = RadialGradient(cx, cy, r * 1.75f, cGlow, cClear, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.75f, glow)

        core.shader = RadialGradient(cx - r * 0.35f, cy - r * 0.40f, r * 1.45f, coreColors, coreStops, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, core)

        clip.reset()
        clip.addCircle(cx, cy, r * 0.98f, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val speed = when (state) { LISTEN -> 95f; THINK -> 60f; SPEAK -> 75f; else -> 18f }
        for (k in 0 until 4) {
            ribbon.strokeWidth = r * (0.05f - k * 0.008f)
            ribbon.color = if (k % 2 == 0) cCyan else cViolet
            c.save()
            c.rotate(t * speed * (if (k % 2 == 0) 1f else -0.7f) + k * 47f, cx, cy)
            val rx = r * (0.95f - k * 0.08f)
            val ry = r * (0.22f + 0.13f * k) * (1f + 0.12f * sin(t * 1.3f + k))
            c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, ribbon)
            c.restore()
        }
        c.restore()

        rim.strokeWidth = r * 0.045f
        rim.color = cRim
        c.drawCircle(cx, cy, r, rim)

        shine.shader = RadialGradient(cx - r * 0.38f, cy - r * 0.42f, r * 0.28f,
            Color.parseColor("#CCFFFFFF"), Color.parseColor("#00FFFFFF"), Shader.TileMode.CLAMP)
        c.drawCircle(cx - r * 0.38f, cy - r * 0.42f, r * 0.28f, shine)

        postInvalidateOnAnimation()
    }
}
