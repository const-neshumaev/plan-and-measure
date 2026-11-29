package com.planmeasure.plan3d

import com.planmeasure.plans.PlanMeasurements
import com.planmeasure.plans.PlanScale

/**
 * Surfaces of a 3D plan, derived from the current base geometry, height and openings (ADR 0032).
 *
 * Nothing here writes to the document. A value that rests on a base dimension which disagrees with
 * the drawing, or on an opening that does not fit its wall, is marked as approximate; such an
 * opening is not subtracted, so the gross wall area is still visible.
 */
object Plan3dMeasurements {

    /** One wall face. */
    data class FaceMeasurement(
        val edgeId: String,
        val lengthMm: Double,
        val heightMm: Double,
        val grossAreaSquareMillimeters: Double,
        val openingsAreaSquareMillimeters: Double,
        val netAreaSquareMillimeters: Double,
        val openingCount: Int,
        val invalidOpeningIds: List<String>,
        val overlapOpeningIds: List<String>,
        val mismatched: Boolean,
    )

    /** A set of wall faces, optionally limited to the selected edges. */
    data class WallsMeasurement(
        val faces: List<FaceMeasurement>,
        val grossAreaSquareMillimeters: Double,
        val openingsAreaSquareMillimeters: Double,
        val netAreaSquareMillimeters: Double,
        val invalidOpeningCount: Int,
        val mismatched: Boolean,
    )

    /** The bottom or the top surface of the base outline. */
    data class SurfaceMeasurement(
        val kind: Plan3dCalculationKind,
        val areaSquareMillimeters: Double,
        val perimeterMillimeters: Double,
        val mismatched: Boolean,
    )

    /** Current value of a saved calculation. */
    data class CalculationResult(
        val kind: Plan3dCalculationKind,
        val areaSquareMillimeters: Double = 0.0,
        val invalidOpeningCount: Int = 0,
        val mismatched: Boolean = false,
        val valid: Boolean,
    )

    /** Measures one wall face, or `null` when the plan is not raised or the edge is gone. */
    fun measureFace(
        document: Plan3dDocument,
        edgeId: String,
        subtractOpenings: Boolean = true,
    ): FaceMeasurement? {
        val face = Plan3dGeometry.face(document, edgeId) ?: return null
        val rects = Plan3dGeometry.openingRects(document, face)
        val openingsArea = Plan3dGeometry.openingsArea(rects)
        val gross = face.lengthMm * face.heightMm
        val invalid = rects.filter { !it.isValid }.map { it.opening.id }
        val overlapping = Plan3dGeometry.overlappingOpeningIds(rects).toList()
        val sidesMismatched = rects.any {
            Plan3dOpeningDimensions.mismatchedDimensions(it).isNotEmpty()
        }
        val mismatched = edgeId in PlanScale.mismatchedEdgeIds(document.base) ||
            invalid.isNotEmpty() ||
            overlapping.isNotEmpty() ||
            sidesMismatched
        return FaceMeasurement(
            edgeId = edgeId,
            lengthMm = face.lengthMm,
            heightMm = face.heightMm,
            grossAreaSquareMillimeters = gross,
            openingsAreaSquareMillimeters = openingsArea,
            netAreaSquareMillimeters = if (subtractOpenings) gross - openingsArea else gross,
            openingCount = rects.size,
            invalidOpeningIds = invalid,
            overlapOpeningIds = overlapping,
            mismatched = mismatched,
        )
    }

    /**
     * Sums the wall faces; `null` [edgeIds] means every wall, an empty set means no wall.
     *
     * A saved wall calculation stores an empty list for "all walls", so the caller decides which
     * meaning an empty list has.
     */
    fun measureWalls(
        document: Plan3dDocument,
        edgeIds: Set<String>? = null,
        subtractOpenings: Boolean = true,
    ): WallsMeasurement? {
        if (!document.isRaised) return null
        val faces = Plan3dGeometry.faces(document)
            .filter { edgeIds == null || it.edgeId in edgeIds }
            .mapNotNull { measureFace(document, it.edgeId, subtractOpenings) }
        if (faces.isEmpty()) return null
        return WallsMeasurement(
            faces = faces,
            grossAreaSquareMillimeters = faces.sumOf { it.grossAreaSquareMillimeters },
            openingsAreaSquareMillimeters = faces.sumOf { it.openingsAreaSquareMillimeters },
            netAreaSquareMillimeters = faces.sumOf { it.netAreaSquareMillimeters },
            invalidOpeningCount = faces.sumOf { it.invalidOpeningIds.size },
            mismatched = faces.any { it.mismatched },
        )
    }

    /**
     * Floor or ceiling of the base: the largest closed loop with its nested loops subtracted.
     *
     * A plan drawn as several independent closed contours is represented by its largest loop; when
     * the app starts supporting several independent volumes, this choice has to be revisited.
     */
    fun measureSurface(
        document: Plan3dDocument,
        kind: Plan3dCalculationKind,
    ): SurfaceMeasurement? {
        require(kind == Plan3dCalculationKind.FLOOR || kind == Plan3dCalculationKind.CEILING) {
            "Only floor and ceiling can be measured as a surface"
        }
        val loop = PlanMeasurements.loops(document.base)
            .maxByOrNull { it.areaSquareUnits }
            ?: return null
        val measurement = PlanMeasurements.measureArea(
            document = document.base,
            edgeIds = loop.edgeIds,
            subtractHoles = true,
        ) ?: return null
        if (measurement.netAreaSquareMillimeters < 0.0) return null
        return SurfaceMeasurement(
            kind = kind,
            areaSquareMillimeters = measurement.netAreaSquareMillimeters,
            perimeterMillimeters = measurement.perimeterMillimeters,
            mismatched = measurement.mismatchedEdges > 0,
        )
    }

    /** Current value of a saved [calculation]. */
    fun evaluate(
        document: Plan3dDocument,
        calculation: Plan3dCalculation,
    ): CalculationResult = when (calculation.kind) {
        Plan3dCalculationKind.WALLS -> {
            val selection = calculation.edgeIds.toSet().takeIf { it.isNotEmpty() }
            val measurement = measureWalls(
                document = document,
                edgeIds = selection,
                subtractOpenings = calculation.subtractOpenings,
            )
            CalculationResult(
                kind = calculation.kind,
                areaSquareMillimeters = measurement?.netAreaSquareMillimeters ?: 0.0,
                invalidOpeningCount = measurement?.invalidOpeningCount ?: 0,
                mismatched = measurement?.mismatched == true,
                valid = measurement != null,
            )
        }

        Plan3dCalculationKind.FLOOR,
        Plan3dCalculationKind.CEILING,
        -> {
            val measurement = measureSurface(document, calculation.kind)
            CalculationResult(
                kind = calculation.kind,
                areaSquareMillimeters = measurement?.areaSquareMillimeters ?: 0.0,
                mismatched = measurement?.mismatched == true,
                valid = measurement != null,
            )
        }
    }
}
