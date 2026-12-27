package com.extv.player.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView

/**
 * TextView that renders a crisp black outline around text for legibility over bright channel logos.
 */
class OutlineTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private var isDrawingOutline = false

    override fun invalidate() {
        if (isDrawingOutline) return
        super.invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val fillColor = currentTextColor
        val p = paint
        val prevStyle = p.style
        val prevStrokeWidth = p.strokeWidth
        val prevJoin = p.strokeJoin

        isDrawingOutline = true
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.5f * resources.displayMetrics.density
        p.strokeJoin = Paint.Join.ROUND
        setTextColor(Color.BLACK)
        super.onDraw(canvas)

        p.style = prevStyle
        p.strokeWidth = prevStrokeWidth
        p.strokeJoin = prevJoin
        setTextColor(fillColor)
        isDrawingOutline = false
        super.onDraw(canvas)
    }
}
