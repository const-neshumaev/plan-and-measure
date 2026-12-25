package com.planmeasure.survey

import java.io.File

/** Directory of survey documents, relative to the app files directory. */
const val SURVEY_DATA_DIRECTORY = "surveys"

/** Directory of survey photos, relative to the app files directory and visible to FileProvider. */
const val SURVEY_PHOTOS_DIRECTORY = "surveys/photos"

private const val PHOTO_SUFFIX = ".jpg"
private const val CAMERA_SUFFIX = ".camera.jpg"
private const val TEMP_SUFFIX = ".jpg.tmp"

/** File of the photo that belongs to the survey with [id]; the name is derived, not stored. */
fun surveyPhotoFile(directory: File, id: String): File = File(directory, "$id$PHOTO_SUFFIX")

/** File the system camera writes to before the survey photo is imported. */
fun surveyCameraTargetFile(directory: File, id: String): File =
    File(directory, "$id$CAMERA_SUFFIX")

/** Temporary file used to replace the survey photo atomically. */
fun surveyPhotoTempFile(directory: File, id: String): File = File(directory, "$id$TEMP_SUFFIX")

/** Deletes the stored photo and both temporary files that can belong to the survey. */
fun deleteSurveyPhotoFiles(directory: File, id: String) {
    surveyPhotoFile(directory, id).delete()
    surveyCameraTargetFile(directory, id).delete()
    surveyPhotoTempFile(directory, id).delete()
}

/** Drops partially written photo replacements left behind by an interrupted save. */
fun deleteSurveyPhotoTempFiles(directory: File) {
    directory.listFiles()
        ?.filter { it.isFile && it.name.endsWith(TEMP_SUFFIX) }
        ?.forEach { it.delete() }
}

/**
 * Drops camera targets whose survey no longer exists.
 *
 * Targets for existing surveys are kept: a camera app may still be writing one while the
 * application is recreated in the background.
 */
fun deleteOrphanSurveyCameraTargets(directory: File, surveyExists: (String) -> Boolean) {
    directory.listFiles()
        ?.filter { it.isFile && it.name.endsWith(CAMERA_SUFFIX) }
        ?.forEach { file ->
            val id = file.name.removeSuffix(CAMERA_SUFFIX)
            if (!surveyExists(id)) file.delete()
        }
}
