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
 * 在板上任意位置按下，该点即为圆心；手指相对圆心的位移映射为一根摇杆（左或右，由调用方决定）
 * 的轴值（绝对位置模型）。手指停在板上时保持当前推量（GKME 侧不回中），抬手才回中。
 *
 * 满量程由 [fullScalePercent]（占板半径百分比）与 [sensitivity] 共同决定，可配出"等距"手感：
 * 手指从圆心移动 [fullScalePercent]% 板半径 + [sensitivity] 放大 = 摇杆满量程。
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
    /** 滑动灵敏度百分比，100 = 满量程 1:1。 */
    var sensitivity: Int = 100
    /** 满量程半径（占板半径%）：手指从圆心移动到此半径时摇杆到满量程（左摇杆绝对位置用）。68≈旧默认。 */
    var fullScalePercent: Int = 68
    /** 右摇杆（视角）相对增量灵敏度：本帧拖动像素 × 此值 = 右摇杆推量。300 起步，按需调。 */
    var gain: Int = 300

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
    // 右摇杆（视角）相对增量：以上一帧位置为基准，手指停即回 0、视角停。
    private var padLastX = 0f
    private var padLastY = 0f
    private val padResetRunnable = Runnable {
        if (touching && side == 1) onStickMoved?.invoke(0, 0)
    }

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
                if (side == 1) {
                    padLastX = event.x
                    padLastY = event.y
                    emitRelative(0f, 0f)
                } else {
                    emitStick(event.x - anchorX, event.y - anchorY)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touching) {
                    knobX = event.x
                    knobY = event.y
                    if (side == 1) {
                        emitRelative(event.x - padLastX, event.y - padLastY)
                        padLastX = event.x
                        padLastY = event.y
                        handler.removeCallbacks(padResetRunnable)
                        handler.postDelayed(padResetRunnable, 40L)
                    } else {
                        emitStick(event.x - anchorX, event.y - anchorY)
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(attackRunnable)
                handler.removeCallbacks(padResetRunnable)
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
        val maxD = baseRadius * ((fullScalePercent / 100f).coerceIn(0.05f, 1f))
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

    /** 右摇杆（视角）相对增量：把本帧拖动距离按 [gain] 放大驱动右摇杆；手指停即 0、视角停，继续拖才继续转。 */
    private fun emitRelative(dx: Float, dy: Float) {
        val outX = (dx * gain).toInt().coerceIn(-32768, 32767).toShort()
        val outY = (dy * gain).toInt().coerceIn(-32768, 32767).toShort()
        onStickMoved?.invoke(outX, outY)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(attackRunnable)
        handler.removeCallbacks(padResetRunnable)
    }

    /** 释放长按攻击（视图被移除/布局刷新时调用）。 */
    fun release() {
        handler.removeCallbacks(attackRunnable)
        handler.removeCallbacks(padResetRunnable)
        if (attackHeld) {
            attackHeld = false
            onAttackUp?.invoke()
        }
        touching = false
        onStickMoved?.invoke(0, 0)
        invalidate()
    }
}
