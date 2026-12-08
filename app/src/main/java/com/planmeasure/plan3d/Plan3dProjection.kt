package com.planmeasure.plan3d

import com.planmeasure.plans.PlanMeasurements
import com.planmeasure.plans.PlanPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A point in model space: base grid units on x/y, extruded height units on z. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(value: Double) = Vec3(x * value, y * value, z * value)

    fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        x = y * other.z - z * other.y,
        y = z * other.x - x * other.z,
        z = x * other.y - y * other.x,
    )

    fun length(): Double = sqrt(dot(this))

    fun normalized(): Vec3 {
        val length = length()
        return if (length <= 1e-12) Vec3(0.0, 0.0, 0.0) else this * (1.0 / length)
    }
}

/** Projected point; [depth] is the distance along the camera forward axis. */
data class ScreenPoint(val x: Float, val y: Float, val depth: Double)

/** Orbit view of a 3D plan; the view lives in the editor and is never written to the document. */
data class Plan3dViewport(
    val yawDeg: Float = -55f,
    val pitchDeg: Float = 28f,
    /** Distance from the model centre, as a multiple of its radius. */
    val distanceFactor: Float = 2.6f,
) {
    fun orbit(dx: Float, dy: Float): Plan3dViewport = copy(
        yawDeg = yawDeg + dx * ORBIT_DEGREES_PER_PIXEL,
        pitchDeg = (pitchDeg - dy * ORBIT_DEGREES_PER_PIXEL)
            .coerceIn(-MAX_PITCH_DEGREES, MAX_PITCH_DEGREES),
    )

    fun zoom(factor: Float): Plan3dViewport = copy(
        distanceFactor = (distanceFactor / factor).coerceIn(MIN_DISTANCE, MAX_DISTANCE),
    )

    companion object {
        const val MIN_DISTANCE = 1.25f
        const val MAX_DISTANCE = 8f
        private const val MAX_PITCH_DEGREES = 84f

        //
        // A phone screen is short, so a full swipe across it must not spin the model several
        // times. The value is deliberately lower than a typical CAD viewer; the canvas also
        // smooths pointer deltas before applying them.
        private const val ORBIT_DEGREES_PER_PIXEL = 0.20f
    }
}

/** Which surface a scene face is. */
enum class Plan3dFaceKind { WALL, BOTTOM, TOP }

/**
 * One drawable polygon of the model.
 *
 * A wall face is a rectangle; its [openings] are drawn as holes with an even-odd path. `edgeId`
 * is set only for walls, which are the only selectable faces. [outline] is the boundary to stroke:
 * for a wall it follows the openings that touch an edge, for other faces it is [points].
 */
data class Plan3dSceneFace(
    val kind: Plan3dFaceKind,
    val edgeId: String?,
    val points: List<Vec3>,
    val openings: List<List<Vec3>>,
    val normal: Vec3,
    val center: Vec3,
    val outline: List<List<Vec3>> = emptyList(),
    /** Wall plane data for picking, set for [Plan3dFaceKind.WALL]. */
    val wallStart: Vec3? = null,
    val wallDirection: Vec3? = null,
    val wallLengthUnits: Double = 0.0,
    val wallHeightUnits: Double = 0.0,
)

/** Projected face ready for a Canvas: the outer path, the holes to subtract and the outline. */
data class Plan3dProjectedFace(
    val face: Plan3dSceneFace,
    val outer: List<ScreenPoint>,
    val holes: List<List<ScreenPoint>>,
    val outline: List<List<ScreenPoint>>,
    val depth: Double,
)

/** A ray from the camera through a screen point. */
data class Plan3dRay(val origin: Vec3, val direction: Vec3)

/**
 * Perspective projector of the model.
 *
 * The camera orbits around the centre of the bounding box. The near plane is only checked per
 * point: the model is small, the camera stays outside its bounding sphere, so a face either lies
 * fully in front or is skipped.
 */
class Plan3dProjector(
    val width: Float,
    val height: Float,
    val eye: Vec3,
    val forward: Vec3,
    val right: Vec3,
    val up: Vec3,
    val focal: Double,
) {
    fun project(point: Vec3): ScreenPoint? {
        val relative = point - eye
        val depth = relative.dot(forward)
        if (depth <= NEAR_PLANE) return null
        val x = relative.dot(right)
        val y = relative.dot(up)
        return ScreenPoint(
            x = (width / 2.0 + focal * x / depth).toFloat(),
            y = (height / 2.0 - focal * y / depth).toFloat(),
            depth = depth,
        )
    }

    fun ray(sx: Float, sy: Float): Plan3dRay {
        val localX = (sx - width / 2.0) / focal
        val localY = -(sy - height / 2.0) / focal
        val direction = (forward + right * localX + up * localY).normalized()
        return Plan3dRay(eye, direction)
    }

    private companion object {
        const val NEAR_PLANE = 1e-6
    }
}

