package com.appsonar.thellmadventure.ui

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import com.appsonar.thellmadventure.render.IconPainter
import com.appsonar.thellmadventure.world.IconSpec
import kotlin.math.min

/** Small view that paints a procedural [IconSpec] icon. */
class IconView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    var spec: IconSpec? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Name of the item – the painter derives legacy icons from it. */
    var itemName: String = ""
        set(value) {
            field = value
            invalidate()
        }

    /** Golden selection frame (active "use with …" item). */
    var highlight: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** Sets icon and name in one go (a single invalidation is enough). */
    fun bind(spec: IconSpec?, name: String) {
        itemName = name
        this.spec = spec
    }

    override fun onDraw(canvas: Canvas) {
        val s = spec ?: return
        IconPainter.draw(canvas, s, itemName, min(width, height).toFloat(), highlight)
    }
}
