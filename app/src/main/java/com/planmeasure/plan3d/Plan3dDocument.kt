package com.planmeasure.plan3d

import com.planmeasure.plans.PlanDocument
import kotlinx.serialization.Serializable

/** Current version of the on-disk 3D plan document. Bump when the shape changes. */
const val PLAN3D_SCHEMA_VERSION = 1

/** What an opening in a wall stands for; the kind is a label and does not change the geometry. */
@Serializable
enum class Plan3dOpeningKind { WINDOW, DOOR, OPENING }

/**
 * A rectangular hole in one wall face.
 *
 * The position is stored in canonical millimeters from the start node of the edge and from the
 * floor, so the hole follows the wall while the base plan keeps its scale (ADR 0009). The wall
 * itself is a rectangle of the edge length and the model height; an opening may touch the floor or
 * the side edges, but must not cross them.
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
