package ru.yourok.torrserve.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.animation.ValueAnimator
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin

internal fun isHolidayTreeSeason(date: Calendar): Boolean {
    val day = date.get(Calendar.DAY_OF_MONTH)
    return when (date.get(Calendar.MONTH)) {
        Calendar.DECEMBER -> day >= 20
        Calendar.JANUARY -> day <= 15
        else -> false
    }
}

class HolidayTreeView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tree = polygon(41f, 12f, 61f, 43f, 53f, 43f, 70f, 66f, 60f, 66f,
        80f, 93f, 2f, 93f, 21f, 66f, 12f, 66f, 29f, 43f, 21f, 43f)
    private val star = polygon(41f, 1f, 43.7f, 6.7f, 50f, 7.6f, 45.5f, 12f,
        46.5f, 18.2f, 41f, 15.2f, 35.5f, 18.2f, 36.5f, 12f, 32f, 7.6f, 38.3f, 6.7f)
    private val wire = Path().apply {
        moveTo(29f, 38f); quadTo(39f, 47f, 54f, 43f)
        moveTo(19f, 57f); quadTo(39f, 72f, 65f, 65f)
        moveTo(12f, 79f); quadTo(40f, 96f, 70f, 80f)
    }
    private data class Light(val x: Float, val y: Float, val color: Int)
    private val lights = listOf(
        Light(35f, 39f, 0xffffe17b.toInt()), Light(49f, 44f, 0xffff698a.toInt()),
        Light(24f, 58f, 0xff8de7ff.toInt()), Light(38f, 64f, 0xffffe17b.toInt()),
        Light(55f, 66f, 0xffff698a.toInt()), Light(14f, 80f, 0xffffe17b.toInt()),
        Light(32f, 86f, 0xffff698a.toInt()), Light(51f, 88f, 0xff8de7ff.toInt()),
        Light(67f, 81f, 0xffffe17b.toInt())
    )
    private val refresh = object : Runnable {
        override fun run() {
            visibility = if (isHolidayTreeSeason(Calendar.getInstance())) VISIBLE else GONE
            postDelayed(this, 60_000)
        }
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refresh)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width / 82f, height / 104f)
        canvas.save()
        canvas.translate((width - 82f * scale) / 2f, (height - 104f * scale) / 2f)
        canvas.scale(scale, scale)
        paint.color = 0xff995e40.toInt()
        canvas.drawRect(34f, 86f, 47f, 100f, paint)
        paint.color = 0xff217957.toInt()
        canvas.drawPath(tree, paint)
        paint.color = 0xff145840.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        canvas.drawPath(tree, paint)
        paint.color = 0xff97ca9e.toInt()
        paint.strokeWidth = 1.5f
        canvas.drawPath(wire, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xffffd76f.toInt()
        canvas.drawPath(star, paint)
        val animated = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        val elapsed = SystemClock.uptimeMillis() % 2000
        lights.forEachIndexed { index, light ->
            paint.color = light.color
            paint.alpha = if (animated) {
                (191 + 64 * sin(PI * (elapsed + index * 220) / 1000)).toInt()
            } else Color.alpha(light.color)
            canvas.drawCircle(light.x, light.y, 3f, paint)
        }
        canvas.restore()
        if (animated && windowVisibility == VISIBLE && isShown) postInvalidateDelayed(40)
    }

    private fun polygon(vararg coordinates: Float) = Path().apply {
        moveTo(coordinates[0], coordinates[1])
        for (index in 2 until coordinates.size step 2) {
            lineTo(coordinates[index], coordinates[index + 1])
        }
        close()
    }
}
