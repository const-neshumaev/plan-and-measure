package com.planmeasure.export

import kotlin.math.hypot

/** Axis-aligned rectangle in page coordinates used for label placement. */
data class LabelBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val centerY: Float
        get() = (top + bottom) / 2f

    fun intersects(other: LabelBox): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun contains(other: LabelBox): Boolean =
        other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom
}

/** One label to place: the wall it measures and the measured size of its text. */
data class LabelItem(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val textWidth: Float,
    val textHeight: Float,
)

/**
 * A label rectangle and whether it found a free position inside the image.
 *
 * [fits] is false when every offset collides with an already placed label or leaves the bounds.
 * The box is still returned, so the renderer can draw the label anyway: overlap is the deliberate
 * fallback for a drawing that is too dense even at the maximum image size (ADR 0029).
 */
data class LabelPlacement(val box: LabelBox, val fits: Boolean)

/**
 * Places dimension labels beside their walls without overlapping each other.
 *
 * The label keeps a fixed print size while the drawing scales, so the same algorithm serves both
 * the renderer and the image-size heuristic: [fitsAll] tells whether growing the image would help.
 */
object LabelLayout {

    private val offsets = floatArrayOf(10f, 18f, 26f, 34f)
    private const val LABEL_PADDING = 4f
    private const val MIN_WALL_LENGTH = 0.01f

    /**
     * Places every label in order; a later label avoids the boxes of earlier ones.
     *
     * Returns `null` for a degenerate wall that has no direction to offset from.
     */
    fun placeAll(items: List<LabelItem>, bounds: LabelBox? = null): List<LabelPlacement?> {
        val placed = mutableListOf<LabelBox>()
        return items.map { item ->
            val placement = place(item, placed, bounds)
            if (placement != null) placed += placement.box
            placement
        }
    }

    /** Whether every label finds a free position inside [bounds]; degenerate walls do not count. */
    fun fitsAll(items: List<LabelItem>, bounds: LabelBox): Boolean =
        placeAll(items, bounds).all { it == null || it.fits }

    private fun place(
        item: LabelItem,
        placed: List<LabelBox>,
        bounds: LabelBox?,
    ): LabelPlacement? {
        val dx = item.endX - item.startX
        val dy = item.endY - item.startY
        val length = hypot(dx, dy)
        if (length < MIN_WALL_LENGTH) return null
        var nx = -dy / length
        var ny = dx / length
        // Labels sit above horizontal walls and to the left of vertical ones: the same side as the
        // editor uses, so a printed drawing reads like the one on screen.
        if (ny > 0f) {
            nx = -nx
            ny = -ny
        }
        val width = item.textWidth + LABEL_PADDING
        val height = item.textHeight
        val midX = (item.startX + item.endX) / 2f
        val midY = (item.startY + item.endY) / 2f

        var first: LabelBox? = null
        var fallback: LabelBox? = null
        var chosen: LabelBox? = null
        offsets.forEach { offset ->
            val cx = midX + nx * offset
            val cy = midY + ny * offset
            val box = LabelBox(
                left = cx - width / 2f,
                top = cy - height / 2f,
                right = cx + width / 2f,
                bottom = cy + height / 2f,
            )
            if (first == null) first = box
            val inside = bounds == null || bounds.contains(box)
            if (inside && fallback == null) fallback = box
            if (inside && placed.none { it.intersects(box) }) {
                chosen = box
                return LabelPlacement(box, fits = true)
            }
        }
        val box = fallback ?: requireNotNull(first)
        return LabelPlacement(box, fits = false)
    }
}
