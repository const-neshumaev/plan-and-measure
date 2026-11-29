package com.planmeasure.export

import com.planmeasure.measurements.MeasurementList
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plans.PlanDocument
import com.planmeasure.projects.ProjectDocument
import com.planmeasure.projects.ProjectFolder
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.projects.ProjectObjectRef
import com.planmeasure.survey.SurveyDocument
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportComposerTest {

    @Test
    fun plan3dObjectScopeExportsPlan3dWithoutProject() {
        val plan3d = Plan3dDocument(
            id = "plan3d",
            name = "Кухня 3D",
            createdAt = 1L,
            base = PlanDocument(id = "base", name = "Кухня", createdAt = 1L),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Plan3d("plan3d"),
            projects = emptyList(),
            measurementLists = emptyList(),
            plans = emptyList(),
            surveys = emptyList(),
            plans3d = listOf(plan3d),
        )

        assertNotNull(document)
        assertEquals(ExportDocumentKind.OBJECT, document!!.kind)
        assertEquals("Кухня 3D", document.title)
        assertNull(document.projectName)
        assertTrue(document.folderPath.isEmpty())
        assertEquals(ExportItemKind.PLAN_3D, document.items.single().kind)
        assertEquals("plan3d", document.items.single().id)
    }

    @Test
    fun missingPlan3dReturnsNull() {
        val document = ExportComposer.compose(
            scope = ExportScope.Plan3d("missing"),
            projects = emptyList(),
            measurementLists = emptyList(),
            plans = emptyList(),
            surveys = emptyList(),
            plans3d = emptyList(),
        )

        assertNull(document)
    }

    @Test
    fun projectScopeIncludesPlan3dInItsOwnGroup() {
        val project = ProjectDocument(
            id = "project",
            name = "Квартира",
            createdAt = 1L,
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.SURVEY, "survey"),
                ProjectObjectRef(ProjectObjectKind.PLAN_3D, "plan3d"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "plan"),
            ),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Project(project.id),
            projects = listOf(project),
            measurementLists = emptyList(),
            plans = listOf(plan("plan", "План")),
            plans3d = listOf(
                Plan3dDocument(
                    id = "plan3d",
                    name = "Кухня 3D",
                    createdAt = 1L,
                    base = PlanDocument(id = "base", name = "Кухня", createdAt = 1L),
                ),
            ),
            surveys = listOf(survey("survey", "Съёмка")),
        )

        assertNotNull(document)
        val root = document!!.sections.single()
        assertEquals(
            listOf(ExportItemKind.PLAN, ExportItemKind.PLAN_3D, ExportItemKind.SURVEY),
            root.groups.map { it.kind },
        )
        assertEquals(listOf("Кухня 3D"), root.groups[1].items.map { it.name })
    }

    @Test
    fun plan3dObjectScopeCarriesProjectAndFolderPath() {
        val project = ProjectDocument(
            id = "project",
            name = "Офис",
            createdAt = 1L,
            folders = listOf(ProjectFolder("hall", "Холл")),
            objects = listOf(ProjectObjectRef(ProjectObjectKind.PLAN_3D, "plan3d", "hall")),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Object(ProjectObjectKind.PLAN_3D, "plan3d"),
            projects = listOf(project),
            measurementLists = emptyList(),
            plans = emptyList(),
            plans3d = listOf(
                Plan3dDocument(
                    id = "plan3d",
                    name = "Холл 3D",
                    createdAt = 1L,
                    base = PlanDocument(id = "base", name = "Холл", createdAt = 1L),
                ),
            ),
            surveys = emptyList(),
        )

        assertNotNull(document)
        assertEquals(ExportDocumentKind.OBJECT, document!!.kind)
        assertEquals("Офис", document.projectName)
        assertEquals(listOf("Холл"), document.folderPath)
        assertEquals(ExportItemKind.PLAN_3D, document.items.single().kind)
    }

    @Test
    fun projectScopeGroupsOwnObjectsBeforeSubfolders() {
        val project = ProjectDocument(
            id = "project",
            name = "Квартира",
            createdAt = 1L,
            folders = listOf(ProjectFolder("living", "Гостиная")),
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.PLAN, "plan-a"),
                ProjectObjectRef(ProjectObjectKind.MEASUREMENT_LIST, "list-a"),
                ProjectObjectRef(ProjectObjectKind.SURVEY, "survey-living", "living"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "plan-living", "living"),
            ),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Project(project.id),
            projects = listOf(project),
            measurementLists = listOf(list("list-a", "Замеры")),
            plans = listOf(plan("plan-a", "План А"), plan("plan-living", "План кухни")),
            surveys = listOf(survey("survey-living", "Съёмка")),
        )
        assertNotNull(document)

        val root = document!!.sections.single()
        assertEquals("", root.title)
        assertEquals(
            listOf(ExportItemKind.MEASUREMENT_LIST, ExportItemKind.PLAN),
            root.groups.map { it.kind },
        )
        assertEquals(listOf("Замеры"), root.groups[0].items.map { it.name })
        assertEquals(listOf("План А"), root.groups[1].items.map { it.name })

        val living = root.children.single()
        assertEquals("Гостиная", living.title)
        assertEquals(
            listOf(ExportItemKind.PLAN, ExportItemKind.SURVEY),
            living.groups.map { it.kind },
        )
        assertEquals(listOf("План кухни"), living.groups[0].items.map { it.name })
        assertEquals(listOf("Съёмка"), living.groups[1].items.map { it.name })
    }

    @Test
    fun folderScopeExportsOnlyItsSubtree() {
        val project = ProjectDocument(
            id = "project",
            name = "Дом",
            createdAt = 1L,
            folders = listOf(
                ProjectFolder("room", "Комната"),
                ProjectFolder("window", "Окно", "room"),
                ProjectFolder("other", "Другая"),
            ),
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.MEASUREMENT_LIST, "list", "room"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "plan", "window"),
                ProjectObjectRef(ProjectObjectKind.SURVEY, "outside", "other"),
            ),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Folder(project.id, "room"),
            projects = listOf(project),
            measurementLists = listOf(list("list", "Замеры")),
            plans = listOf(plan("plan", "План окна")),
            surveys = listOf(survey("outside", "Снаружи")),
            generatedAt = 10L,
        )

        assertNotNull(document)
        val root = document!!.sections.single()
        assertEquals("Комната", root.title)
        assertEquals(listOf("Замеры"), root.groups.single().items.map { it.name })
        val child = root.children.single()
        assertEquals("Окно", child.title)
        assertEquals(listOf("План окна"), child.groups.single().items.map { it.name })
        assertEquals(listOf("Комната"), document.folderPath)
    }

    @Test
    fun objectScopeCarriesProjectAndFolderPath() {
        val project = ProjectDocument(
            id = "project",
            name = "Офис",
            createdAt = 1L,
            folders = listOf(ProjectFolder("hall", "Холл")),
            objects = listOf(ProjectObjectRef(ProjectObjectKind.PLAN, "plan", "hall")),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Object(ProjectObjectKind.PLAN, "plan"),
            projects = listOf(project),
            measurementLists = emptyList(),
            plans = listOf(plan("plan", "План холла")),
            surveys = emptyList(),
        )

        assertNotNull(document)
        assertEquals(ExportDocumentKind.OBJECT, document!!.kind)
        assertEquals("План холла", document.title)
        assertEquals("Офис", document.projectName)
        assertEquals(listOf("Холл"), document.folderPath)
        assertEquals(listOf("План холла"), document.items.map { it.name })
    }

    @Test
    fun missingObjectsAreSkippedAndCounted() {
        val project = ProjectDocument(
            id = "project",
            name = "Квартира",
            createdAt = 1L,
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.PLAN, "missing"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "present"),
            ),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Project(project.id),
            projects = listOf(project),
            measurementLists = emptyList(),
            plans = listOf(plan("present", "Есть")),
            surveys = emptyList(),
        )

        assertNotNull(document)
        assertEquals(1, document!!.skippedObjects)
        assertEquals(listOf("Есть"), document.sections.single().groups.single().items.map { it.name })
    }

    @Test
    fun missingSingleObjectReturnsNull() {
        val document = ExportComposer.compose(
            scope = ExportScope.Object(ProjectObjectKind.PLAN, "missing"),
            projects = emptyList(),
            measurementLists = emptyList(),
            plans = emptyList(),
            surveys = emptyList(),
        )

        assertNull(document)
    }

    @Test
    fun itemsOfOneKindAreSortedByName() {
        val project = ProjectDocument(
            id = "project",
            name = "Квартира",
            createdAt = 1L,
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.PLAN, "b"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "a"),
            ),
        )

        val document = ExportComposer.compose(
            scope = ExportScope.Project(project.id),
            projects = listOf(project),
            measurementLists = emptyList(),
            plans = listOf(plan("b", "Балкон"), plan("a", "Арка")),
            surveys = emptyList(),
        )

        assertEquals(
            listOf("Арка", "Балкон"),
            document!!.sections.single().groups.single().items.map { it.name },
        )
    }

    @Test
    fun measurementListIdsCoverFolderSubtree() {
        val project = ProjectDocument(
            id = "project",
            name = "Дом",
            createdAt = 1L,
            folders = listOf(
                ProjectFolder("room", "Комната"),
                ProjectFolder("window", "Окно", "room"),
                ProjectFolder("other", "Другая"),
            ),
            objects = listOf(
                ProjectObjectRef(ProjectObjectKind.MEASUREMENT_LIST, "a", "room"),
                ProjectObjectRef(ProjectObjectKind.MEASUREMENT_LIST, "b", "window"),
                ProjectObjectRef(ProjectObjectKind.MEASUREMENT_LIST, "c", "other"),
                ProjectObjectRef(ProjectObjectKind.PLAN, "plan", "room"),
            ),
        )

        assertEquals(
            setOf("a", "b"),
            ExportComposer.measurementListIds(ExportScope.Folder("project", "room"), project),
        )
        assertEquals(
            setOf("a", "b", "c"),
            ExportComposer.measurementListIds(ExportScope.Project("project"), project),
        )
        assertEquals(
            setOf("a"),
            ExportComposer.measurementListIds(
                ExportScope.Object(ProjectObjectKind.MEASUREMENT_LIST, "a"),
                project,
            ),
        )
        assertTrue(
            ExportComposer.measurementListIds(
                ExportScope.Object(ProjectObjectKind.PLAN, "plan"),
                project,
            ).isEmpty(),
        )
    }

    @Test
    fun fileNameKeepsProjectFolderAndSanitizesSeparators() {
        val document = ExportDocument(
            title = "Спальня",
            kind = ExportDocumentKind.FOLDER,
            generatedAt = 0L,
            projectName = "Дом",
            folderPath = listOf("Спальня/Шкаф: правый"),
        )

        val name = ExportFileName.pdf(
            document = document,
            generatedAt = 0L,
            locale = Locale.US,
        )

        assertTrue(name.startsWith("Дом - "))
        assertTrue(name.contains("Спальня"))
        assertTrue(name.endsWith(".pdf"))
        assertTrue(name.none { it == '/' || it == ':' })
    }

    private fun list(id: String, name: String): MeasurementList = MeasurementList(
        id = id,
        name = name,
        createdAt = 1L,
    )

    private fun plan(id: String, name: String): PlanDocument = PlanDocument(
        id = id,
        name = name,
        createdAt = 1L,
    )

    private fun survey(id: String, name: String): SurveyDocument = SurveyDocument(
        id = id,
        name = name,
        createdAt = 1L,
    )
}
