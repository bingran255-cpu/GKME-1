package com.zyz4.gkme.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/**
 * 滑动板（swipe pad）：透明的「触摸板」控件，只显示外边框轮廓（方/圆可切），无旋钮、无键值。
 *
 * 相对增量输出到右摇杆（视角）：手指移动 Δ → 右摇杆推 Δ×[gain]，视角转过等量；
 * 手指停（或离手）→ 回 0，视角停在已转过位置、不回中。
 *
 * 长按（按压超过 [attackDelayMs]）触发一次攻击（[onAttackDown]，保持按住），短按不触发。
 */
class SwipePadView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val SHAPE_SQUARE = 0
        const val SHAPE_CIRCLE = 1
    }

    /** 相对增量 → 右摇杆（视角）。 */
    var onStickMoved: ((sx: Short, sy: Short) -> Unit)? = null
    var onAttackDown: (() -> Unit)? = null
    var onAttackUp: (() -> Unit)? = null
    var onReleased: (() -> Unit)? = null
    /** 双击 → 右摇杆按下（R3）按下/抬起。 */
    var onRightStickPress: (() -> Unit)? = null
    var onRightStickRelease: (() -> Unit)? = null

    /** 0 = 不启用长按攻击。 */
    var attackBit: Int = 0
    var attackDelayMs: Int = 150
    /** 相对增量灵敏度：本帧拖动像素 × 此值 = 右摇杆推量。 */
    var gain: Int = 300
    /** 外边框形状：0=方（默认，触摸板感），1=圆。 */
    var shape: Int = SHAPE_SQUARE

    private var w = 0f
    private var h = 0f
    private var padLastX = 0f
    private var padLastY = 0f
    private var touching = false
    private var attackHeld = false
    private var firstTapTime = 0L
    private var firstTapX = 0f
    private var firstTapY = 0f
    private var isDoubleClick = false

    private val handler = Handler(Looper.getMainLooper())
    private val attackRunnable = Runnable {
        if (touching && attackBit != 0) {
            attackHeld = true
            onAttackDown?.invoke()
        }
    }
    private val padResetRunnable = Runnable {
        if (touching) onStickMoved?.invoke(0, 0)
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = 0xFF88888A.toInt()
    }
    private val rect = RectF()

    override fun onSizeChanged(nw: Int, nh: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(nw, nh, oldw, oldh)
        w = nw.toFloat()
        h = nh.toFloat()
    }

    @SuppressLint("UseKtx")
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val active = touching || attackHeld
        borderPaint.alpha = if (active) 0x99 else 0x44
        if (shape == SHAPE_CIRCLE) {
            canvas.drawCircle(w / 2f, h / 2f, min(w, h) / 2f - 1f, borderPaint)
        } else {
            val r = 8f
            rect.set(2f, 2f, w - 2f, h - 2f)
            canvas.drawRoundRect(rect, r, r, borderPaint)
        }
        // 无旋钮、无键值：仅外边框轮廓（触摸板感）
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                padLastX = event.x
                padLastY = event.y
                val now = System.currentTimeMillis()
                if (now - firstTapTime < 300 && firstTapTime > 0 &&
                    hypot(event.x - firstTapX, event.y - firstTapY) < 30f) {
                    isDoubleClick = true
                    onRightStickPress?.invoke()
                    firstTapTime = 0
                } else {
                    isDoubleClick = false
                    firstTapTime = now
                    firstTapX = event.x
                    firstTapY = event.y
                }
                if (attackBit != 0) {
                    handler.removeCallbacks(attackRunnable)
                    handler.postDelayed(attackRunnable, attackDelayMs.toLong())
                }
                emitRelative(0f, 0f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touching) {
                    if (hypot(event.x - padLastX, event.y - padLastY) > 20f) firstTapTime = 0
                    emitRelative(event.x - padLastX, event.y - padLastY)
                    padLastX = event.x
                    padLastY = event.y
                    handler.removeCallbacks(padResetRunnable)
                    handler.postDelayed(padResetRunnable, 40L)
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
                if (isDoubleClick) {
                    isDoubleClick = false
                    onRightStickRelease?.invoke()
                }
                firstTapTime = 0
                touching = false
                onStickMoved?.invoke(0, 0)
                onReleased?.invoke()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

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

    /** 释放（视图被移除/布局刷新时调用）。 */
    fun release() {
        handler.removeCallbacks(attackRunnable)
        handler.removeCallbacks(padResetRunnable)
        if (attackHeld) {
            attackHeld = false
            onAttackUp?.invoke()
        }
        if (isDoubleClick) {
            isDoubleClick = false
            onRightStickRelease?.invoke()
        }
        firstTapTime = 0
        touching = false
        onStickMoved?.invoke(0, 0)
        invalidate()
    }
}
