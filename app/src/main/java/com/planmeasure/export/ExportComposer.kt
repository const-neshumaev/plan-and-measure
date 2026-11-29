package com.planmeasure.export

import com.planmeasure.measurements.MeasurementList
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plans.PlanDocument
import com.planmeasure.projects.ProjectDocument
import com.planmeasure.projects.ProjectFolder
import com.planmeasure.projects.ProjectObjectKey
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.projects.ProjectObjectRef
import com.planmeasure.projects.key
import com.planmeasure.survey.SurveyDocument

/**
 * Builds a format-independent export document from live sources.
 *
 * The project tree is walked independently of the screen: collapsed folders, the current scroll
 * position and the selected row do not change what is exported. Within a folder its own objects
 * come first, grouped as measurement lists, plans, 3D plans and surveys, and then its subfolders;
 * this makes a folder a section of the printed document (ADR 0028).
 *
 * 3D plans are not project objects yet, so a project tree never references them. A standalone 3D
 * plan is exported through [ExportScope.Plan3d] and the ordering below is ready for the day they
 * join projects (ADR 0038).
 *
 * References to documents that are no longer readable are skipped and counted in
 * [ExportDocument.skippedObjects]. The export still succeeds: a broken reference must not block
 * the rest of the project.
 */
object ExportComposer {

    private val groupOrder = listOf(
        ExportItemKind.MEASUREMENT_LIST,
        ExportItemKind.PLAN,
        ExportItemKind.PLAN_3D,
        ExportItemKind.SURVEY,
    )

    fun compose(
        scope: ExportScope,
        projects: List<ProjectDocument>,
        measurementLists: List<MeasurementList>,
        plans: List<PlanDocument>,
        surveys: List<SurveyDocument>,
        plans3d: List<Plan3dDocument> = emptyList(),
        generatedAt: Long = System.currentTimeMillis(),
    ): ExportDocument? {
        val live = liveItems(measurementLists, plans, surveys, plans3d)
        return when (scope) {
            is ExportScope.Object -> {
                val key = ExportItemKey(scope.kind.toExportItemKind(), scope.refId)
                val item = live[key] ?: return null
                val projectKey = ProjectObjectKey(scope.kind, scope.refId)
                val project = projects.firstOrNull { project ->
                    project.objects.any { it.key() == projectKey }
                }
                val ref = project?.objects?.firstOrNull { it.key() == projectKey }
                val path = if (project != null && ref?.folderId != null) {
                    folderPath(normalize(project), ref.folderId)
                } else {
                    emptyList()
                }
                ExportDocument(
                    title = item.name,
                    kind = ExportDocumentKind.OBJECT,
                    generatedAt = generatedAt,
                    items = listOf(item),
                    projectName = project?.name,
                    folderPath = path,
                )
            }

            is ExportScope.Plan3d -> {
                val item = live[ExportItemKey(ExportItemKind.PLAN_3D, scope.refId)]
                    ?: return null
                ExportDocument(
                    title = item.name,
                    kind = ExportDocumentKind.OBJECT,
                    generatedAt = generatedAt,
                    items = listOf(item),
                )
            }

            is ExportScope.Project -> {
                val project = projects.firstOrNull { it.id == scope.projectId } ?: return null
                val normalized = normalize(project)
                val root = buildSection(
                    project = normalized,
                    folderId = null,
                    title = "",
                    depth = 0,
                    live = live,
                    visited = mutableSetOf(),
                )
                ExportDocument(
                    title = project.name,
                    kind = ExportDocumentKind.PROJECT,
                    generatedAt = generatedAt,
                    sections = listOf(root),
                    projectName = project.name,
                    skippedObjects = countSkipped(
                        project = normalized,
                        live = live,
                        folderIds = null,
                    ),
                )
            }

            is ExportScope.Folder -> {
                val project = projects.firstOrNull { it.id == scope.projectId } ?: return null
                val normalized = normalize(project)
                val folder = normalized.folders.firstOrNull { it.id == scope.folderId }
                    ?: return null
                val path = folderPath(normalized, folder.id)
                val root = buildSection(
                    project = normalized,
                    folderId = folder.id,
                    title = folder.name,
                    depth = 0,
                    live = live,
                    visited = mutableSetOf(),
                )
                ExportDocument(
                    title = folder.name,
                    kind = ExportDocumentKind.FOLDER,
                    generatedAt = generatedAt,
                    sections = listOf(root),
                    projectName = project.name,
                    folderPath = path,
                    skippedObjects = countSkipped(
                        project = normalized,
                        live = live,
                        folderIds = subtreeFolderIds(normalized, folder.id),
                    ),
                )
            }
        }
    }

