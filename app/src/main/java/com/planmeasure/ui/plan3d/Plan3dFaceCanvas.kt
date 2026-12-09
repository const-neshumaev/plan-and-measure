package com.planmeasure.ui.plan3d

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDimensionFigure
import com.planmeasure.plan3d.Plan3dDimensionLayout
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dFaceGesture
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dLabelRect
import com.planmeasure.plan3d.Plan3dLabelSize
import com.planmeasure.plan3d.Plan3dOpeningBox
import com.planmeasure.plan3d.Plan3dOpeningDimension
import com.planmeasure.plan3d.Plan3dOpeningDimensions
import com.planmeasure.plan3d.Plan3dOpeningGrip
import com.planmeasure.plan3d.Plan3dOpeningKind
import com.planmeasure.plan3d.Plan3dOpeningRect
import com.planmeasure.plan3d.isSide
import com.planmeasure.plans.PlanPoint
import com.planmeasure.plans.PlanSize
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.plans.MISMATCH_MARK
import com.planmeasure.ui.plans.PlanViewport
import com.planmeasure.ui.plans.SheetMargin
import com.planmeasure.ui.plans.WorldTransform
import com.planmeasure.ui.plans.planTransform
import com.planmeasure.ui.plans.transformedBy
import com.planmeasure.units.Length
import com.planmeasure.units.LengthUnit

/**
 * Flat editor of one wall face (ADR 0031, 0035, 0037).
 *
 * The wall is a fixed rectangle of its real length and height; openings are rectangles that touch
 * the face edges at most. In [Plan3dFaceTool.SELECT] a tap selects, a tap on an opening edge or on
 * one of its labels opens the input of that side, a drag on the selected opening moves it and a drag
 * on a handle resizes it; in [Plan3dFaceTool.ADD] a drag draws a new opening and a tap places the
 * default size. The selected opening also shows the two bindings with dashed leader lines. The
 * canvas only previews a gesture: the document is written once, on release, through
 * [onUpdateOpening] or [onCreateOpening], so one gesture is one undo step.
 */
