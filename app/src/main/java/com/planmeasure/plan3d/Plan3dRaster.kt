package com.planmeasure.plan3d

import java.util.Arrays
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One face prepared for [Plan3dRaster]: projected geometry plus the colours it is painted with.
 *
 * Colours are ARGB ints, so the rasterizer stays free of Compose and is unit-tested on the JVM.
 * [cutHoles] is true for the editor, where [holes] are cut out and tinted with [openingColor]; the
 * small list preview keeps the wall solid and ignores the holes.
 *
 * A [fillColor] whose alpha is below `0xFF` makes the face translucent: it is composited over the
 * surfaces already drawn behind it and does not claim depth. The ceiling uses this so the walls
 * stay visible through it and a selected wall is not hidden (ADR 0041).
 */
data class Plan3dRasterFace(
    val outer: List<ScreenPoint>,
    val holes: List<List<ScreenPoint>>,
    val outline: List<List<ScreenPoint>>,
    val fillColor: Int,
    val outlineColor: Int,
    val outlineWidth: Float,
    val openingColor: Int,
    val cutHoles: Boolean,
) {
    val isTranslucentFill: Boolean
        get() = ((fillColor ushr 24) and 0xFF) != 0xFF
}

/**
 * Software rasterizer with a per-pixel depth buffer.
 *
 * The painter's algorithm the 3D view used before ordered whole faces by their average depth, so a
 * wall could not cross a slab and two overlapping rooms could not occlude each other: each face was
 * drawn either wholly in front or wholly behind. A depth buffer resolves those intersections from
 * any angle while staying plain Kotlin (ADR 0040).
 *
 * Depth is compared as `w = 1 / depth`, which is affine across the screen for a planar face, so it
 * is interpolated with one multiply-add per pixel and no division. Buffer arrays are supplied by the
 * caller so a live view reuses its allocations between frames.
 */
object Plan3dRaster {

    /**
     * Rasterizes [faces] into [pixels] (ARGB, length at least `width * height`) using [depth] as the
     * depth scratch buffer. Both buffers are overwritten; uncovered pixels stay transparent.
     *
     * [coverage] is an optional scratch buffer that marks pixels already tinted by a translucent
     * face, so overlapping translucent faces do not stack their alpha. When it is missing or too
     * small, the rasterizer allocates one for the call.
     */
    fun rasterize(
        faces: List<Plan3dRasterFace>,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
        coverage: BooleanArray = BooleanArray(0),
    ) {
        val count = width * height
        require(pixels.size >= count) { "pixels buffer too small" }
        require(depth.size >= count) { "depth buffer too small" }
        pixels.fill(0, 0, count)
        depth.fill(0f, 0, count)
        val tinted = if (faces.any { it.isTranslucentFill }) coverageBuffer(coverage, count) else null
        // Passes are separate: opaque fills claim depth first, so a translucent face and the
        // translucent opening tint blend with the surface actually visible behind them, not with
        // draw order. Outlines come last and test against the depth of the fill below them, so a
        // wall outline stays readable through a translucent ceiling.
        faces.forEach { if (!it.isTranslucentFill) fillBody(it, width, height, pixels, depth) }
        faces.forEach { if (it.cutHoles) tintOpenings(it, width, height, pixels, depth) }
        faces.forEach { if (it.isTranslucentFill) fillBody(it, width, height, pixels, depth, tinted) }
        faces.forEach { strokeOutline(it, width, height, pixels, depth) }
    }

    /** Clears [coverage] for [count] pixels, or allocates a fresh mask when it cannot be reused. */
    private fun coverageBuffer(coverage: BooleanArray, count: Int): BooleanArray {
        if (coverage.size < count) return BooleanArray(count)
        coverage.fill(false, 0, count)
        return coverage
    }

    private fun fillBody(
        face: Plan3dRasterFace,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
        coverage: BooleanArray? = null,
    ) {
        if (face.outer.size < 3) return
        val plane = Plane.of(face.outer) ?: return
        // Even-odd over outer plus holes toggles parity at every boundary, which paints the ring and
        // leaves the holes empty for the opening tint.
        val loops = if (face.cutHoles) buildList {
            add(face.outer)
            addAll(face.holes)
        } else {
            listOf(face.outer)
        }
        fillLoops(
            loops = loops,
            plane = plane,
            color = face.fillColor,
            blend = face.isTranslucentFill,
            width = width,
            height = height,
            pixels = pixels,
            depth = depth,
            coverage = coverage,
        )
    }

