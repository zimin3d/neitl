package com.neitl.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Lightweight 3x3 monochrome pattern lock view (zero external dependencies).
 * Emits sequence like "0-1-2-5-8" on touch release.
 */
class PatternLockView(context: Context) : View(context) {

    var onPatternComplete: ((String) -> Unit)? = null

    private val selected = mutableListOf<Int>()
    private var fingerX = 0f
    private var fingerY = 0f
    private var dragging = false
    private var errorMode = false

    private val dp = resources.displayMetrics.density
    private val dotCentersX = FloatArray(9)
    private val dotCentersY = FloatArray(9)
    private var hitRadius = 32f * dp

    private val dotIdlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7A7A7A.toInt()
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2A2A2A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4ADE80.toInt()
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4ADE80.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF87171.toInt()
        style = Paint.Style.FILL
    }
    private val errorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF87171.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun applyTheme(p: ThemePalette) {
        dotIdlePaint.color = p.textMuted
        ringPaint.color = p.border
        activePaint.color = p.accent
        linePaint.color = p.accent
        errorPaint.color = p.danger
        errorLinePaint.color = p.danger
        invalidate()
    }

    fun showError() {
        errorMode = true
        invalidate()
        postDelayed({
            errorMode = false
            selected.clear()
            invalidate()
        }, 450L)
    }

    fun clear() {
        errorMode = false
        selected.clear()
        dragging = false
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxSide = (240 * dp).toInt()
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val availW = if (wMode == MeasureSpec.UNSPECIFIED) maxSide else MeasureSpec.getSize(widthMeasureSpec)
        val availH = if (hMode == MeasureSpec.UNSPECIFIED) maxSide else MeasureSpec.getSize(heightMeasureSpec)
        val side = minOf(availW, availH, maxSide).coerceAtLeast((110 * dp).toInt())
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cellW = w / 3f
        val cellH = h / 3f
        hitRadius = (cellW.coerceAtMost(cellH) * 0.36f)
        for (i in 0 until 9) {
            dotCentersX[i] = (i % 3) * cellW + cellW / 2f
            dotCentersY[i] = (i / 3) * cellH + cellH / 2f
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lp = if (errorMode) errorLinePaint else linePaint
        val dpActive = if (errorMode) errorPaint else activePaint

        // Connecting lines
        if (selected.size >= 2) {
            for (i in 0 until selected.lastIndex) {
                val a = selected[i]
                val b = selected[i + 1]
                canvas.drawLine(dotCentersX[a], dotCentersY[a], dotCentersX[b], dotCentersY[b], lp)
            }
        }
        if (dragging && selected.isNotEmpty() && !errorMode) {
            val last = selected.last()
            canvas.drawLine(dotCentersX[last], dotCentersY[last], fingerX, fingerY, lp)
        }

        // 9 dots (scale radius cleanly on compact/landscape screens)
        val cellSize = minOf(width, height) / 3f
        val ringR = (cellSize * 0.24f).coerceAtMost(16f * dp).coerceAtLeast(8f * dp)
        val dotR = (cellSize * 0.085f).coerceAtMost(5.5f * dp).coerceAtLeast(3.5f * dp)
        for (i in 0 until 9) {
            val cx = dotCentersX[i]
            val cy = dotCentersY[i]
            val isSel = i in selected
            canvas.drawCircle(cx, cy, ringR, if (isSel) lp else ringPaint)
            canvas.drawCircle(cx, cy, if (isSel) dotR * 1.25f else dotR, if (isSel) dpActive else dotIdlePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                errorMode = false
                selected.clear()
                dragging = true
                fingerX = event.x
                fingerY = event.y
                checkHit(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                fingerX = event.x
                fingerY = event.y
                checkHit(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                invalidate()
                if (selected.isNotEmpty()) {
                    val seq = selected.joinToString("-")
                    onPatternComplete?.invoke(seq)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun checkHit(x: Float, y: Float) {
        for (i in 0 until 9) {
            if (i in selected) continue
            if (hypot((x - dotCentersX[i]).toDouble(), (y - dotCentersY[i]).toDouble()) <= hitRadius) {
                // Auto-include skipped midpoint dot (standard Android behavior)
                if (selected.isNotEmpty()) {
                    val prev = selected.last()
                    val mid = midpointDot(prev, i)
                    if (mid != -1 && mid !in selected) {
                        selected.add(mid)
                    }
                }
                selected.add(i)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                break
            }
        }
    }

    private fun midpointDot(a: Int, b: Int): Int {
        val r1 = a / 3
        val c1 = a % 3
        val r2 = b / 3
        val c2 = b % 3
        if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
            val mr = (r1 + r2) / 2
            val mc = (c1 + c2) / 2
            val m = mr * 3 + mc
            if (m != a && m != b) return m
        }
        return -1
    }
}