@Composable
internal fun Plan3dFaceCanvas(
    document: Plan3dDocument,
    face: Plan3dFace,
    mirrored: Boolean,
    tool: Plan3dFaceTool,
    addKind: Plan3dOpeningKind,
    selectedOpeningId: String?,
    viewport: PlanViewport,
    onViewportChange: (PlanViewport) -> Unit,
    onSelectOpening: (String?) -> Unit,
    onUpdateOpening: (String, Plan3dOpeningBox) -> Unit,
    onCreateOpening: (Plan3dOpeningKind, Plan3dOpeningBox) -> Unit,
    onTapDimension: (String, Plan3dOpeningDimension, Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val unitLabel = stringResource(document.unit.labelRes())
    val rects = remember(document, face) { Plan3dGeometry.openingRects(document, face) }
    val world = PlanSize(face.lengthMm, face.heightMm)

    var draftBox by remember(document.id, face.edgeId) {
        mutableStateOf<Plan3dOpeningBox?>(null)
    }
    var draftId by remember(document.id, face.edgeId) { mutableStateOf<String?>(null) }
    var addPreview by remember(document.id, face.edgeId) {
        mutableStateOf<Plan3dOpeningBox?>(null)
    }

    val effectiveRects = remember(rects, draftBox, draftId) {
        rects.map { rect ->
            val box = draftBox
            if (box != null && rect.opening.id == draftId) rect.withBox(box, face) else rect
        }
    }
    val flaggedIds = remember(effectiveRects) {
        val invalid = effectiveRects.filter { !it.isValid }.map { it.opening.id }
        invalid.toSet() + Plan3dGeometry.overlappingOpeningIds(effectiveRects)
    }
    val selectedRect = effectiveRects.firstOrNull { it.opening.id == selectedOpeningId }
    // The selected opening is painted last, above the others: overlapping openings used to hide
    // the one being edited, leaving its handles floating over a neighbour.
    val drawOrder = remember(effectiveRects, selectedOpeningId) {
        effectiveRects.sortedBy { it.opening.id == selectedOpeningId }
    }

    // Every opening shows the four measurements of its sides, selected or not, so the face reads
    // like a plan drawing; only the bindings need the selected opening (ADR 0037).
    val openingLabels = remember(effectiveRects, document.unit, unitLabel, labelStyle, textMeasurer) {
        effectiveRects.associate { rect ->
            rect.opening.id to dimensionLabelLayouts(
                rect = rect,
                unit = document.unit,
                unitLabel = unitLabel,
                measurer = textMeasurer,
                style = labelStyle,
            )
        }
    }
    val wallLengthLabel = remember(face.lengthMm, document.unit, unitLabel) {
        textMeasurer.measure(
            AnnotatedString(
                "${Length.format(face.lengthMm.toString(), document.unit)} $unitLabel",
            ),
            labelStyle,
        )
    }
    val wallHeightLabel = remember(face.heightMm, document.unit, unitLabel) {
        textMeasurer.measure(
            AnnotatedString(
                "${Length.format(face.heightMm.toString(), document.unit)} $unitLabel",
            ),
            labelStyle,
        )
    }

    val liveViewport = rememberUpdatedState(viewport)
    val liveOnViewportChange = rememberUpdatedState(onViewportChange)
    val liveOnSelectOpening = rememberUpdatedState(onSelectOpening)
    val liveOnUpdateOpening = rememberUpdatedState(onUpdateOpening)
    val liveOnCreateOpening = rememberUpdatedState(onCreateOpening)
    val liveRects = rememberUpdatedState(rects)
    val liveFace = rememberUpdatedState(face)
    val liveMirrored = rememberUpdatedState(mirrored)
    val liveSelectedId = rememberUpdatedState(selectedOpeningId)
    val liveOnTapDimension = rememberUpdatedState(onTapDimension)
    val liveOpeningLabels = rememberUpdatedState(openingLabels)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            // The tool and the kind restart the detector; the selection and the document do not,
            // because they change while a finger is already on the canvas.
            .pointerInput(document.id, face.edgeId, tool, addKind) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val currentFace = liveFace.value
                    val mirroredNow = liveMirrored.value
                    val transform = planTransform(
                        canvas = Size(size.width.toFloat(), size.height.toFloat()),
                        world = PlanSize(currentFace.lengthMm, currentFace.heightMm),
                        viewport = liveViewport.value,
                        padding = SheetMargin.toPx(),
                        panMargin = PAN_MARGIN.toPx(),
                    )
                    val downPoint = transform.toFacePoint(down.position, currentFace, mirroredNow)
                    val snapMm = (SNAP_DISTANCE.toPx() / transform.scale).toDouble()
                    val handleMm = (HANDLE_HIT_RADIUS.toPx() / transform.scale).toDouble()

                    val selected = liveRects.value
                        .firstOrNull { it.opening.id == liveSelectedId.value }
                    val selectedBox = selected?.let { Plan3dFaceGesture.boxOf(it) }
                    var dragId: String? = null
                    var grip = Plan3dOpeningGrip.BODY
                    var startBox: Plan3dOpeningBox? = null
                    if (tool == Plan3dFaceTool.SELECT && selected != null && selectedBox != null) {
                        val hitGrip = Plan3dFaceGesture.gripAt(
                            box = selectedBox,
                            offsetMm = downPoint.offsetMm,
                            bottomMm = downPoint.bottomMm,
                            radiusMm = handleMm,
                        )
                        if (hitGrip != null) {
                            dragId = selected.opening.id
                            grip = hitGrip
                            startBox = selectedBox
                        } else if (contains(selected, downPoint)) {
                            dragId = selected.opening.id
                            grip = Plan3dOpeningGrip.BODY
                            startBox = selectedBox
                        }
                    }
                    val tapId = hitOpening(
                        rects = liveRects.value,
                        point = downPoint,
                        selectedId = liveSelectedId.value,
                    )?.opening?.id

                    // Labels of every opening are tappable while nothing is selected; once one
                    // opening is selected, only its own labels stay visible and tappable.
                    // Tapping a side edge also opens its number, like a wall on a plan (ADR 0037).
                    val labelRects = liveSelectedId.value?.let { selectedId ->
                        liveRects.value.filter { it.opening.id == selectedId }
                    } ?: liveRects.value
                    val labelEntries = labelRects.flatMap { rect ->
                        val layouts = liveOpeningLabels.value[rect.opening.id].orEmpty()
                        Plan3dDimensionLayout.figures(
                            box = Plan3dFaceGesture.boxOf(rect),
                            faceLengthMm = currentFace.lengthMm,
                            faceHeightMm = currentFace.heightMm,
                            mirrored = mirroredNow,
                            scalePxPerMm = transform.scale,
                            originXPx = transform.toPx(PlanPoint(0.0, 0.0)).x,
                            originYPx = transform.toPx(PlanPoint(0.0, 0.0)).y,
                            labelGapPx = DIMENSION_LABEL_GAP.toPx(),
                            canvasWidthPx = size.width.toFloat(),
                            canvasHeightPx = size.height.toFloat(),
                            includeBindings = rect.opening.id == liveSelectedId.value,
                            measuredSides = Plan3dOpeningDimensions.measuredSides(rect),
                            showUnmeasured = rect.opening.id == liveSelectedId.value,
                            placeholderSize = markerSize(),
                            sizeOf = { dimension ->
                                layouts[dimension].toLabelSize()
                            },
                        ).map { (dimension, figure) ->
                            LabelEntry(rect.opening.id, dimension, figure)
                        }
                    }
                    val labelHit = labelEntries
                        .filter {
                            it.figure.label.contains(
                                down.position.x,
                                down.position.y,
                                LABEL_TOUCH_RADIUS.toPx(),
                            )
                        }
                        .minByOrNull {
                            Offset(
                                it.figure.label.centerXPx - down.position.x,
                                it.figure.label.centerYPx - down.position.y,
                            ).getDistance()
                        }
                    val edgeHit = if (tool == Plan3dFaceTool.SELECT) {
                        liveRects.value
                            .mapNotNull { rect ->
                                Plan3dDimensionLayout.sideAt(
                                    box = Plan3dFaceGesture.boxOf(rect),
                                    faceLengthMm = currentFace.lengthMm,
                                    faceHeightMm = currentFace.heightMm,
                                    mirrored = mirroredNow,
                                    scalePxPerMm = transform.scale,
                                    originXPx = transform.toPx(PlanPoint(0.0, 0.0)).x,
                                    originYPx = transform.toPx(PlanPoint(0.0, 0.0)).y,
                                    xPx = down.position.x,
                                    yPx = down.position.y,
                                    tolerancePx = EDGE_TOUCH_RADIUS.toPx(),
                                )?.let { hit ->
                                    EdgeEntry(rect.opening.id, hit.dimension, hit.distancePx)
                                }
                            }
                            .minByOrNull { it.distancePx }
                    } else {
                        null
                    }
                    // A binding points at a gap, so its dashed leader is a touch target as well as
                    // its label.
                    val leaderHit = labelEntries
                        .filter { it.figure.leader }
                        .map { it to it.figure.distanceTo(down.position.x, down.position.y) }
                        .filter { it.second <= EDGE_TOUCH_RADIUS.toPx() }
                        .minByOrNull { it.second }
                        ?.first

                    var moved = false
                    var finished = false
                    var pinch: PointerEvent? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) {
                                pinch = event
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) {
                                finished = true
                                break
                            }
                            if (!moved &&
                                (change.position - down.position).getDistance() >
                                viewConfiguration.touchSlop
                            ) {
                                moved = true
                            }
                            if (!moved) continue
                            change.consume()
                            val point = transform.toFacePoint(
                                change.position,
                                currentFace,
                                mirroredNow,
                            )
                            if (tool == Plan3dFaceTool.ADD) {
                                addPreview = Plan3dFaceGesture.draw(
                                    anchorOffsetMm = downPoint.offsetMm,
                                    anchorBottomMm = downPoint.bottomMm,
                                    currentOffsetMm = point.offsetMm,
                                    currentBottomMm = point.bottomMm,
                                    faceLengthMm = currentFace.lengthMm,
                                    faceHeightMm = currentFace.heightMm,
                                    snapDistanceMm = snapMm,
                                )
                            } else {
                                val id = dragId
                                val box = startBox
                                if (id != null && box != null) {
                                    val next = if (grip == Plan3dOpeningGrip.BODY) {
                                        Plan3dFaceGesture.move(
                                            box = box,
                                            dxMm = point.offsetMm - downPoint.offsetMm,
                                            dyMm = point.bottomMm - downPoint.bottomMm,
                                            faceLengthMm = currentFace.lengthMm,
                                            faceHeightMm = currentFace.heightMm,
                                            snapDistanceMm = snapMm,
                                        )
                                    } else {
                                        Plan3dFaceGesture.resize(
                                            box = box,
                                            grip = grip,
                                            targetOffsetMm = point.offsetMm,
                                            targetBottomMm = point.bottomMm,
                                            faceLengthMm = currentFace.lengthMm,
                                            faceHeightMm = currentFace.heightMm,
                                            snapDistanceMm = snapMm,
                                        )
                                    }
                                    draftBox = next
                                    draftId = id
                                }
                            }
                        }
                        pinch?.let { first ->
                            // A second finger cancels the draft and turns the gesture into a view
                            // gesture, so a pinch never moves or resizes an opening.
                            draftBox = null
                            draftId = null
                            addPreview = null
                            var previous = first
                            while (true) {
                                val zoom = previous.calculateZoom()
                                val pan = previous.calculatePan()
                                if ((zoom.isFinite() && zoom > 0f && zoom != 1f) ||
                                    pan != Offset.Zero
                                ) {
                                    val canvas = Size(size.width.toFloat(), size.height.toFloat())
                                    val padding = SheetMargin.toPx()
                                    val focus = previous.changes
                                        .filter { it.pressed }
                                        .map { it.position }
                                        .reduceOrNull { a, b -> a + b }
                                        ?.let { sum ->
                                            val count = previous.changes.count { it.pressed }
                                            Offset(sum.x / count, sum.y / count)
                                        }
                                        ?: down.position
                                    val live = liveFace.value
                                    liveOnViewportChange.value(
                                        liveViewport.value.transformedBy(
                                            canvas = canvas,
                                            world = PlanSize(live.lengthMm, live.heightMm),
                                            padding = padding,
                                            zoomChange = zoom,
                                            panChange = pan,
                                            focus = focus,
                                            panMargin = PAN_MARGIN.toPx(),
                                        ),
                                    )
                                }
                                previous.changes.forEach { it.consume() }
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } < 2) break
                                previous = event
                            }
                        }
                    } finally {
                        if (finished && pinch == null) {
                            val tap = if (!moved) {
                                (labelHit ?: leaderHit)?.let {
                                    DimensionTap(
                                        openingId = it.openingId,
                                        dimension = it.dimension,
                                        anchor = Offset(
                                            it.figure.label.centerXPx,
                                            it.figure.label.centerYPx,
                                        ),
                                    )
                                } ?: edgeHit?.let { hit ->
                                    val label = labelEntries.firstOrNull {
                                        it.openingId == hit.openingId &&
                                            it.dimension == hit.dimension
                                    }?.figure?.label
                                    DimensionTap(
                                        openingId = hit.openingId,
                                        dimension = hit.dimension,
                                        anchor = label?.let {
                                            Offset(it.centerXPx, it.centerYPx)
                                        } ?: down.position,
                                    )
                                }
                            } else {
                                null
                            }
                            if (tap != null) {
                                liveOnTapDimension.value(
                                    tap.openingId,
                                    tap.dimension,
                                    tap.anchor,
                                )
                            } else if (tool == Plan3dFaceTool.ADD) {
                                val drawn = addPreview
                                when {
                                    drawn != null && moved -> {
                                        if (Plan3dFaceGesture.isDrawn(
                                                drawn,
                                                currentFace.lengthMm,
                                                currentFace.heightMm,
                                            )
                                        ) {
                                            liveOnCreateOpening.value(addKind, drawn)
                                        }
                                    }

                                    !moved && tapId != null -> {
                                        liveOnSelectOpening.value(tapId)
                                    }

                                    !moved -> {
                                        val insideFace =
                                            downPoint.offsetMm in 0.0..currentFace.lengthMm &&
                                                downPoint.bottomMm in 0.0..currentFace.heightMm
                                        if (insideFace) {
                                            liveOnCreateOpening.value(
                                                addKind,
                                                Plan3dFaceGesture.defaultBox(
                                                    face = currentFace,
                                                    kind = addKind,
                                                    centerOffsetMm = downPoint.offsetMm,
                                                ),
                                            )
                                        }
                                    }
                                }
                            } else {
                                val id = dragId
                                val box = draftBox
                                if (id != null && box != null) {
                                    liveOnUpdateOpening.value(id, box)
                                } else {
                                    // A one-finger gesture on an unselected opening only selects it:
                                    // transforming always starts from the selected object.
                                    liveOnSelectOpening.value(tapId)
                                }
                            }
                        }
                        draftBox = null
                        draftId = null
                        addPreview = null
                    }
                }
            },
    ) {
        val padding = SheetMargin.toPx()
        val transform = planTransform(
            canvas = Size(size.width, size.height),
            world = world,
            viewport = viewport,
            padding = padding,
            panMargin = PAN_MARGIN.toPx(),
        )
        val topLeft = transform.toPx(PlanPoint(0.0, 0.0))
        val bottomRight = transform.toPx(PlanPoint(face.lengthMm, face.heightMm))
        val wallRect = Path().apply {
            moveTo(topLeft.x, topLeft.y)
            lineTo(bottomRight.x, topLeft.y)
            lineTo(bottomRight.x, bottomRight.y)
            lineTo(topLeft.x, bottomRight.y)
            close()
        }
        drawPath(wallRect, color = colors.surfaceVariant)
        drawPath(wallRect, color = colors.outline, style = Stroke(width = 1.5f.dp.toPx()))

        drawOrder.forEach { rect ->
            val path = boxPath(
                box = Plan3dFaceGesture.boxOf(rect),
                face = face,
                transform = transform,
                mirrored = mirrored,
            )
            val active = rect.opening.id == selectedOpeningId
            val flagged = rect.opening.id in flaggedIds
            // Selection is a halo and a tint, not a thicker outline: every side keeps its own
            // measured/unmeasured stroke on top, so selecting an opening never hides that state.
            if (active) {
                drawPath(
                    path = path,
                    color = colors.primary.copy(alpha = 0.18f),
                    style = Stroke(width = 8.dp.toPx()),
                )
            }
            val fill = when {
                flagged -> colors.errorContainer
                active -> colors.primary.copy(alpha = 0.25f)
                else -> colors.surface
            }
            drawPath(path, color = fill)
            drawPath(
                path = path,
                color = if (flagged) colors.error else colors.outline,
                style = Stroke(
                    width = if (flagged) 3.dp.toPx() else 1.5f.dp.toPx(),
                ),
            )
        }

        // A measured side is an annotation of the drawing, not the drawing itself: it gets the
        // accent colour and a thicker line, while an unmeasured side stays a plain outline, exactly
        // like a measured wall on a plan (ADR 0049). The strokes are drawn for every opening, even
        // while another one is selected; only labels and unmeasured markers follow the selection.
        fun drawDimensions(
            rect: Plan3dOpeningRect,
            withBindings: Boolean,
            showUnmeasured: Boolean,
            drawSides: Boolean,
            drawLabels: Boolean,
        ) {
            val mismatched = Plan3dOpeningDimensions.mismatchedDimensions(rect)
            val layouts = openingLabels[rect.opening.id].orEmpty()
            val figures = Plan3dDimensionLayout.figures(
                box = Plan3dFaceGesture.boxOf(rect),
                faceLengthMm = face.lengthMm,
                faceHeightMm = face.heightMm,
                mirrored = mirrored,
                scalePxPerMm = transform.scale,
                originXPx = topLeft.x,
                originYPx = topLeft.y,
                labelGapPx = DIMENSION_LABEL_GAP.toPx(),
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                includeBindings = withBindings,
                measuredSides = Plan3dOpeningDimensions.measuredSides(rect),
                showUnmeasured = showUnmeasured,
                placeholderSize = markerSize(),
                sizeOf = { dimension -> layouts[dimension].toLabelSize() },
            )
            figures.forEach { (dimension, figure) ->
                if (drawSides && dimension.isSide && !figure.placeholder) {
                    val differs = dimension in mismatched
                    drawLine(
                        color = if (differs) colors.error else colors.primary,
                        start = Offset(figure.startXPx, figure.startYPx),
                        end = Offset(figure.endXPx, figure.endYPx),
                        strokeWidth = if (differs) 3.dp.toPx() else 2.5f.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                if (!drawLabels) return@forEach
                when {
                    figure.leader -> drawDimensionFigure(
                        figure = figure,
                        layout = layouts[dimension],
                        lineColor = colors.tertiary,
                        labelFill = colors.tertiaryContainer,
                        labelContent = colors.onTertiaryContainer,
                    )

                    figure.placeholder -> drawEmptyMarker(figure.label, colors.primary)

                    else -> {
                        val differs = dimension in mismatched
                        drawLabelChip(
                            rect = figure.label,
                            layout = layouts[dimension],
                            fill = if (differs) {
                                colors.errorContainer
                            } else {
                                colors.primaryContainer
                            },
                            content = if (differs) {
                                colors.onErrorContainer
                            } else {
                                colors.onPrimaryContainer
                            },
                        )
                    }
                }
            }
        }

        drawCenteredLabel(
            layout = wallLengthLabel,
            center = Offset(
                x = (topLeft.x + bottomRight.x) / 2f,
                y = (topLeft.y - wallLengthLabel.size.height / 2f - 4.dp.toPx())
                    .coerceAtLeast(2.dp.toPx()),
            ),
            color = colors.onSurfaceVariant,
        )
        drawText(
            textLayoutResult = wallHeightLabel,
            topLeft = Offset(
                x = (bottomRight.x + 6.dp.toPx()).coerceAtMost(
                    size.width - wallHeightLabel.size.width - 2.dp.toPx(),
                ),
                y = (topLeft.y + bottomRight.y - wallHeightLabel.size.height) / 2f,
            ),
            color = colors.onSurfaceVariant,
        )

        // Side strokes belong to every opening; labels of measured sides follow the selection:
        // with nothing selected all of them show, with one selected only its own numbers and the
        // empty markers of its unmeasured sides remain (ADR 0048, 0049).
        val showAllLabels = selectedOpeningId == null
        drawOrder.forEach { rect ->
            drawDimensions(
                rect = rect,
                withBindings = false,
                showUnmeasured = false,
                drawSides = true,
                drawLabels = showAllLabels,
            )
        }

        addPreview?.let { box ->
            val path = boxPath(box, face, transform, mirrored)
            drawPath(path, color = colors.primary.copy(alpha = 0.18f))
            drawPath(
                path = path,
                color = colors.primary,
                style = Stroke(
                    width = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(8.dp.toPx(), 6.dp.toPx()),
                    ),
                ),
            )
            drawCenteredLabel(
                layout = textMeasurer.measure(
                    AnnotatedString(
                        "${Length.format(box.widthMm.toString(), document.unit)} × " +
                            Length.format(box.heightMm.toString(), document.unit),
                    ),
                    labelStyle,
                ),
                center = transform.toPx(
                    PlanPoint(
                        faceLocalToWorld(face.lengthMm, box.centerOffsetMm, mirrored),
                        face.heightMm - box.centerBottomMm,
                    ),
                ),
                color = colors.primary,
            )
        }

        selectedRect?.let { rect ->
            drawDimensions(
                rect = rect,
                withBindings = true,
                showUnmeasured = true,
                drawSides = false,
                drawLabels = true,
            )
            drawResizeHandles(
                box = Plan3dFaceGesture.boxOf(rect),
                face = face,
                mirrored = mirrored,
                transform = transform,
                centerColor = colors.surface,
                ringColor = colors.primary,
            )
        }
    }
}

