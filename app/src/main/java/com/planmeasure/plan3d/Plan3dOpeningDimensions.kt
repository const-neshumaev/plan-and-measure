package com.planmeasure.plan3d

import com.planmeasure.plans.PlanScale
import kotlin.math.abs

/** One side of an opening, named by its position inside the wall face. */
enum class Plan3dSide { TOP, BOTTOM, LEFT, RIGHT }

/** A number of an opening a tap edits: four measured sides and the two bindings (ADR 0037). */
enum class Plan3dOpeningDimension { TOP, BOTTOM, LEFT, RIGHT, OFFSET, SILL }

/** `true` for the four measured sides; `false` for the offset and the distance from the floor. */
val Plan3dOpeningDimension.isSide: Boolean
    get() = this == Plan3dOpeningDimension.TOP ||
        this == Plan3dOpeningDimension.BOTTOM ||
        this == Plan3dOpeningDimension.LEFT ||
        this == Plan3dOpeningDimension.RIGHT

fun Plan3dOpeningDimension.side(): Plan3dSide? = when (this) {
    Plan3dOpeningDimension.TOP -> Plan3dSide.TOP
    Plan3dOpeningDimension.BOTTOM -> Plan3dSide.BOTTOM
    Plan3dOpeningDimension.LEFT -> Plan3dSide.LEFT
    Plan3dOpeningDimension.RIGHT -> Plan3dSide.RIGHT
    Plan3dOpeningDimension.OFFSET, Plan3dOpeningDimension.SILL -> null
}

/**
 * The measured sides and their fit to the rectangle of an opening (ADR 0037).
 *
 * Each side keeps its own measurement, so the top and the bottom of a real window may differ. A
 * rectangle has only two free lengths, so the oldest measurement of each orientation defines the
 * size of the drawn rectangle; a later conflicting measurement stays a label and is marked as not
 * matching the drawing, exactly like a plan dimension (ADR 0012). Bindings are positions, not
 * sizes, and never change the rectangle.
 */
object Plan3dOpeningDimensions {

    /** Two values closer than this are the same measurement, whatever the number formatting is. */
    private const val VALUE_TOLERANCE = 1e-6

    /** The measured sides in a stable order; used for layout, editing and tie-breaking. */
    val sides: List<Plan3dOpeningDimension> = listOf(
        Plan3dOpeningDimension.TOP,
        Plan3dOpeningDimension.BOTTOM,
        Plan3dOpeningDimension.LEFT,
        Plan3dOpeningDimension.RIGHT,
    )

    /** Measurement stored for [dimension], or `null` for a binding and an unmeasured side. */
    fun stored(opening: Plan3dOpening, dimension: Plan3dOpeningDimension): Plan3dSideDimension? =
        dimension.side()?.let { opening.sides.dimension(it) }

    /** Stored measurement of a side in millimeters, or `null` when the side was never measured. */
    fun measuredMm(rect: Plan3dOpeningRect, dimension: Plan3dOpeningDimension): Double? =
        dimension.side()
            ?.let { rect.opening.sides.dimension(it) }
            ?.valueMm
            ?.toDoubleOrNull()

    /** The sides that actually carry a measurement; the rest follow the drawn rectangle. */
    fun measuredSides(rect: Plan3dOpeningRect): Set<Plan3dOpeningDimension> =
        sides.filterTo(mutableSetOf()) { measuredMm(rect, it) != null }

    /** Size of the drawn side [dimension] belongs to, in millimeters. */
    fun referenceMm(rect: Plan3dOpeningRect, dimension: Plan3dOpeningDimension): Double? =
        when (dimension) {
            Plan3dOpeningDimension.TOP, Plan3dOpeningDimension.BOTTOM -> rect.widthMm
            Plan3dOpeningDimension.LEFT, Plan3dOpeningDimension.RIGHT -> rect.heightMm
            Plan3dOpeningDimension.OFFSET -> rect.offsetMm
            Plan3dOpeningDimension.SILL -> rect.bottomMm
        }

    /** Value shown on the label: the measurement, or the size of the rectangle without one. */
    fun displayedMm(rect: Plan3dOpeningRect, dimension: Plan3dOpeningDimension): Double? {
        val reference = referenceMm(rect, dimension) ?: return null
        val measured = dimension.side()
            ?.let { rect.opening.sides.dimension(it)?.valueMm?.toDoubleOrNull() }
            ?: return reference
        return measured
    }

    /** Whether the measured side differs from the rectangle by more than the plan's tolerance. */
    fun isMismatched(rect: Plan3dOpeningRect, dimension: Plan3dOpeningDimension): Boolean {
        val side = dimension.side() ?: return false
        val measured = rect.opening.sides.dimension(side)?.valueMm?.toDoubleOrNull() ?: return false
        val reference = referenceMm(rect, dimension) ?: return false
        return measured > 0.0 && reference > 0.0 &&
            abs(measured - reference) > measured * PlanScale.MISMATCH_RATIO
    }

