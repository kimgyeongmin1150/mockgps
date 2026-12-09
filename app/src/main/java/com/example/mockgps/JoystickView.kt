package com.example.mockgps

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 가상 조이스틱. 손가락 위치를 (방위각, 세기 0~1)로 바꿔서 listener에 전달.
 * 화면 위쪽 = 북쪽(0°), 오른쪽 = 동쪽(90°).
 */
class JoystickView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    /** (bearingDeg, power). 손을 떼면 power = 0 */
    var listener: ((Double, Double) -> Unit)? = null

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 0, 0, 0); style = Paint.Style.FILL
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 30, 136, 229); style = Paint.Style.FILL
    }
    private var kx = 0f
    private var ky = 0f

    private val radius get() = min(width, height) / 2f
    private val knobRadius get() = radius * 0.4f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, radius, basePaint)
        canvas.drawCircle(cx + kx, cy + ky, knobRadius, knobPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                var dx = e.x - width / 2f
                var dy = e.y - height / 2f
                val maxR = radius - knobRadius
                val dist = sqrt(dx * dx + dy * dy)
                if (dist > maxR && dist > 0f) {
                    dx = dx / dist * maxR
                    dy = dy / dist * maxR
                }
                kx = dx; ky = dy
                val power = (min(dist, maxR) / maxR).toDouble()
                val bearing = (Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())) + 360) % 360
                listener?.invoke(bearing, power)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                kx = 0f; ky = 0f
                listener?.invoke(0.0, 0.0)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