    private fun tintOpenings(
        face: Plan3dRasterFace,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
    ) {
        if (face.outer.size < 3) return
        val plane = Plane.of(face.outer) ?: return
        face.holes.forEach { hole ->
            if (hole.size >= 3) {
                fillLoops(
                    loops = listOf(hole),
                    plane = plane,
                    color = face.openingColor,
                    blend = true,
                    width = width,
                    height = height,
                    pixels = pixels,
                    depth = depth,
                )
            }
        }
    }

    private fun strokeOutline(
        face: Plan3dRasterFace,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
    ) {
        face.outline.forEach { loop ->
            strokeLoop(loop, face.outlineColor, face.outlineWidth, width, height, pixels, depth)
        }
    }

    /** Even-odd scanline fill of [loops] on their shared [plane]; blends instead of writing depth. */
    private fun fillLoops(
        loops: List<List<ScreenPoint>>,
        plane: Plane,
        color: Int,
        blend: Boolean,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
        coverage: BooleanArray? = null,
    ) {
        var edgeCount = 0
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        loops.forEach { loop ->
            if (loop.size < 3) return@forEach
            edgeCount += loop.size
            loop.forEach { point ->
                minY = min(minY, point.y)
                maxY = max(maxY, point.y)
            }
        }
        if (edgeCount == 0) return

        val x1 = FloatArray(edgeCount)
        val y1 = FloatArray(edgeCount)
        val x2 = FloatArray(edgeCount)
        val y2 = FloatArray(edgeCount)
        var edge = 0
        loops.forEach { loop ->
            if (loop.size < 3) return@forEach
            for (index in loop.indices) {
                val a = loop[index]
                val b = loop[(index + 1) % loop.size]
                x1[edge] = a.x
                y1[edge] = a.y
                x2[edge] = b.x
                y2[edge] = b.y
                edge++
            }
        }

        val rowStart = max(0, ceil(minY - 0.5f).toInt())
        val rowEnd = min(height - 1, floor(maxY - 0.5f).toInt())
        if (rowStart > rowEnd) return

        val alpha = ((color ushr 24) and 0xFF) / 255f
        val crossings = FloatArray(edgeCount)
        for (row in rowStart..rowEnd) {
            val center = row + 0.5f
            var count = 0
            for (i in 0 until edge) {
                val ay = y1[i]
                val by = y2[i]
                if ((ay <= center) != (by <= center)) {
                    crossings[count++] = x1[i] + (center - ay) / (by - ay) * (x2[i] - x1[i])
                }
            }
            if (count < 2) continue
            Arrays.sort(crossings, 0, count)
            var i = 0
            while (i + 1 < count) {
                val left = crossings[i]
                val right = crossings[i + 1]
                i += 2
                val startX = max(0, ceil(left - 0.5f).toInt())
                val endX = min(width - 1, floor(right - 0.5f).toInt())
                if (startX > endX) continue
                var w = plane.a * (startX + 0.5f) + plane.b * center + plane.c
                var index = row * width + startX
                var x = startX
                while (x <= endX) {
                    if (w > 0f) {
                        if (blend) {
                            // The tint sits on the wall plane; it is drawn only where the wall is the
                            // frontmost surface, then mixed into whatever is visible through the hole.
                            // A translucent face claims each pixel once, so overlapping ceilings of
                            // nested or crossing loops do not stack their alpha (ADR 0041).
                            if (w >= depth[index] && (coverage == null || !coverage[index])) {
                                blendOver(pixels, index, color, alpha)
                                coverage?.set(index, true)
                            }
                        } else if (w > depth[index]) {
                            depth[index] = w
                            pixels[index] = color
                        }
                    }
                    x++
                    index++
                    w += plane.a
                }
            }
        }
    }

