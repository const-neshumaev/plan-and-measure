package com.planmeasure.export

/** Vertical layout of a plan sheet: the drawing and the calculation rows that fit below it. */
data class PlanPageLayout(
    val visibleRows: Int,
    val rowsHeight: Float,
    val tableHeight: Float,
    val drawingHeight: Float,
)

/**
 * Splits the free height of a plan page between the drawing and the calculation table.
 *
 * The drawing keeps at least [minDrawingHeight]: the table takes the rest, and rows that still do
 * not fit are left for the next page. When not even one row fits above the minimum drawing, the
 * whole sheet goes to the drawing and every calculation moves to the next page.
 */
object PlanPageLayoutCalculator {

    fun calculate(
        availableHeight: Float,
        headingHeight: Float,
        headerHeight: Float,
        rowHeights: List<Float>,
        minDrawingHeight: Float,
        gap: Float,
    ): PlanPageLayout {
        val available = availableHeight.coerceAtLeast(0f)
        val minDrawing = minDrawingHeight.coerceAtLeast(0f)
        val maxTableHeight = (available - minDrawing - gap).coerceAtLeast(0f)
        val rowsSpace = (maxTableHeight - headingHeight - headerHeight).coerceAtLeast(0f)

        var visibleRows = 0
        var rowsHeight = 0f
        for (height in rowHeights) {
            if (rowsHeight + height > rowsSpace) break
            rowsHeight += height
            visibleRows++
        }

        val tableHeight = if (visibleRows > 0) headingHeight + headerHeight + rowsHeight else 0f
        val reserved = if (visibleRows > 0) tableHeight + gap else 0f
        return PlanPageLayout(
            visibleRows = visibleRows,
            rowsHeight = rowsHeight,
            tableHeight = tableHeight,
            drawingHeight = (available - reserved).coerceAtLeast(0f),
        )
    }
}