private val SNAP_DISTANCE = 12.dp
private val HANDLE_HIT_RADIUS = 20.dp

/** Free room left between the panned wall and the canvas edge, so the wall end is visible. */
private val PAN_MARGIN = 24.dp

/** Distance from an opening edge within which a tap belongs to that side. */
private val EDGE_TOUCH_RADIUS = 10.dp

/** Distance from a dimension line to its label, in screen pixels. */
private val DIMENSION_LABEL_GAP = 2.dp

/** Side of the square marker standing for an unmeasured side of the selected opening. */
private val UNMEASURED_MARKER = 18.dp

/** Size of the empty unmeasured-side marker in pixels. */
private fun Density.markerSize(): Plan3dLabelSize =
    Plan3dLabelSize(UNMEASURED_MARKER.toPx(), UNMEASURED_MARKER.toPx())

/** Extra touch area around a dimension label, so a word does not have to be hit exactly. */
private val LABEL_TOUCH_RADIUS = 8.dp

/** A point on the face in local millimeters: from the start of the edge and from the floor. */
private data class FacePoint(val offsetMm: Double, val bottomMm: Double)

/** A dimension label of some opening, used to hit the label under a finger. */
private data class LabelEntry(
    val openingId: String,
    val dimension: Plan3dOpeningDimension,
    val figure: Plan3dDimensionFigure,
)

