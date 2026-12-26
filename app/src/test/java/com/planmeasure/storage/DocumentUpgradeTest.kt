package com.planmeasure.storage

import com.planmeasure.measurements.MEASUREMENT_LIST_SCHEMA_VERSION
import com.planmeasure.measurements.MeasurementListJson
import com.planmeasure.measurements.MeasurementSource
import com.planmeasure.plan3d.PLAN3D_SCHEMA_VERSION
import com.planmeasure.plan3d.Plan3dJson
import com.planmeasure.plan3d.Plan3dOpeningSides
import com.planmeasure.plans.PLAN_SCHEMA_VERSION
import com.planmeasure.plans.PlanJson
import com.planmeasure.projects.PROJECT_SCHEMA_VERSION
import com.planmeasure.projects.ProjectJson
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.survey.SURVEY_SCHEMA_VERSION
import com.planmeasure.survey.SurveyJson
import com.planmeasure.units.LengthUnit
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Reads saved document fixtures through the current codecs, so a format change cannot silently
 * drop fields of documents written by an earlier app version.
 */
class DocumentUpgradeTest {

    @Test
    fun readsMeasurementListWithoutDataLoss() {
        val list = assertCurrentRoundTrip(
            "measurement-list-v2.json",
            decode = { MeasurementListJson.decode(it) },
            encode = { MeasurementListJson.encode(it) },
        )

        assertEquals(MEASUREMENT_LIST_SCHEMA_VERSION, list.schemaVersion)
        assertEquals(LengthUnit.CENTIMETERS, list.unit)
        assertEquals("1763.5", list.measurements.first().valueMm)
        assertEquals("Ширина окна", list.measurements.first().comment)
        assertEquals(MeasurementSource.MANUAL, list.measurements.last().source)
    }

    @Test
    fun readsPlanWithoutDataLoss() {
        val plan = assertCurrentRoundTrip(
            "plan-v7.json",
            decode = { PlanJson.decode(it) },
            encode = { PlanJson.encode(it) },
        )

        assertEquals(PLAN_SCHEMA_VERSION, plan.schemaVersion)
        assertEquals(LengthUnit.CENTIMETERS, plan.unit)
        assertEquals(533.333333, plan.mmPerUnit ?: 0.0, 0.0)
        assertEquals("e1", plan.scaleEdgeId)
        assertEquals("2935.5", plan.edges[1].dimension?.valueMm)
        assertEquals("Без вырезов", plan.calculations.first().comment)
        assertEquals("Плинтус", plan.calculations.last().name)
    }

    @Test
    fun readsPlan3dWithoutDataLoss() {
        val plan3d = assertCurrentRoundTrip(
            "plan3d-v2.json",
            decode = { Plan3dJson.decode(it) },
            encode = { Plan3dJson.encode(it) },
        )

        assertEquals(PLAN3D_SCHEMA_VERSION, plan3d.schemaVersion)
        assertEquals("2700", plan3d.heightMm)
        assertEquals(LengthUnit.METERS, plan3d.unit)
        assertEquals("Основание", plan3d.base.calculations.single().comment)
        assertEquals("Во двор", plan3d.openings.single().comment)
        assertEquals("1410", plan3d.openings.single().sides.top?.valueMm)
        assertNull(plan3d.openings.single().sides.right)
        assertEquals("Потолок", plan3d.calculations.last().name)
    }

    @Test
    fun readsPlan3dBeforeOpeningSidesWereStored() {
        val plan3d = Plan3dJson.decode(fixture("plan3d-v1.json"))

        assertEquals(1, plan3d.schemaVersion)
        assertEquals("2500", plan3d.heightMm)
        assertEquals("800", plan3d.openings.single().widthMm)
        assertEquals(Plan3dOpeningSides(), plan3d.openings.single().sides)
        assertEquals(6, plan3d.base.schemaVersion)
        assertEquals(LengthUnit.CENTIMETERS, plan3d.base.unit)
        assertEquals("", plan3d.base.calculations.single().comment)
        assertEquals(plan3d, Plan3dJson.decode(Plan3dJson.encode(plan3d)))
    }

    @Test
    fun readsSurveyWithoutDataLoss() {
        val survey = assertCurrentRoundTrip(
            "survey-v1.json",
            decode = { SurveyJson.decode(it) },
            encode = { SurveyJson.encode(it) },
        )

        assertEquals(SURVEY_SCHEMA_VERSION, survey.schemaVersion)
        assertEquals(LengthUnit.CENTIMETERS, survey.unit)
        assertEquals(2048, survey.photo?.width)
        assertEquals("Стена с окном", survey.segments.first().dimension?.comment)
        assertNull(survey.segments.last().dimension)
    }

    @Test
    fun readsProjectWithoutDataLoss() {
        val project = assertCurrentRoundTrip(
            "project-v1.json",
            decode = { ProjectJson.decode(it) },
            encode = { ProjectJson.encode(it) },
        )

        assertEquals(PROJECT_SCHEMA_VERSION, project.schemaVersion)
        assertEquals("f1", project.folders.last().parentId)
        assertEquals(
            ProjectObjectKind.entries,
            project.objects.map { it.kind },
        )
        assertNull(project.objects.last().folderId)
    }

    private fun <T> assertCurrentRoundTrip(
        fixtureName: String,
        decode: (String) -> T,
        encode: (T) -> String,
    ): T {
        val fixture = fixture(fixtureName)
        val decoded = decode(fixture)
        val encoded = encode(decoded)

        // Current-version fixtures list every stored field, so a dropped or renamed field shows up
        // as a JSON difference even though the decoder ignores unknown keys.
        assertEquals(
            "Fixture $fixtureName must survive decode and encode without losing fields",
            Json.parseToJsonElement(fixture),
            Json.parseToJsonElement(encoded),
        )
        assertEquals(decoded, decode(encoded))
        return decoded
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("documents/$name")) {
            "Missing document fixture: $name"
        }.readText(Charsets.UTF_8)
}
