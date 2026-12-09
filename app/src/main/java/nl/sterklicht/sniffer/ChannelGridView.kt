package nl.sterklicht.sniffer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 512 DMX-kanalen als raster, zoals het tabblad Uitvoer van Sterklicht:
 * kanaalnummer linksboven, waarde rechtsonder, gele vulling van onder naar boven.
 * Net veranderde kanalen krijgen een gele rand; het gekozen kanaal een witte.
 */
class ChannelGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var values: ByteArray = ByteArray(ArtNet.CHANNELS)
    var changedAt: LongArray = LongArray(ArtNet.CHANNELS)
    var now: Long = 0L
    /** Aantal kanalen in het laatste pakket; daarboven grijs. */
    var length: Int = 0
    var percent: Boolean = true
    var selected: Int = -1
    var onChannelTap: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val gap = 3 * d
    private val cellH = 40 * d
    private val radius = 5 * d
    private var cols = 16

    private val cBg = context.getColor(R.color.bg)
    private val cLine = context.getColor(R.color.line)
    private val cFill = context.getColor(R.color.yellow_dim)
    private val cYellow = context.getColor(R.color.yellow)
    private val cMuted = context.getColor(R.color.muted)
    private val cText = context.getColor(R.color.text)
    private val cOff = context.getColor(R.color.panel)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cFill }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val chPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10 * resources.displayMetrics.scaledDensity
        color = cMuted
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14 * resources.displayMetrics.scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }
    private val rect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        cols = columnsFor(w)
        val rows = ceil(ArtNet.CHANNELS / cols.toDouble()).toInt()
        val h = (rows * cellH + (rows - 1) * gap).roundToInt()
        setMeasuredDimension(w, h)
    }

    /** Zoveel kolommen dat elk vakje minstens 42 dp breed is: 32, 24, 16 of 8. */
    private fun columnsFor(width: Int): Int {
        for (c in intArrayOf(32, 24, 16)) {
            if ((width - (c - 1) * gap) / c >= 42 * d) return c
        }
        return 8
    }

    private fun cellWidth() = (width - (cols - 1) * gap) / cols

    override fun onDraw(canvas: Canvas) {
        val cw = cellWidth()
        val pad = 4 * d
        for (i in 0 until ArtNet.CHANNELS) {
            val col = i % cols
            val row = i / cols
            val x = col * (cw + gap)
            val y = row * (cellH + gap)
            rect.set(x, y, x + cw, y + cellH)

            val active = i < length
            val v = values[i].toInt() and 0xff
            bgPaint.color = if (active) cBg else cOff
            canvas.drawRoundRect(rect, radius, radius, bgPaint)

            if (active && v > 0) {
                val top = y + cellH * (1f - v / 255f)
                canvas.save()
                canvas.clipRect(x, top, x + cw, y + cellH)
                canvas.drawRoundRect(rect, radius, radius, fillPaint)
                canvas.restore()
            }

            val recent = active && changedAt[i] != 0L && now - changedAt[i] < CHANGED_MS
            when {
                i == selected -> {
                    strokePaint.color = cText
                    strokePaint.strokeWidth = 2 * d
                }
                recent -> {
                    strokePaint.color = cYellow
                    strokePaint.strokeWidth = 1.5f * d
                }
                else -> {
                    strokePaint.color = cLine
                    strokePaint.strokeWidth = 1 * d
                }
            }
            val inset = strokePaint.strokeWidth / 2
            rect.inset(inset, inset)
            canvas.drawRoundRect(rect, radius, radius, strokePaint)

            canvas.drawText((i + 1).toString(), x + pad, y + pad + chPaint.textSize * 0.8f, chPaint)
            if (active) {
                valPaint.color = if (v > 0) cYellow else cText
                canvas.drawText(format(v), x + cw - pad, y + cellH - pad - 1 * d, valPaint)
            }
        }
    }

    private fun format(v: Int) = if (percent) ((v * 100 + 127) / 255).toString() else v.toString()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                val cw = cellWidth()
                val col = (event.x / (cw + gap)).toInt().coerceIn(0, cols - 1)
                val row = (event.y / (cellH + gap)).toInt()
                val i = row * cols + col
                if (i in 0 until ArtNet.CHANNELS) {
                    selected = if (selected == i) -1 else i
                    onChannelTap?.invoke(selected)
                    performClick()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    companion object {
        const val CHANGED_MS = 1500L
    }
}