/** An opening edge under a finger. */
private data class EdgeEntry(
    val openingId: String,
    val dimension: Plan3dOpeningDimension,
    val distancePx: Float,
)

/** What a tap opens: the opening, its number and where to put the card. */
private data class DimensionTap(
    val openingId: String,
    val dimension: Plan3dOpeningDimension,
    val anchor: Offset,
)

private fun WorldTransform.toFacePoint(
    position: Offset,
    face: Plan3dFace,
    mirrored: Boolean,
): FacePoint {
    val point = toWorld(position)
    return FacePoint(
        offsetMm = if (mirrored) face.lengthMm - point.x else point.x,
        bottomMm = face.heightMm - point.y,
    )
}

private fun contains(rect: Plan3dOpeningRect, point: FacePoint): Boolean =
    point.offsetMm >= rect.offsetMm &&
        point.offsetMm <= rect.offsetMm + rect.widthMm &&
        point.bottomMm >= rect.bottomMm &&
        point.bottomMm <= rect.bottomMm + rect.heightMm

private fun hitOpening(
    rects: List<Plan3dOpeningRect>,
    point: FacePoint,
    selectedId: String?,
): Plan3dOpeningRect? = rects
    .sortedBy { it.opening.id == selectedId }
    .lastOrNull { contains(it, point) }

