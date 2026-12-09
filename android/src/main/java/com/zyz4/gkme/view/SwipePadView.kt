package com.zyz4.gkme.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/**
 * 滑动摇杆板（swipe pad）。
 *
 * 与固定摇杆不同：在板上任意位置按下，该点即为圆心；手指相对圆心的位移映射为一根摇杆
 * （左或右，由调用方决定）的轴值。松开回中。
 *
 * 长按（按压超过 [attackDelayMs]）会触发一次攻击（[onAttackDown]，保持按住），此时继续滑动
 * 不会松开攻击；手指抬起才 [onAttackUp]。短按（< 延迟）不触发攻击，避免误触。
 *
 * 本视图不关心输出到哪根摇杆：它只回调 [onStickMoved]，左右路由由调用方完成。
 */
class SwipePadView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onStickMoved: ((sx: Short, sy: Short) -> Unit)? = null
    var onAttackDown: (() -> Unit)? = null
    var onAttackUp: (() -> Unit)? = null
    var onReleased: (() -> Unit)? = null

    /** 0 = 不启用长按攻击。 */
    var attackBit: Int = 0
    /** 0=左摇杆，1=右摇杆。由布局 onLayout 从 ButtonPosition 绑定。 */
    var side: Int = 1
    /** 长按延迟（ms）。 */
    var attackDelayMs: Int = 150
    /** 滑动灵敏度百分比，100 = 手指位移满量程 1:1。 */
    var sensitivity: Int = 100

    var idleOpacity: Int = 100
    var activeOpacity: Int = 100
    var label: String = ""
    var labelMaxSizePx: Float? = null

    private var centerX = 0f
    private var centerY = 0f
    private var baseRadius = 0f
    private var knobRadius = 0f
    private var knobX = 0f
    private var knobY = 0f

    private var anchorX = 0f
    private var anchorY = 0f
    private var touching = false
    private var attackHeld = false

    private val handler = Handler(Looper.getMainLooper())
    private val attackRunnable = Runnable {
        if (touching && attackBit != 0) {
            attackHeld = true
            onAttackDown?.invoke()
            invalidate()
        }
    }

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = -0x333334 }
    private val baseStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = -0xaaaaab }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = -0x555556 }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCCCCCC.toInt(); textAlign = Paint.Align.CENTER }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
        baseRadius = min(w, h) / 2f
        knobRadius = baseRadius * 0.32f
        knobX = centerX
        knobY = centerY
    }

    @SuppressLint("UseKtx")
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val active = touching || attackHeld
        basePaint.color = if (active) -0x555556 else -0x262627
        canvas.drawCircle(centerX, centerY, baseRadius, basePaint)
        if (baseStrokePaint.strokeWidth > 0f) {
            baseStrokePaint.strokeWidth = 2f
            baseStrokePaint.color = if (active) -0x555556 else -0x333334
            canvas.drawCircle(centerX, centerY, baseRadius - 1f, baseStrokePaint)
        }
        if (touching || attackHeld) {
            knobPaint.color = -0x6699999a
            canvas.drawCircle(knobX, knobY, knobRadius, knobPaint)
        }
        if (label.isNotEmpty() && baseRadius > 0f) {
            labelPaint.color = if (touching || attackHeld) 0xFFCCCCCC.toInt() else -0x333334
            val natural = knobRadius * 1.1f
            labelPaint.textSize = labelMaxSizePx?.let { minOf(natural, it) } ?: natural
            canvas.drawText(label, centerX, centerY - (labelPaint.ascent() + labelPaint.descent()) / 2f, labelPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                anchorX = event.x
                anchorY = event.y
                knobX = event.x
                knobY = event.y
                alpha = activeOpacity.coerceIn(0, 100) / 100f
                if (attackBit != 0) {
                    handler.removeCallbacks(attackRunnable)
                    handler.postDelayed(attackRunnable, attackDelayMs.toLong())
                }
                emitStick(event.x - anchorX, event.y - anchorY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touching) {
                    knobX = event.x
                    knobY = event.y
                    emitStick(event.x - anchorX, event.y - anchorY)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(attackRunnable)
                if (attackHeld) {
                    attackHeld = false
                    onAttackUp?.invoke()
                }
                touching = false
                anchorX = centerX
                anchorY = centerY
                knobX = centerX
                knobY = centerY
                alpha = idleOpacity.coerceIn(0, 100) / 100f
                onStickMoved?.invoke(0, 0)
                onReleased?.invoke()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun emitStick(dx: Float, dy: Float) {
        val dist = hypot(dx, dy)
        val maxD = baseRadius - knobRadius
        if (dist == 0f || maxD <= 0f) {
            onStickMoved?.invoke(0, 0)
            return
        }
        val sens = (sensitivity / 100f).coerceIn(0.01f, 10f)
        val rawNorm = (dist / maxD) * sens
        val normalized = rawNorm.coerceAtMost(1f)
        val outX = (dx / dist * normalized * 32767).toInt().toShort()
        val outY = (dy / dist * normalized * 32767).toInt().toShort()
        onStickMoved?.invoke(outX, outY)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(attackRunnable)
    }

    /** 释放长按攻击（视图被移除/布局刷新时调用）。 */
    fun release() {
        handler.removeCallbacks(attackRunnable)
        if (attackHeld) {
            attackHeld = false
            onAttackUp?.invoke()
        }
        touching = false
        onStickMoved?.invoke(0, 0)
        invalidate()
    }
}