/** Builds and projects the scene; pure except for the document it reads. */
object Plan3dProjection {

    private const val FOV_DEGREES = 42.0

    /** Camera can be built only when the plan has a height and at least one wall. */
    fun projector(
        document: Plan3dDocument,
        viewport: Plan3dViewport,
        width: Float,
        height: Float,
    ): Plan3dProjector? {
        val bounds = bounds(document) ?: return null
        val eye = cameraEye(bounds, viewport)
        val target = Vec3(bounds.centerX, bounds.centerY, bounds.heightUnits / 2.0)
        val forward = (target - eye).normalized()
        val right = forward.cross(Vec3(0.0, 0.0, 1.0)).normalized()
        val up = right.cross(forward).normalized()
        val focal = height / (2.0 * kotlin.math.tan(Math.toRadians(FOV_DEGREES) / 2.0))
        return Plan3dProjector(
            width = width,
            height = height,
            eye = eye,
            forward = forward,
            right = right,
            up = up,
            focal = focal,
        )
    }

    /** Camera position for [viewport]; the canvas size only affects the focal length. */
    private fun cameraEye(bounds: Bounds, viewport: Plan3dViewport): Vec3 {
        val target = Vec3(bounds.centerX, bounds.centerY, bounds.heightUnits / 2.0)
        val distance = bounds.radius * viewport.distanceFactor.coerceIn(
            Plan3dViewport.MIN_DISTANCE,
            Plan3dViewport.MAX_DISTANCE,
        )
        val yaw = Math.toRadians(viewport.yawDeg.toDouble())
        val pitch = Math.toRadians(
            viewport.pitchDeg.toDouble().coerceIn(-84.0, 84.0),
        )
        val horizontal = cos(pitch)
        return target + Vec3(
            x = cos(yaw) * horizontal,
            y = sin(yaw) * horizontal,
            z = sin(pitch),
        ) * distance
    }

    /**
     * Whether the camera sees the wall from its outer side; `null` when the wall cannot be shown.
     *
     * The face editor mirrors its horizontal axis to this side, so the wall looks the same as in
     * the 3D view and the offset arrow points the same way (ADR 0034).
     */
    fun isFaceSeenFromOutside(
        document: Plan3dDocument,
        edgeId: String,
        viewport: Plan3dViewport,
    ): Boolean? {
        val bounds = bounds(document) ?: return null
        val face = scene(document).firstOrNull {
            it.kind == Plan3dFaceKind.WALL && it.edgeId == edgeId
        } ?: return null
        val eye = cameraEye(bounds, viewport)
        return face.normal.dot(eye - face.center) > 0.0
    }

    /** Bounding box of the base in grid units and the extruded height in the same units. */
    data class Bounds(
        val minX: Double,
        val maxX: Double,
        val minY: Double,
        val maxY: Double,
        val heightUnits: Double,
    ) {
        val centerX: Double get() = (minX + maxX) / 2.0
        val centerY: Double get() = (minY + maxY) / 2.0
        val radius: Double
            get() {
                val horizontal = sqrt(
                    (maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY),
                ) / 2.0
                return max(horizontal, heightUnits / 2.0).coerceAtLeast(0.5)
            }
    }

    fun bounds(document: Plan3dDocument): Bounds? {
        if (!document.isRaised) return null
        val baseBounds = Plan3dGeometry.baseBounds(document) ?: return null
        val millimetersPerUnit = document.base.mmPerUnit?.takeIf { it > 0.0 } ?: return null
        val heightMm = document.heightMm?.toDoubleOrNull() ?: return null
        return Bounds(
            minX = baseBounds.minX,
            maxX = baseBounds.maxX,
            minY = baseBounds.minY,
            maxY = baseBounds.maxY,
            heightUnits = heightMm / millimetersPerUnit,
        )
    }