    fun mismatchedDimensions(rect: Plan3dOpeningRect): Set<Plan3dOpeningDimension> =
        sides.filterTo(mutableSetOf()) { isMismatched(rect, it) }

    /** How far the measured side is from the drawing, or `null` when it agrees or is unmeasured. */
    fun deviationMm(rect: Plan3dOpeningRect, dimension: Plan3dOpeningDimension): Double? {
        if (!isMismatched(rect, dimension)) return null
        val measured = displayedMm(rect, dimension) ?: return null
        val reference = referenceMm(rect, dimension) ?: return null
        return abs(measured - reference)
    }

    /**
     * Rectangle size that holds the oldest measurement of each orientation.
     *
     * A missing measurement leaves the current size alone, which is how an opening keeps the shape
     * drawn with a gesture until its sides are measured.
     */
    fun fittedSize(
        widthMm: Double,
        heightMm: Double,
        sides: Plan3dOpeningSides,
    ): Pair<Double, Double> = Pair(
        oldest(sides.top, sides.bottom) ?: widthMm,
        oldest(sides.left, sides.right) ?: heightMm,
    )

    /** Stores one side measurement and refits the rectangle around the accepted ones. */
    fun withDimension(
        opening: Plan3dOpening,
        dimension: Plan3dOpeningDimension,
        valueMm: String,
        updatedAt: Long,
    ): Plan3dOpening {
        val side = dimension.side() ?: return opening
        val sides = opening.sides.with(side, Plan3dSideDimension(valueMm, updatedAt))
        return refitted(
            opening = opening,
            sides = sides,
            widthMm = opening.widthMm.toDoubleOrNull() ?: 0.0,
            heightMm = opening.heightMm.toDoubleOrNull() ?: 0.0,
        )
    }

    /** Forgets one side measurement; the side falls back to the size of the rectangle. */
    fun withoutDimension(
        opening: Plan3dOpening,
        dimension: Plan3dOpeningDimension,
    ): Plan3dOpening {
        val side = dimension.side() ?: return opening
        val sides = opening.sides.with(side, null)
        return refitted(
            opening = opening,
            sides = sides,
            widthMm = opening.widthMm.toDoubleOrNull() ?: 0.0,
            heightMm = opening.heightMm.toDoubleOrNull() ?: 0.0,
        )
    }

    /**
     * Writes the side values entered in the values dialog and forgets the sides left empty.
     *
     * [valuesMm] holds canonical millimeters keyed by side; a `null` or blank value removes the
     * measurement, so the side follows the drawn rectangle again. A value equal to the drawn side
     * still becomes a measurement: the user explicitly entered it, unlike the old dialog which
     * compared against the geometry and silently dropped such input. Bindings are handled by the
     * caller.
     */
    fun withChanges(
        opening: Plan3dOpening,
        rect: Plan3dOpeningRect,
        valuesMm: Map<Plan3dOpeningDimension, String?>,
        updatedAt: Long,
    ): Plan3dOpening {
        var measurements = opening.sides
        var stamp = updatedAt
        var changed = false
        sides.forEach { dimension ->
            val side = dimension.side() ?: return@forEach
            val text = valuesMm[dimension]
            val current = measuredMm(rect, dimension)
            if (text.isNullOrBlank()) {
                if (current != null) {
                    measurements = measurements.with(side, null)
                    changed = true
                }
                return@forEach
            }
            val entered = text.toDoubleOrNull() ?: return@forEach
            if (current == null || abs(current - entered) > VALUE_TOLERANCE) {
                measurements = measurements.with(side, Plan3dSideDimension(text, stamp))
                stamp++
                changed = true
            }
        }
        // Saving only the type, the comment or a binding must not pull a rectangle that the user
        // reshaped by hand back to an older measurement.
        if (!changed) return opening
        return refitted(
            opening = opening,
            sides = measurements,
            widthMm = rect.widthMm,
            heightMm = rect.heightMm,
        )
    }

    private fun refitted(
        opening: Plan3dOpening,
        sides: Plan3dOpeningSides,
        widthMm: Double,
        heightMm: Double,
    ): Plan3dOpening {
        val (width, height) = fittedSize(widthMm, heightMm, sides)
        return opening.copy(
            sides = sides,
            widthMm = Plan3dGeometry.canonicalMillimeters(width),
            heightMm = Plan3dGeometry.canonicalMillimeters(height),
        )
    }

    /**
     * Oldest readable measurement of an opposite pair.
     *
     * Ties keep the order of the pair, so two sides measured in the same millisecond stay stable.
     */
    private fun oldest(
        first: Plan3dSideDimension?,
        second: Plan3dSideDimension?,
    ): Double? = listOfNotNull(first, second)
        .mapNotNull { dimension ->
            val value = dimension.valueMm.toDoubleOrNull()?.takeIf { it > 0.0 }
            value?.let { Measured(dimension.updatedAt, it) }
        }
        .minByOrNull { it.updatedAt }
        ?.valueMm

    private data class Measured(val updatedAt: Long, val valueMm: Double)
}
