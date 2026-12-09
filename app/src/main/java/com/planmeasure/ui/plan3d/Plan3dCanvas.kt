package com.planmeasure.ui.plan3d

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFaceKind
import com.planmeasure.plan3d.Plan3dProjectedFace
import com.planmeasure.plan3d.Plan3dProjection
import com.planmeasure.plan3d.Plan3dRaster
import com.planmeasure.plan3d.Plan3dRasterFace
import com.planmeasure.plan3d.Plan3dViewport
import kotlin.math.max

/** Colours of the 3D canvas, captured outside the draw pass. */
internal data class Plan3dPalette(
    val wall: Color,
    val wallSelected: Color,
    val bottom: Color,
    val top: Color,
    val outline: Color,
    val selectedOutline: Color,
    val opening: Color,
    val offsetArrow: Color,
    val offsetArrowHalo: Color,
)

@Composable
internal fun rememberPlan3dPalette(): Plan3dPalette {
    val colors = MaterialTheme.colorScheme
    return Plan3dPalette(
        wall = colors.secondaryContainer,
        wallSelected = colors.primary,
        bottom = colors.surfaceVariant,
        top = colors.tertiaryContainer,
        outline = colors.outline,
        selectedOutline = colors.primary,
        opening = colors.surface,
        offsetArrow = colors.onPrimary,
        offsetArrowHalo = colors.onSurface,
    )
}

/**
 * Reusable pixel, depth and bitmap buffers for [Plan3dRaster].
 *
 * The 3D view redraws on every orbit gesture; keeping the buffers between frames avoids a fresh
 * multi-megabyte allocation on each pointer move.
 */
internal class Plan3dRasterizer {
    private var pixels = IntArray(0)
    private var depth = FloatArray(0)
    private var coverage = BooleanArray(0)
    private var bitmap: Bitmap? = null
    private var bufferWidth = 0
    private var bufferHeight = 0

    fun image(faces: List<Plan3dRasterFace>, width: Int, height: Int): ImageBitmap {
        ensureBuffers(width, height)
        Plan3dRaster.rasterize(faces, width, height, pixels, depth, coverage)
        val target = requireNotNull(bitmap)
        target.setPixels(pixels, 0, width, 0, 0, width, height)
        return target.asImageBitmap()
    }

    private fun ensureBuffers(width: Int, height: Int) {
        if (width == bufferWidth && height == bufferHeight && bitmap != null) return
        bufferWidth = width
        bufferHeight = height
        val size = width * height
        pixels = IntArray(size)
        depth = FloatArray(size)
        coverage = BooleanArray(size)
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }
}

private const val ORBIT_SMOOTHING_KEEP = 0.55f
private const val ORBIT_SMOOTHING_NEW = 0.45f

/**
 * Interactive 3D view of one plan.
 *
 * One finger orbits, two fingers zoom, a tap selects the wall under it. The view is editor state
 * and never changes the document (ADR 0030, 0033). Cut-away hides the walls between the camera and
 * the interior, which is how a closed room is inspected from outside.
 */
@Composable
internal fun Plan3dCanvas(
    document: Plan3dDocument,
    selectedEdgeId: String?,
    viewport: Plan3dViewport,
    cutaway: Boolean,
    onViewportChange: (Plan3dViewport) -> Unit,
    onSelectFace: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberPlan3dPalette()
    val rasterizer = remember { Plan3dRasterizer() }
    val liveViewport = rememberUpdatedState(viewport)
    val liveOnViewportChange = rememberUpdatedState(onViewportChange)
    val liveOnSelectFace = rememberUpdatedState(onSelectFace)
    val liveCutaway = rememberUpdatedState(cutaway)
    val liveDocument = rememberUpdatedState(document)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(document.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var last = down.position
                    var smoothed = Offset.Zero
                    var moved = false
                    var pinch: androidx.compose.ui.input.pointer.PointerEvent? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) {
                                pinch = event
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                            val delta = change.position - last
                            last = change.position
                            if (!moved &&
                                (change.position - down.position).getDistance() >
                                viewConfiguration.touchSlop
                            ) {
                                moved = true
                            }
                            if (moved) {
                                if (delta != Offset.Zero) {
                                    // Low-pass the pointer delta: a fast swipe then turns the model
                                    // steadily instead of snapping it through several dozen degrees.
                                    smoothed = smoothed * ORBIT_SMOOTHING_KEEP +
                                        delta * ORBIT_SMOOTHING_NEW
                                    liveOnViewportChange.value(
                                        liveViewport.value.orbit(smoothed.x, smoothed.y),
                                    )
                                }
                                change.consume()
                            }
                        }
                        pinch?.let { first ->
                            var previous = first
                            while (true) {
                                val zoom = previous.calculateZoom()
                                if (zoom.isFinite() && zoom > 0f && zoom != 1f) {
                                    liveOnViewportChange.value(liveViewport.value.zoom(zoom))
                                }
                                previous.changes.forEach { it.consume() }
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } < 2) break
                                previous = event
                            }
                        }
                    } finally {
                        if (!moved && pinch == null) {
                            val size = size
                            val edge = Plan3dProjection.pickFace(
                                document = liveDocument.value,
                                viewport = liveViewport.value,
                                width = size.width.toFloat(),
                                height = size.height.toFloat(),
                                sx = down.position.x,
                                sy = down.position.y,
                                cutaway = liveCutaway.value,
                            )
                            liveOnSelectFace.value(edge)
                        }
                    }
                }
            },
    ) {
        val faces = Plan3dProjection.projectedScene(
            document = document,
            viewport = viewport,
            width = size.width,
            height = size.height,
            cutaway = cutaway,
        )
        drawPlan3dFaces(
            faces = faces,
            palette = palette,
            selectedEdgeId = selectedEdgeId,
            showOpeningHoles = true,
            rasterizer = rasterizer,
        )
    }
}