private fun Plan3dOpeningRect.withBox(
    box: Plan3dOpeningBox,
    face: Plan3dFace,
): Plan3dOpeningRect = copy(
    offsetMm = box.offsetMm,
    bottomMm = box.bottomMm,
    widthMm = box.widthMm,
    heightMm = box.heightMm,
    problem = Plan3dGeometry.boxProblem(box, face.lengthMm, face.heightMm),
)

/** Maps a local coordinate from the start of the wall to the horizontal axis of the face screen. */
private fun faceLocalToWorld(lengthMm: Double, localMm: Double, mirrored: Boolean): Double =
    if (mirrored) lengthMm - localMm else localMm

private fun boxPath(
    box: Plan3dOpeningBox,
    face: Plan3dFace,
    transform: WorldTransform,
    mirrored: Boolean,
): Path {
    // Both sides are mirrored, not just the left one: otherwise the rectangle would be shifted
    // by its own width on a face that is seen from the inside (ADR 0034).
    val (left, right) = Plan3dFaceGesture.displayedSpan(box, face.lengthMm, mirrored)
    val top = face.heightMm - box.bottomMm - box.heightMm
    val bottom = top + box.heightMm
    val a = transform.toPx(PlanPoint(left, top))
    val b = transform.toPx(PlanPoint(right, bottom))
    return Path().apply {
        moveTo(a.x, a.y)
        lineTo(b.x, a.y)
        lineTo(b.x, b.y)
        lineTo(a.x, b.y)
        close()
    }
}

