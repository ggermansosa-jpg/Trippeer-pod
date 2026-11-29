package ar.nuezco.tripper.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import ar.nuezco.tripper.protocol.Icons
import java.util.Calendar
import kotlin.math.min

/** Approximate drawing of what the pod is showing, decoded from the last packet sent. */
class PodPreviewView(ctx: Context) : View(ctx) {

    private var packet: ByteArray? = null
    private var connected = false
    private var night = false

    private val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3A3D44.toInt() }
    private val screen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ORANGE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = ORANGE }

    fun show(p: ByteArray?, isConnected: Boolean, isNight: Boolean) {
        packet = p; connected = isConnected; night = isNight
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val size = MeasureSpec.getSize(w).coerceAtMost((resources.displayMetrics.density * 170).toInt())
        setMeasuredDimension(size, size)
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - 4
        ring.strokeWidth = r * 0.06f
        c.drawCircle(cx, cy, r, bezel)
        c.drawCircle(cx, cy, r, ring)
        val inner = r * 0.8f
        screen.color = when {
            !connected -> 0xFF1C1D21.toInt()
            night -> 0xFF101114.toInt()
            else -> 0xFFF2F2F2.toInt()
        }
        c.drawCircle(cx, cy, inner, screen)
        val fg = if (night || !connected) Color.WHITE else 0xFF202124.toInt()
        number.color = fg

        if (!connected) {
            number.textSize = inner * 0.22f
            number.color = 0xFF8A8F99.toInt()
            c.drawText("Sin conexión", cx, cy + number.textSize / 3, number)
            return
        }
        val p = packet
        if (p == null || p.size < 20) { // the pod's own clock
            val now = Calendar.getInstance()
            number.textSize = inner * 0.42f
            number.color = ORANGE
            c.drawText("%02d:%02d".format(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE)),
                cx, cy + number.textSize / 3, number)
            return
        }
        val b = { i: Int -> p[i].toInt() and 0xFF }
        if (b(0) == 0x40 && b(1) == 0x05) {
            icon.textSize = inner * 0.8f
            c.drawText("☎", cx, cy + icon.textSize / 3, icon)
            return
        }
        if (b(0) != 0x10 || b(1) != 0x11) return
        val code = b(2)
        if (code == 0x41) { // compass
            val deg = when (b(14)) { 0x10 -> 0f; 0x50 -> 45f; 0x20 -> 90f; 0x70 -> 135f; 0x40 -> 180f
                0x80 -> 225f; 0x30 -> 270f; 0x60 -> 315f; else -> 0f }
            icon.textSize = inner * 1.0f
            c.save(); c.rotate(deg, cx, cy)
            c.drawText("↑", cx, cy + icon.textSize / 3, icon)
            c.restore()
            small.textSize = inner * 0.2f
            c.drawText("N", cx, cy - inner * 0.68f, small)
            return
        }
        // Navigation-style screen: icon on the left, number on the right, bottom line underneath.
        icon.textSize = inner * 0.75f
        c.drawText(glyph(code), cx - inner * 0.38f, cy + icon.textSize * 0.2f, icon)

        val dist = (b(3) shl 8) or b(4)
        val text = when (b(5)) {
            1 -> if (dist == 0xFFFF) "" else "$dist m"
            2 -> "%.1f km".format(dist / 10f)
            else -> ""
        }
        number.textSize = inner * 0.3f
        c.drawText(text, cx + inner * 0.38f, cy - inner * 0.05f, number)

        val bottom = when {
            b(11) == 0xFF -> ""
            b(13) == 1 -> "${(b(11) shl 8) or b(12)} m"
            b(13) == 2 -> "%.1f km".format(((b(11) shl 8) or b(12)) / 10f)
            else -> "%02d:%02d".format(b(11) and 0x3F, b(12))
        }
        small.textSize = inner * 0.24f
        c.drawText(bottom, cx + inner * 0.3f, cy + inner * 0.42f, small)
    }

    private fun glyph(code: Int): String = when (code) {
        Icons.STRAIGHT, Icons.DEPART -> "↑"
        Icons.TURN_LEFT, Icons.SHARP_LEFT -> "↰"
        Icons.TURN_RIGHT, Icons.SHARP_RIGHT -> "↱"
        Icons.SLIGHT_LEFT, Icons.KEEP_LEFT, Icons.EXIT_LEFT, Icons.FORK_LEFT -> "↖"
        Icons.SLIGHT_RIGHT, Icons.KEEP_RIGHT, Icons.EXIT_RIGHT, Icons.FORK_RIGHT -> "↗"
        Icons.UTURN, Icons.UTURN_CW -> "↶"
        Icons.DESTINATION, Icons.ROUTE_STARTED -> "⚑"
        Icons.REROUTING -> "⟳"
        Icons.LOW_BATTERY -> "▯"
        Icons.NO_DATA -> "✕"
        Icons.SPEED_ALERT, 0x40 -> "⚠"
        Icons.NONE -> ""
        in 0x31..0x3A, in 0x0A..0x13 -> "⟲"
        else -> "?"
    }

    companion object { const val ORANGE = 0xFFFF6A13.toInt() }
}
