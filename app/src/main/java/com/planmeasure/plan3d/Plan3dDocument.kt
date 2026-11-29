package com.planmeasure.plan3d

import com.planmeasure.plans.PlanDocument
import kotlinx.serialization.Serializable

/** Current version of the on-disk 3D plan document. Bump when the shape changes. */
const val PLAN3D_SCHEMA_VERSION = 2

/** What an opening in a wall stands for; the kind is a label and does not change the geometry. */
@Serializable
enum class Plan3dOpeningKind { WINDOW, DOOR, OPENING }

/**
 * A measured side of an opening (ADR 0037).
 *
 * The value is canonical millimeters and the timestamp orders measurements: the oldest one of each
 * pair of opposite sides defines the rectangle, so a later conflicting measurement stays a label
 * marked `≈`, exactly like a dimension of a plan (ADR 0012).
 */
@Serializable
data class Plan3dSideDimension(
    val valueMm: String,
    val updatedAt: Long,
)

/**
 * Measurements of the four sides of an opening, or `null` for a side that was never measured.
 *
 * A side without a measurement shows the size of the drawn rectangle, so a new opening has four
 * equal values by construction.
 */
@Serializable
data class Plan3dOpeningSides(
    val top: Plan3dSideDimension? = null,
    val bottom: Plan3dSideDimension? = null,
    val left: Plan3dSideDimension? = null,
    val right: Plan3dSideDimension? = null,
) {
    fun dimension(side: Plan3dSide): Plan3dSideDimension? = when (side) {
        Plan3dSide.TOP -> top
        Plan3dSide.BOTTOM -> bottom
        Plan3dSide.LEFT -> left
        Plan3dSide.RIGHT -> right
    }

    fun with(side: Plan3dSide, dimension: Plan3dSideDimension?): Plan3dOpeningSides = when (side) {
        Plan3dSide.TOP -> copy(top = dimension)
        Plan3dSide.BOTTOM -> copy(bottom = dimension)
        Plan3dSide.LEFT -> copy(left = dimension)
        Plan3dSide.RIGHT -> copy(right = dimension)
    }
}

/**
 * A rectangular hole in one wall face.
 *
 * The position is stored in canonical millimeters from the start node of the edge and from the
 * floor, so the hole follows the wall while the base plan keeps its scale (ADR 0009). The wall
 * itself is a rectangle of the edge length and the model height; an opening may touch the floor or
 * the side edges, but must not cross them. The four sides of the hole are measured independently in
 * [sides]: the oldest measurement of each orientation sets the size of the rectangle, and a later
 * conflicting one stays a label marked as approximate (ADR 0037).
 */
@Serializable
data class Plan3dOpening(
    val id: String,
    val edgeId: String,
    val kind: Plan3dOpeningKind = Plan3dOpeningKind.OPENING,
    val offsetMm: String = "0",
    val bottomMm: String = "0",
    val widthMm: String,
    val heightMm: String,
    val comment: String = "",
    /** Measurements of the four sides; a side without one follows [widthMm] or [heightMm]. */
    val sides: Plan3dOpeningSides = Plan3dOpeningSides(),
)

/** What a saved 3D calculation measures. */
@Serializable
enum class Plan3dCalculationKind { WALLS, FLOOR, CEILING }

/**
 * A named surface calculation of a 3D plan (ADR 0032).
 *
 * Only the definition is stored: the area is derived from the base geometry, the height and the
 * openings every time it is shown. [edgeIds] limits a wall calculation to the selected walls; an
 * empty list means every wall. Floor and ceiling use the largest closed loop of the base plan.
 */
@Serializable
data class Plan3dCalculation(
    val id: String,
    val name: String,
    val kind: Plan3dCalculationKind,
    val edgeIds: List<String> = emptyList(),
    val subtractOpenings: Boolean = true,
    val createdAt: Long,
    val comment: String = "",
)

/**
 * One 3D plan: a base plan extruded by a single height, stored as `plans3d/<id>.json`.
 *
 * The base is a complete [PlanDocument] embedded as a copy. It is not a reference: deleting or
 * changing the original plan must not reshape the model, and one plan may start several 3D plans
 * (ADR 0030). The model is a zero-thickness shell: each base edge becomes one wall face, and every
 * opening is a hole shared by both of its sides. There are no sloped surfaces and no per-wall
 * heights by design.
 */
@Serializable
data class Plan3dDocument(
    val schemaVersion: Int = PLAN3D_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    /** Height of every wall in canonical millimeters; `null` until the user raises the walls. */
    val heightMm: String? = null,
    val base: PlanDocument,
    val openings: List<Plan3dOpening> = emptyList(),
    val calculations: List<Plan3dCalculation> = emptyList(),
) {
    /** Unit of the plan; it belongs to the base drawing, not to the model. */
    val unit get() = base.unit

    /** `true` when the walls have a positive finite height and the base has a real scale. */
    val isRaised: Boolean
        get() {
            val height = heightMm?.toDoubleOrNull() ?: return false
            val scale = base.mmPerUnit ?: return false
            return height.isFinite() && height > 0.0 &&
                scale.isFinite() && scale > 0.0 &&
                base.edgeCount > 0
        }

    val hasOpenings: Boolean
        get() = openings.isNotEmpty()
}
