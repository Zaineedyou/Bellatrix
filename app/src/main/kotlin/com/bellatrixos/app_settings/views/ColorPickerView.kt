package com.bellatrixos.app_settings.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * 2D Saturation/Value color picker square with a white-to-hue horizontal gradient
 * and a transparent-to-black vertical gradient. Calls [onSatValChanged] on drag.
 */
class SatValPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onSatValChanged: ((sat: Float, value: Float, finished: Boolean) -> Unit)? = null

    private var hue = 258f
    private var sat = 0.62f
    private var value = 0.36f

    private val density = context.resources.displayMetrics.density
    private val cornerRadius = 6f * density
    private val thumbRadius = 9f * density

    private val rect = RectF()
    private val clipPath = Path()
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        color = 0x66000000
    }
    private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0x33FFFFFF
    }

    fun setHue(newHue: Float) {
        val clamped = ((newHue % 360f) + 360f) % 360f
        if (hue == clamped) return
        hue = clamped
        rebuildSatShader()
        invalidate()
    }

    fun setSatVal(newSat: Float, newValue: Float) {
        sat = newSat.coerceIn(0f, 1f)
        value = newValue.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        rebuildSatShader()
        valPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            Color.TRANSPARENT,
            Color.BLACK,
            Shader.TileMode.CLAMP,
        )
    }

    private fun rebuildSatShader() {
        if (width <= 0) return
        val pureHue = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        satPaint.shader = LinearGradient(
            0f,
            0f,
            width.toFloat(),
            0f,
            Color.WHITE,
            pureHue,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, satPaint)
        canvas.drawRect(rect, valPaint)
        canvas.restoreToCount(save)

        val inset = 0.5f * density
        canvas.drawRoundRect(
            inset,
            inset,
            width - inset,
            height - inset,
            cornerRadius,
            cornerRadius,
            borderPaint,
        )

        val cx = (sat * width).coerceIn(thumbRadius, (width - thumbRadius).coerceAtLeast(thumbRadius))
        val cy = ((1f - value) * height).coerceIn(thumbRadius, (height - thumbRadius).coerceAtLeast(thumbRadius))
        canvas.drawCircle(cx, cy, thumbRadius, thumbOuterPaint)
        canvas.drawCircle(cx, cy, thumbRadius, thumbInnerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || width <= 0 || height <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y, finished = false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x, event.y, finished = true)
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun updateFromTouch(x: Float, y: Float, finished: Boolean) {
        sat = (x / width).coerceIn(0f, 1f)
        value = (1f - (y / height)).coerceIn(0f, 1f)
        invalidate()
        onSatValChanged?.invoke(sat, value, finished)
    }
}

/**
 * Horizontal rainbow hue slider (0°–360°) with a rounded vertical pill thumb
 * filled with the active pure hue.
 */
class HueSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onHueChanged: ((hue: Float, finished: Boolean) -> Unit)? = null

    private var hue = 258f
    private val density = context.resources.displayMetrics.density
    private val trackCorner = 5f * density
    private val thumbHalfWidth = 8f * density
    private val thumbCorner = 6f * density
    private val trackInsetY = 4f * density

    private val trackRect = RectF()
    private val thumbRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbStrokeDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = 0xAA000000.toInt()
    }
    private val thumbStrokeLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0xCCFFFFFF.toInt()
    }

    fun setHue(newHue: Float) {
        val clamped = ((newHue % 360f) + 360f) % 360f
        if (hue == clamped) return
        hue = clamped
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        trackRect.set(thumbHalfWidth, trackInsetY, w - thumbHalfWidth, h - trackInsetY)
        val colors = intArrayOf(
            Color.RED,
            Color.YELLOW,
            Color.GREEN,
            Color.CYAN,
            Color.BLUE,
            Color.MAGENTA,
            Color.RED,
        )
        trackPaint.shader = LinearGradient(
            trackRect.left,
            0f,
            trackRect.right,
            0f,
            colors,
            null,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        canvas.drawRoundRect(trackRect, trackCorner, trackCorner, trackPaint)

        val span = (trackRect.width()).coerceAtLeast(1f)
        val cx = trackRect.left + (hue / 360f).coerceIn(0f, 1f) * span
        val pad = 1.5f * density
        thumbRect.set(cx - thumbHalfWidth, pad, cx + thumbHalfWidth, height - pad)
        thumbFillPaint.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        canvas.drawRoundRect(thumbRect, thumbCorner, thumbCorner, thumbFillPaint)
        canvas.drawRoundRect(thumbRect, thumbCorner, thumbCorner, thumbStrokeDark)
        thumbRect.inset(1f * density, 1f * density)
        canvas.drawRoundRect(thumbRect, thumbCorner - density, thumbCorner - density, thumbStrokeLight)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || width <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, finished = false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x, finished = true)
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun updateFromTouch(x: Float, finished: Boolean) {
        val span = trackRect.width().coerceAtLeast(1f)
        val fraction = ((x - trackRect.left) / span).coerceIn(0f, 1f)
        hue = fraction * 360f
        invalidate()
        onHueChanged?.invoke(hue, finished)
    }
}