    /** Every wall, plus the bottom and top polygon of each closed loop of the base. */
    fun scene(document: Plan3dDocument): List<Plan3dSceneFace> {
        if (!document.isRaised) return emptyList()
        val millimetersPerUnit = document.base.mmPerUnit?.takeIf { it > 0.0 } ?: return emptyList()
        val heightMm = document.heightMm?.toDoubleOrNull() ?: return emptyList()
        val heightUnits = heightMm / millimetersPerUnit
        val modelCenter = bounds(document)?.let { Vec3(it.centerX, it.centerY, 0.0) }
            ?: Vec3(0.0, 0.0, 0.0)
        val baseFaces = Plan3dGeometry.faces(document)
        val creases = wallCreases(baseFaces, heightUnits)
        val walls = baseFaces.mapNotNull { face ->
            val start = Vec3(face.start.x, face.start.y, 0.0)
            val end = Vec3(face.end.x, face.end.y, 0.0)
            val direction = (end - start).normalized()
            var normal = Vec3(direction.y, -direction.x, 0.0)
            val center = (start + end) * 0.5 + Vec3(0.0, 0.0, heightUnits / 2.0)
            // Keep the normal pointing away from the model centre, so the cut-away removes the
            // walls between the camera and the interior regardless of the contour winding.
            if (normal.dot(center - modelCenter) < 0.0) normal = normal * -1.0
            val rects = Plan3dGeometry.openingRects(document, face)
            val openings = rects.filter { it.isValid }.map { rect ->
                val left = start + direction * (rect.offsetMm / face.lengthMm * face.lengthUnits)
                val right = left + direction * (rect.widthMm / face.lengthMm * face.lengthUnits)
                val bottom = rect.bottomMm / millimetersPerUnit
                val top = bottom + rect.heightMm / millimetersPerUnit
                listOf(
                    Vec3(left.x, left.y, bottom),
                    Vec3(right.x, right.y, bottom),
                    Vec3(right.x, right.y, top),
                    Vec3(left.x, left.y, top),
                )
            }
            Plan3dSceneFace(
                kind = Plan3dFaceKind.WALL,
                edgeId = face.edgeId,
                points = listOf(
                    start,
                    end,
                    Vec3(end.x, end.y, heightUnits),
                    Vec3(start.x, start.y, heightUnits),
                ),
                openings = openings,
                normal = normal,
                center = center,
                outline = Plan3dGeometry
                    .wallOutline(face.lengthMm, face.heightMm, rects)
                    .map { loop ->
                        loop.map { point ->
                            val base = start + direction * (point.x / millimetersPerUnit)
                            Vec3(base.x, base.y, point.y / millimetersPerUnit)
                        }
                    } + creases[face.edgeId].orEmpty(),
                wallStart = start,
                wallDirection = direction,
                wallLengthUnits = face.lengthUnits,
                wallHeightUnits = heightUnits,
            )
        }
        val horizontal = PlanMeasurements.loops(document.base).flatMap { loop ->
            val points = loop.points
            if (points.size < 3) return@flatMap emptyList()
            val bottomPoints = points.map { Vec3(it.x, it.y, 0.0) }.asReversed()
            val topPoints = points.map { Vec3(it.x, it.y, heightUnits) }
            listOf(
                Plan3dSceneFace(
                    kind = Plan3dFaceKind.BOTTOM,
                    edgeId = null,
                    points = bottomPoints,
                    openings = emptyList(),
                    normal = Vec3(0.0, 0.0, -1.0),
                    center = polygonCenter(points).copy(z = 0.0),
                    outline = listOf(bottomPoints),
                ),
                Plan3dSceneFace(
                    kind = Plan3dFaceKind.TOP,
                    edgeId = null,
                    points = topPoints,
                    openings = emptyList(),
                    normal = Vec3(0.0, 0.0, 1.0),
                    center = polygonCenter(points).copy(z = heightUnits),
                    outline = listOf(topPoints),
                ),
            )
        }
        return walls + horizontal
    }

    /**
     * Scene faces in painting order: far first. [cutaway] removes walls between the camera and the
     * interior and hides the top, which is how a room is inspected from outside.
     */
    fun projectedScene(
        document: Plan3dDocument,
        viewport: Plan3dViewport,
        width: Float,
        height: Float,
        cutaway: Boolean,
    ): List<Plan3dProjectedFace> {
        val projector = projector(document, viewport, width, height) ?: return emptyList()
        val faces = scene(document).filter { face ->
            !cutaway || when (face.kind) {
                Plan3dFaceKind.TOP -> false
                Plan3dFaceKind.WALL -> face.normal.dot(projector.eye - face.center) <= 0.0
                Plan3dFaceKind.BOTTOM -> true
            }
        }
        val projected = faces.mapNotNull { face ->
            val outer = face.points.map { projector.project(it) ?: return@mapNotNull null }
            val holes = face.openings.mapNotNull { hole ->
                hole.map { projector.project(it) ?: return@mapNotNull null }
            }
            val outline = face.outline.mapNotNull { loop ->
                loop.map { projector.project(it) ?: return@mapNotNull null }
            }
            Plan3dProjectedFace(
                face = face,
                outer = outer,
                holes = holes,
                outline = outline,
                depth = face.points.sumOf { (it - projector.eye).dot(projector.forward) } /
                    face.points.size,
            )
        }
        return projected.sortedByDescending { it.depth }
    }