/** Draws a projected scene; shared by the editor and the small list previews. */
internal fun DrawScope.drawPlan3dFaces(
    faces: List<Plan3dProjectedFace>,
    palette: Plan3dPalette,
    selectedEdgeId: String?,
    showOpeningHoles: Boolean,
    rasterizer: Plan3dRasterizer,
) {
    val width = size.width.toInt()
    val height = size.height.toInt()
    if (width <= 0 || height <= 0) return

    val light = Offset(0.35f, -0.55f)
    val rasterFaces = faces.map { projected ->
        val face = projected.face
        val selected = face.edgeId != null && face.edgeId == selectedEdgeId
        val base = when (face.kind) {
            Plan3dFaceKind.WALL -> if (selected) palette.wallSelected else palette.wall
            Plan3dFaceKind.BOTTOM -> palette.bottom
            // Almost transparent so the walls stay visible through the ceiling and a selected wall
            // is not hidden by it; the tap already ignores the ceiling (ADR 0041).
            Plan3dFaceKind.TOP -> palette.top.copy(alpha = CEILING_FILL_ALPHA)
        }
        val shade = when (face.kind) {
            Plan3dFaceKind.WALL -> {
                val normal = face.normal
                val factor = max(0.0, normal.x * light.x + normal.y * light.y).toFloat()
                lerp(base, Color.White, 0.10f * factor)
            }

            else -> base
        }
        Plan3dRasterFace(
            outer = projected.outer,
            holes = projected.holes,
            outline = if (showOpeningHoles) projected.outline else listOf(projected.outer),
            fillColor = shade.toArgb(),
            outlineColor = (if (selected) palette.selectedOutline else palette.outline).toArgb(),
            outlineWidth = if (selected) 3.dp.toPx() else 1.2f.dp.toPx(),
            openingColor = palette.opening.copy(alpha = 0.55f).toArgb(),
            cutHoles = showOpeningHoles,
        )
    }

    // A depth buffer resolves which wall is in front per pixel, so overlapping rooms and walls that
    // cross a slab occlude each other correctly instead of being painted wholly in front or behind
    // (ADR 0040).
    drawImage(rasterizer.image(rasterFaces, width, height))

    if (!showOpeningHoles || selectedEdgeId == null) return
    val selectedFace = faces.firstOrNull { it.face.edgeId == selectedEdgeId } ?: return
    val start = selectedFace.outer.getOrNull(0) ?: return
    val end = selectedFace.outer.getOrNull(1) ?: return
    val top = selectedFace.outer.getOrNull(3) ?: return
    // The offset of an opening is measured from the start of the edge, which is invisible in 3D.
    // A short arrow along the bottom of the selected wall shows where the count starts and which
    // way it grows, so a wall seen from the inside is no longer confusing.
    val up = Offset(top.x - start.x, top.y - start.y)
    val upLength = up.getDistance()
    val inset = if (upLength > 0f) up / upLength * 10.dp.toPx() else Offset.Zero
    val arrowStart = Offset(start.x, start.y) + inset
    val arrowEnd = Offset(
        start.x + (end.x - start.x) * OFFSET_ARROW_FRACTION,
        start.y + (end.y - start.y) * OFFSET_ARROW_FRACTION,
    ) + inset
    // The selected wall is filled with `primary`, but an opening on it is a light panel. A halo in
    // the opposite tone keeps the arrow readable on both.
    drawPlan3dOffsetArrow(
        start = arrowStart,
        end = arrowEnd,
        color = palette.offsetArrowHalo,
        strokeWidth = 4.dp.toPx(),
    )
    drawPlan3dOffsetArrow(
        start = arrowStart,
        end = arrowEnd,
        color = palette.offsetArrow,
        strokeWidth = 2.dp.toPx(),
    )
}

private const val OFFSET_ARROW_FRACTION = 0.35f

/**
 * Alpha of the ceiling fill. It is deliberately low: the model is meant to be read from above, and
 * an opaque ceiling would hide both the interior and the selected wall behind it.
 */
private const val CEILING_FILL_ALPHA = 0.16f

/** Small preview of a 3D plan for a list row; falls back to an empty frame without a model. */
@Composable
internal fun Plan3dThumbnail(
    document: Plan3dDocument,
    modifier: Modifier = Modifier,
) {
    val palette = rememberPlan3dPalette()
    val rasterizer = remember { Plan3dRasterizer() }
    Canvas(modifier = modifier.clipToBounds()) {
        val faces = Plan3dProjection.projectedScene(
            document = document,
            viewport = Plan3dViewport(yawDeg = -55f, pitchDeg = 28f, distanceFactor = 2.4f),
            width = size.width,
            height = size.height,
            cutaway = false,
        )
        drawPlan3dFaces(
            faces = faces,
            palette = palette.copy(
                wall = palette.wall,
                wallSelected = palette.wall,
                bottom = palette.bottom,
                top = palette.top,
                outline = palette.outline.copy(alpha = 0.6f),
                selectedOutline = palette.selectedOutline,
            ),
            selectedEdgeId = null,
            showOpeningHoles = false,
            rasterizer = rasterizer,
        )
    }
}