private fun DrawScope.drawDimensionFigure(
    figure: Plan3dDimensionFigure,
    layout: TextLayoutResult?,
    lineColor: Color,
    labelFill: Color,
    labelContent: Color,
) {
    val stroke = 1.dp.toPx()
    val tick = 4.dp.toPx()
    val start = Offset(figure.startXPx, figure.startYPx)
    val end = Offset(figure.endXPx, figure.endYPx)
    if (figure.lengthPx >= 1f) {
        drawLine(
            color = lineColor,
            start = start,
            end = end,
            strokeWidth = stroke,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
        )
        val nx = if (figure.isHorizontal) 0f else tick
        val ny = if (figure.isHorizontal) tick else 0f
        drawLine(
            color = lineColor,
            start = Offset(start.x - nx, start.y - ny),
            end = Offset(start.x + nx, start.y + ny),
            strokeWidth = stroke,
        )
        drawLine(
            color = lineColor,
            start = Offset(end.x - nx, end.y - ny),
            end = Offset(end.x + nx, end.y + ny),
            strokeWidth = stroke,
        )
    }
    drawLabelChip(figure.label, layout, labelFill, labelContent)
}

/** A rounded background behind a dimension value, the same chip a plan and a survey use. */
private fun DrawScope.drawLabelChip(
    rect: Plan3dLabelRect,
    layout: TextLayoutResult?,
    fill: Color,
    content: Color,
) {
    layout ?: return
    val paddingX = 5.dp.toPx()
    val paddingY = 2.dp.toPx()
    val height = layout.size.height + 2 * paddingY
    drawRoundRect(
        color = fill,
        topLeft = Offset(rect.leftPx - paddingX, rect.topPx - paddingY),
        size = Size(layout.size.width + 2 * paddingX, height),
        cornerRadius = CornerRadius(height / 2f),
    )
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(rect.leftPx, rect.topPx),
        color = content,
    )
}