    /** Wall under [sx], [sy], or `null` when the tap misses every wall. */
    fun pickFace(
        document: Plan3dDocument,
        viewport: Plan3dViewport,
        width: Float,
        height: Float,
        sx: Float,
        sy: Float,
        cutaway: Boolean = false,
    ): String? {
        val projector = projector(document, viewport, width, height) ?: return null
        val ray = projector.ray(sx, sy)
        var best: Pair<String, Double>? = null
        scene(document).forEach { face ->
            if (face.kind != Plan3dFaceKind.WALL) return@forEach
            // A hidden near wall must not swallow the tap that was aimed at the interior.
            if (cutaway && face.normal.dot(projector.eye - face.center) > 0.0) return@forEach
            val edgeId = face.edgeId ?: return@forEach
            val start = face.wallStart ?: return@forEach
            val direction = face.wallDirection ?: return@forEach
            val denominator = ray.direction.dot(face.normal)
            if (abs(denominator) < 1e-9) return@forEach
            val t = (start - ray.origin).dot(face.normal) / denominator
            if (t <= 0.0) return@forEach
            val hit = ray.origin + ray.direction * t
            val along = (hit - start).dot(direction)
            val z = hit.z
            if (along < -1e-6 || along > face.wallLengthUnits + 1e-6) return@forEach
            if (z < -1e-6 || z > face.wallHeightUnits + 1e-6) return@forEach
            val current = best
            if (current == null || t < current.second) best = edgeId to t
        }
        return best?.first
    }

    /**
     * Vertical crease lines where two walls cross without sharing a base node.
     *
     * A wall drawn as one rectangle carries only its own boundary, so where two walls intersect in
     * the middle of both faces (overlapping rooms, a wall passing through another) the shared seam
     * lies inside both rectangles and no edge is drawn. The depth buffer then shows a clean colour
     * boundary only if the walls differ; when they are the same colour the crossing is invisible.
     * These seam segments are appended to each wall's outline so the junction reads as an edge.
     * Junctions at a wall's end already have that wall's own vertical edge and are not repeated.
     */
    private fun wallCreases(
        faces: List<Plan3dFace>,
        heightUnits: Double,
    ): Map<String, List<List<Vec3>>> {
        val result = mutableMapOf<String, MutableList<List<Vec3>>>()
        for (i in faces.indices) {
            for (j in i + 1 until faces.size) {
                val point = crossing(faces[i], faces[j]) ?: continue
                val seam = listOf(
                    Vec3(point.x, point.y, 0.0),
                    Vec3(point.x, point.y, heightUnits),
                )
                result.getOrPut(faces[i].edgeId) { mutableListOf() }.add(seam)
                result.getOrPut(faces[j].edgeId) { mutableListOf() }.add(seam)
            }
        }
        return result
    }

    /** Where [first] and [second] cross, both strictly inside their segments; `null` otherwise. */
    private fun crossing(first: Plan3dFace, second: Plan3dFace): PlanPoint? {
        val rx = first.end.x - first.start.x
        val ry = first.end.y - first.start.y
        val sx = second.end.x - second.start.x
        val sy = second.end.y - second.start.y
        val denominator = rx * sy - ry * sx
        if (abs(denominator) < 1e-12) return null
        val qpx = second.start.x - first.start.x
        val qpy = second.start.y - first.start.y
        val t = (qpx * sy - qpy * sx) / denominator
        val u = (qpx * ry - qpy * rx) / denominator
        val epsilon = 1e-9
        val tInside = t > epsilon && t < 1.0 - epsilon
        val uInside = u > epsilon && u < 1.0 - epsilon
        if (!tInside || !uInside) return null
        return PlanPoint(first.start.x + t * rx, first.start.y + t * ry)
    }

    private fun polygonCenter(points: List<PlanPoint>): Vec3 {
        val x = points.sumOf { it.x } / points.size
        val y = points.sumOf { it.y } / points.size
        return Vec3(x, y, 0.0)
    }
}