    private fun blendOver(pixels: IntArray, index: Int, color: Int, sourceAlpha: Float) {
        val existing = pixels[index]
        val existingAlpha = ((existing ushr 24) and 0xFF) / 255f
        val outAlpha = sourceAlpha + existingAlpha * (1f - sourceAlpha)
        if (outAlpha <= 0f) {
            pixels[index] = 0
            return
        }
        val sourceWeight = sourceAlpha / outAlpha
        val existingWeight = existingAlpha * (1f - sourceAlpha) / outAlpha
        val red = (((color ushr 16) and 0xFF) * sourceWeight +
            ((existing ushr 16) and 0xFF) * existingWeight).toInt().coerceIn(0, 255)
        val green = (((color ushr 8) and 0xFF) * sourceWeight +
            ((existing ushr 8) and 0xFF) * existingWeight).toInt().coerceIn(0, 255)
        val blue = ((color and 0xFF) * sourceWeight +
            (existing and 0xFF) * existingWeight).toInt().coerceIn(0, 255)
        val alpha = (outAlpha * 255f).toInt().coerceIn(0, 255)
        pixels[index] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private fun strokeLoop(
        loop: List<ScreenPoint>,
        color: Int,
        strokeWidth: Float,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
    ) {
        if (loop.size < 2) return
        val radius = max(0.5f, strokeWidth / 2f)
        val limit = ceil(radius).toInt()
        for (index in loop.indices) {
            strokeSegment(
                start = loop[index],
                end = loop[(index + 1) % loop.size],
                color = color,
                radius = radius,
                limit = limit,
                width = width,
                height = height,
                pixels = pixels,
                depth = depth,
            )
        }
    }

    private fun strokeSegment(
        start: ScreenPoint,
        end: ScreenPoint,
        color: Int,
        radius: Float,
        limit: Int,
        width: Int,
        height: Int,
        pixels: IntArray,
        depth: FloatArray,
    ) {
        val startW = (1.0 / start.depth).toFloat()
        val endW = (1.0 / end.depth).toFloat()
        val dx = end.x - start.x
        val dy = end.y - start.y
        val steps = ceil(max(abs(dx), abs(dy))).toInt().coerceAtLeast(1)
        val radiusSquared = radius * radius + 0.25f
        for (step in 0..steps) {
            val t = step.toFloat() / steps
            val centerX = start.x + dx * t
            val centerY = start.y + dy * t
            val centerW = startW + (endW - startW) * t
            if (centerW <= 0f) continue
            val baseX = floor(centerX).toInt()
            val baseY = floor(centerY).toInt()
            for (offsetY in -limit..limit) {
                val y = baseY + offsetY
                if (y < 0 || y >= height) continue
                for (offsetX in -limit..limit) {
                    if (offsetX * offsetX + offsetY * offsetY > radiusSquared) continue
                    val x = baseX + offsetX
                    if (x < 0 || x >= width) continue
                    val index = y * width + x
                    // A small tolerance lets an outline win over the fill of its own face while a
                    // face nearer by more than a tenth of a percent still hides it.
                    if (centerW >= depth[index] * 0.999f) {
                        pixels[index] = color
                    }
                }
            }
        }
    }

    /**
     * The screen-space plane of `w = 1 / depth`: `w = a * x + b * y + c`.
     *
     * For a planar face this is exact, which is why the depth can be interpolated without a per-pixel
     * projection. A face seen edge-on projects to a line and has no plane; it is invisible and skipped.
     */
    private class Plane(val a: Float, val b: Float, val c: Float) {
        companion object {
            fun of(points: List<ScreenPoint>): Plane? {
                val p0 = points[0]
                var p1: ScreenPoint? = null
                for (index in 1 until points.size) {
                    val candidate = points[index]
                    if (abs(candidate.x - p0.x) > 1e-3f || abs(candidate.y - p0.y) > 1e-3f) {
                        p1 = candidate
                        break
                    }
                }
                p1 ?: return null

                var p2: ScreenPoint? = null
                var bestArea = 0f
                for (index in 1 until points.size) {
                    val candidate = points[index]
                    val area = abs(
                        (p1.x - p0.x) * (candidate.y - p0.y) -
                            (candidate.x - p0.x) * (p1.y - p0.y),
                    )
                    if (area > 1e-2f && area > bestArea) {
                        bestArea = area
                        p2 = candidate
                    }
                }
                p2 ?: return null

                val x1 = p0.x.toDouble()
                val y1 = p0.y.toDouble()
                val w1 = 1.0 / p0.depth
                val x2 = p1.x.toDouble()
                val y2 = p1.y.toDouble()
                val w2 = 1.0 / p1.depth
                val x3 = p2.x.toDouble()
                val y3 = p2.y.toDouble()
                val w3 = 1.0 / p2.depth

                val det = (x2 - x1) * (y3 - y1) - (x3 - x1) * (y2 - y1)
                if (abs(det) < 1e-9) return null
                val a = ((w2 - w1) * (y3 - y1) - (w3 - w1) * (y2 - y1)) / det
                val b = ((x2 - x1) * (w3 - w1) - (x3 - x1) * (w2 - w1)) / det
                val c = w1 - a * x1 - b * y1
                return Plane(a.toFloat(), b.toFloat(), c.toFloat())
            }
        }
    }
}
