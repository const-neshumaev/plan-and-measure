package com.planmeasure.export

import com.planmeasure.projects.ProjectObjectKind

/**
 * What the user asked to export.
 *
 * A scope is independent of the output format: a project or a folder becomes one document, an
 * object becomes one section. Renderers decide how the scope is laid out.
 */
sealed interface ExportScope {
    data class Project(val projectId: String) : ExportScope

    data class Folder(val projectId: String, val folderId: String) : ExportScope

    data class Object(val kind: ProjectObjectKind, val refId: String) : ExportScope

    /**
     * A saved 3D plan exported on its own, without a project or folder context.
     *
     * A 3D plan can also be a project object; this scope is for the section list and editor. The
     * document itself is the whole scope (ADR 0038).
     */
    data class Plan3d(val refId: String) : ExportScope
}