/**
 * A small empty marker of an unmeasured side: a hollow chip with a plus, so a selected opening
 * shows which sides still have no measurement. It carries no number on purpose.
 */
private fun DrawScope.drawEmptyMarker(rect: Plan3dLabelRect, color: Color) {
    val radius = CornerRadius(rect.heightPx / 2f)
    val topLeft = Offset(rect.leftPx, rect.topPx)
    val size = Size(rect.widthPx, rect.heightPx)
    drawRoundRect(
        color = color.copy(alpha = 0.10f),
        topLeft = topLeft,
        size = size,
        cornerRadius = radius,
    )
    drawRoundRect(
        color = color,
        topLeft = topLeft,
        size = size,
        cornerRadius = radius,
        style = Stroke(width = 1.dp.toPx()),
    )
    val arm = rect.widthPx * 0.22f
    val stroke = 1.2f.dp.toPx()
    drawLine(
        color = color,
        start = Offset(rect.centerXPx - arm, rect.centerYPx),
        end = Offset(rect.centerXPx + arm, rect.centerYPx),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(rect.centerXPx, rect.centerYPx - arm),
        end = Offset(rect.centerXPx, rect.centerYPx + arm),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
}

/**
 * Text layouts of the numbers of one opening, measured once for a given rect and unit.
 *
 * Only a measured side gets text; an unmeasured side returns an empty layout and the layout layer
 * draws an empty marker instead. The two bindings always have a value because they are positions.
 * Hit testing and drawing call this separately but get the same sizes. A side whose measurement
 * the rectangle cannot hold carries the `≈` mark.
 */
private fun dimensionLabelLayouts(
    rect: Plan3dOpeningRect,
    unit: LengthUnit,
    unitLabel: String,
    measurer: TextMeasurer,
    style: TextStyle,
): Map<Plan3dOpeningDimension, TextLayoutResult> =
    Plan3dOpeningDimension.entries.associateWith { dimension ->
        val value = if (dimension.isSide) {
            Plan3dOpeningDimensions.measuredMm(rect, dimension)
        } else {
            Plan3dOpeningDimensions.displayedMm(rect, dimension)
        }
        val mark = if (Plan3dOpeningDimensions.isMismatched(rect, dimension)) {
            MISMATCH_MARK
        } else {
            ""
        }
        val text = if (value == null) {
            ""
        } else {
            "$mark${Length.format(value.toString(), unit)} $unitLabel"
        }
        measurer.measure(AnnotatedString(text), style)
    }

private fun TextLayoutResult?.toLabelSize(): Plan3dLabelSize = Plan3dLabelSize(
    widthPx = this?.size?.width?.toFloat() ?: 0f,
    heightPx = this?.size?.height?.toFloat() ?: 0f,
)

private fun DrawScope.drawResizeHandles(
    box: Plan3dOpeningBox,
    face: Plan3dFace,
    mirrored: Boolean,
    transform: WorldTransform,
    centerColor: Color,
    ringColor: Color,
) {
    val radius = 5.dp.toPx()
    val points = listOf(
        PlanPoint(
            faceLocalToWorld(face.lengthMm, box.offsetMm, mirrored),
            face.heightMm - box.bottomMm,
        ),
        PlanPoint(
            faceLocalToWorld(face.lengthMm, box.offsetMm, mirrored),
            face.heightMm - box.topMm,
        ),
        PlanPoint(
            faceLocalToWorld(face.lengthMm, box.rightMm, mirrored),
            face.heightMm - box.bottomMm,
        ),
        PlanPoint(
            faceLocalToWorld(face.lengthMm, box.rightMm, mirrored),
            face.heightMm - box.topMm,
        ),
    )
    points.forEach { point ->
        val center = transform.toPx(point)
        drawCircle(color = centerColor, radius = radius, center = center)
        drawCircle(
            color = ringColor,
            radius = radius,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

private fun DrawScope.drawCenteredLabel(
    layout: TextLayoutResult?,
    center: Offset,
    color: Color,
) {
    if (layout == null) return
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(
            x = center.x - layout.size.width / 2f,
            y = center.y - layout.size.height / 2f,
        ),
        color = color,
    )
}
