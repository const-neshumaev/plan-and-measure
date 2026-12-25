package com.planmeasure.survey

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SurveyPhotoFilesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = temp.newFolder("photos")
    }

    @Test
    fun removesOnlyInterruptedPhotoReplacements() {
        val photo = File(directory, "$SURVEY_ID.jpg").apply { writeText("photo") }
        val camera = File(directory, "$SURVEY_ID.camera.jpg").apply { writeText("camera") }
        val tempFile = File(directory, "$SURVEY_ID.jpg.tmp").apply { writeText("partial") }
        val unrelated = File(directory, "$SURVEY_ID.other.tmp").apply { writeText("other") }

        deleteSurveyPhotoTempFiles(directory)

        assertTrue(photo.isFile)
        assertTrue(camera.isFile)
        assertFalse(tempFile.exists())
        assertTrue(unrelated.isFile)
    }

    @Test
    fun removesOnlyCameraTargetsWithoutSurveys() {
        val active = File(directory, "$SURVEY_ID.camera.jpg").apply { writeText("camera") }
        val orphan = File(directory, "$ORPHAN_ID.camera.jpg").apply { writeText("orphan") }
        val photo = File(directory, "$ORPHAN_ID.jpg").apply { writeText("photo") }

        deleteOrphanSurveyCameraTargets(directory) { it == SURVEY_ID }

        assertTrue(active.isFile)
        assertFalse(orphan.exists())
        assertTrue(photo.isFile)
    }

    @Test
    fun deletesPhotoAndBothTemporaryFilesTogether() {
        val photo = File(directory, "$SURVEY_ID.jpg").apply { writeText("photo") }
        val camera = File(directory, "$SURVEY_ID.camera.jpg").apply { writeText("camera") }
        val tempFile = File(directory, "$SURVEY_ID.jpg.tmp").apply { writeText("partial") }

        deleteSurveyPhotoFiles(directory, SURVEY_ID)

        assertFalse(photo.exists())
        assertFalse(camera.exists())
        assertFalse(tempFile.exists())
    }

    private companion object {
        const val SURVEY_ID = "00000000-0000-0000-0000-000000000001"
        const val ORPHAN_ID = "00000000-0000-0000-0000-000000000002"
    }
}
