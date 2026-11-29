package com.planmeasure.export

import com.planmeasure.measurements.MeasurementList
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plans.PlanDocument
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.survey.SurveyDocument

/** Why the document was built: a single object, a folder or a whole project. */
enum class ExportDocumentKind { PROJECT, FOLDER, OBJECT }

/**
 * Kind of a source object in an export.
 *
 * Every [ProjectObjectKind] maps to one export kind through [toExportItemKind]. A standalone 3D
 * plan can still be exported through [ExportScope.Plan3d] without a project (ADR 0038).
 */
enum class ExportItemKind {
    MEASUREMENT_LIST,
    PLAN,
    PLAN_3D,
    SURVEY,
}

/** Maps a project reference kind to the kind of the exported object. */
fun ProjectObjectKind.toExportItemKind(): ExportItemKind = when (this) {
    ProjectObjectKind.MEASUREMENT_LIST -> ExportItemKind.MEASUREMENT_LIST
    ProjectObjectKind.PLAN -> ExportItemKind.PLAN
    ProjectObjectKind.PLAN_3D -> ExportItemKind.PLAN_3D
    ProjectObjectKind.SURVEY -> ExportItemKind.SURVEY
}

/** Identity of an exported object inside one export. */
data class ExportItemKey(
    val kind: ExportItemKind,
    val refId: String,
)

/**
 * One source object of an export.
 *
 * The document is kept whole instead of being flattened into strings: a renderer needs geometry,
 * dimensions, comments and the document unit, and a future SVG or DXF renderer will reuse the same
 * objects. [name] and [id] are lifted here so ordering and naming do not depend on the concrete type.
 */
sealed interface ExportItem {
    val kind: ExportItemKind
    val id: String
    val name: String

    data class Measurements(val document: MeasurementList) : ExportItem {
        override val kind: ExportItemKind = ExportItemKind.MEASUREMENT_LIST
        override val id: String get() = document.id
        override val name: String get() = document.name
    }

    data class Plan(val document: PlanDocument) : ExportItem {
        override val kind: ExportItemKind = ExportItemKind.PLAN
        override val id: String get() = document.id
        override val name: String get() = document.name
    }

    data class Plan3d(val document: Plan3dDocument) : ExportItem {
        override val kind: ExportItemKind = ExportItemKind.PLAN_3D
        override val id: String get() = document.id
        override val name: String get() = document.name
    }

    data class Survey(val document: SurveyDocument) : ExportItem {
        override val kind: ExportItemKind = ExportItemKind.SURVEY
        override val id: String get() = document.id
        override val name: String get() = document.name
    }
}

/** Objects of one kind inside a folder, in the order they should appear. */
data class ExportGroup(
    val kind: ExportItemKind,
    val items: List<ExportItem>,
)

/**
 * A folder of the export tree.
 *
 * [title] is blank for the project root. Own [groups] come before [children], so a folder is a
 * section of the document and its subfolders follow it. [depth] is used only by renderers for
 * indentation and heading sizes.
 */
data class ExportSection(
    val title: String,
    val depth: Int,
    val groups: List<ExportGroup> = emptyList(),
    val children: List<ExportSection> = emptyList(),
) {
    val itemCount: Int
        get() = groups.sumOf { it.items.size } + children.sumOf { it.itemCount }
}

/**
 * A format-independent export document.
 *
 * [items] is used for a single object export, while [sections] describe a project or a folder.
 * [skippedObjects] counts references whose documents are gone; they are omitted instead of
 * interrupting the export.
 */
data class ExportDocument(
    val title: String,
    val kind: ExportDocumentKind,
    val generatedAt: Long,
    val sections: List<ExportSection> = emptyList(),
    val items: List<ExportItem> = emptyList(),
    val projectName: String? = null,
    val folderPath: List<String> = emptyList(),
    val skippedObjects: Int = 0,
) {
    val itemCount: Int
        get() = if (kind == ExportDocumentKind.OBJECT) items.size else sections.sumOf { it.itemCount }
}
