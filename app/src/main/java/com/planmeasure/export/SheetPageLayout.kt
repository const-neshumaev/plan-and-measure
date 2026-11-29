package com.planmeasure.export

import kotlin.math.max
import kotlin.math.min

/** Vertical layout of a sheet with an image and an optional table below it. */
data class SheetPageLayout(
    val imageHeight: Float,
    val visibleRows: Int,
    val rowsHeight: Float,
    val tableHeight: Float,
)

/**
 * Splits the free height of a sheet between an image and a table.
 *
 * The image starts at [baseShare] of the free height instead of filling the page: a photo printed
 * edge to edge wastes ink, and a drawing does not need the whole sheet to stay readable. [labelsFit]
 * grows the image until the dimension labels can be placed without overlap, because labels keep
 * their print size while the geometry between them grows. Growth stops at the width limit and at
 * the space the table needs; a photo cannot get taller without leaving the page. When labels still
 * do not fit at that point, the renderer keeps its overlap fallback (ADR 0029).
 *
 * Rows that do not fit under the image are left for the next page. When not even one row fits, the
 * whole table moves to the continuation page.
 */
object SheetPageLayoutCalculator {

    /** Multiplicative growth step: small enough to keep the image close to its minimum. */
    private const val GROWTH = 1.15f

    /** A lower bound for the sheet height that cannot be reached by repeated growth. */
    private const val MIN_GROWTH_STEP = 1f

    private const val MAX_GROWTH_STEPS = 32

    fun calculate(
        availableHeight: Float,
        contentWidth: Float,
        imageAspect: Float,
        baseShare: Float,
        minImageHeight: Float,
        headingHeight: Float,
        headerHeight: Float,
        rowHeights: List<Float>,
        gap: Float,
        labelsFit: ((Float) -> Boolean)? = null,
    ): SheetPageLayout {
        val available = availableHeight.coerceAtLeast(0f)
        val aspect = if (imageAspect > 0f) imageAspect else 1f
        val widthLimitedHeight = (contentWidth / aspect).coerceAtLeast(0f)
        val base = min(
            widthLimitedHeight,
            max(minImageHeight.coerceAtLeast(0f), available * baseShare.coerceAtLeast(0f)),
        )
        val tableMinimum = if (rowHeights.isEmpty()) {
            0f
        } else {
            gap + headingHeight + headerHeight + rowHeights.first()
        }
        val maxImageHeight = min(
            widthLimitedHeight,
            (available - tableMinimum).coerceAtLeast(0f),
        )
        var imageHeight = min(base, maxImageHeight)
        if (labelsFit != null && imageHeight < maxImageHeight && !labelsFit(imageHeight)) {
            imageHeight = grow(imageHeight, maxImageHeight, labelsFit)
        }

        val tableSpace = if (rowHeights.isEmpty()) {
            0f
        } else {
            (available - imageHeight - gap).coerceAtLeast(0f)
        }
        val rowsSpace = (tableSpace - headingHeight - headerHeight).coerceAtLeast(0f)
        var visibleRows = 0
        var rowsHeight = 0f
        for (height in rowHeights) {
            if (rowsHeight + height > rowsSpace) break
            rowsHeight += height
            visibleRows++
        }

        val tableHeight = if (visibleRows > 0) headingHeight + headerHeight + rowsHeight else 0f
        return SheetPageLayout(
            imageHeight = imageHeight,
            visibleRows = visibleRows,
            rowsHeight = rowsHeight,
            tableHeight = tableHeight,
        )
    }

    private fun grow(
        start: Float,
        limit: Float,
        labelsFit: (Float) -> Boolean,
    ): Float {
        if (limit <= start) return start
        var height = start
        repeat(MAX_GROWTH_STEPS) {
            val step = max(height * (GROWTH - 1f), MIN_GROWTH_STEP)
            height = min(height + step, limit)
            if (labelsFit(height) || height >= limit) return height
        }
        return height
    }
}