    /**
     * Ids of measurement lists the caller must load before [compose].
     *
     * Measurement list summaries do not contain measurements, so the UI loads only the documents
     * that belong to the requested scope. Plans, 3D plans and surveys are already held as full
     * documents.
     */
    fun measurementListIds(
        scope: ExportScope,
        project: ProjectDocument,
    ): Set<String> {
        val normalized = normalize(project)
        return when (scope) {
            is ExportScope.Object ->
                if (scope.kind == ProjectObjectKind.MEASUREMENT_LIST) setOf(scope.refId) else emptySet()

            is ExportScope.Plan3d -> emptySet()

            is ExportScope.Project -> normalized.objects
                .asSequence()
                .filter { it.kind == ProjectObjectKind.MEASUREMENT_LIST }
                .map { it.refId }
                .toSet()

            is ExportScope.Folder -> {
                val folders = subtreeFolderIds(normalized, scope.folderId)
                normalized.objects
                    .asSequence()
                    .filter {
                        it.kind == ProjectObjectKind.MEASUREMENT_LIST && it.folderId in folders
                    }
                    .map { it.refId }
                    .toSet()
            }
        }
    }

    private fun liveItems(
        measurementLists: List<MeasurementList>,
        plans: List<PlanDocument>,
        surveys: List<SurveyDocument>,
        plans3d: List<Plan3dDocument>,
    ): Map<ExportItemKey, ExportItem> = buildMap {
        measurementLists.forEach {
            put(
                ExportItemKey(ExportItemKind.MEASUREMENT_LIST, it.id),
                ExportItem.Measurements(it),
            )
        }
        plans.forEach {
            put(ExportItemKey(ExportItemKind.PLAN, it.id), ExportItem.Plan(it))
        }
        plans3d.forEach {
            put(ExportItemKey(ExportItemKind.PLAN_3D, it.id), ExportItem.Plan3d(it))
        }
        surveys.forEach {
            put(ExportItemKey(ExportItemKind.SURVEY, it.id), ExportItem.Survey(it))
        }
    }

    private fun buildSection(
        project: ProjectDocument,
        folderId: String?,
        title: String,
        depth: Int,
        live: Map<ExportItemKey, ExportItem>,
        visited: MutableSet<String>,
    ): ExportSection {
        val items = project.objects
            .filter { it.folderId == folderId }
            .distinctBy { it.key() }
            .mapNotNull { live[it.exportKey()] }
        val groups = groupOrder.mapNotNull { kind ->
            val grouped = items
                .filter { it.kind == kind }
                .sortedWith(
                    compareBy<ExportItem> { it.name.lowercase() }.thenBy { it.id },
                )
            if (grouped.isEmpty()) null else ExportGroup(kind, grouped)
        }
        val children = project.folders
            .filter { it.parentId == folderId }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { folder ->
                if (!visited.add(folder.id)) {
                    null
                } else {
                    buildSection(
                        project = project,
                        folderId = folder.id,
                        title = folder.name,
                        depth = depth + 1,
                        live = live,
                        visited = visited,
                    )
                }
            }
        return ExportSection(
            title = title,
            depth = depth,
            groups = groups,
            children = children,
        )
    }

    private fun countSkipped(
        project: ProjectDocument,
        live: Map<ExportItemKey, ExportItem>,
        folderIds: Set<String>?,
    ): Int = project.objects
        .asSequence()
        .filter { folderIds == null || it.folderId in folderIds }
        .distinctBy { it.key() }
        .count { it.exportKey() !in live }

    private fun ProjectObjectRef.exportKey(): ExportItemKey =
        ExportItemKey(kind.toExportItemKind(), refId)

    private fun subtreeFolderIds(project: ProjectDocument, folderId: String): Set<String> {
        val children = project.folders.groupBy { it.parentId }
        val result = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(folderId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!result.add(id)) continue
            children[id].orEmpty().forEach { queue.addLast(it.id) }
        }
        return result
    }

    private fun folderPath(project: ProjectDocument, folderId: String): List<String> {
        val byId = project.folders.associateBy { it.id }
        val path = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        var current: ProjectFolder? = byId[folderId]
        while (current != null && visited.add(current.id)) {
            path.add(0, current.name)
            current = current.parentId?.let { byId[it] }
        }
        return path
    }

    /**
     * Keeps a broken document exportable: a folder or reference pointing at a missing parent is
     * treated as a root row, the same way the project screen shows it.
     */
    private fun normalize(project: ProjectDocument): ProjectDocument {
        val folderIds = project.folders.mapTo(mutableSetOf()) { it.id }
        val folders = project.folders.map { folder ->
            val parentId = folder.parentId
            if (parentId != null && parentId !in folderIds) folder.copy(parentId = null) else folder
        }
        val objects = project.objects.map { ref ->
            val folderId = ref.folderId
            if (folderId != null && folderId !in folderIds) ref.copy(folderId = null) else ref
        }
        return if (folders == project.folders && objects == project.objects) {
            project
        } else {
            project.copy(folders = folders, objects = objects)
        }
    }
}
