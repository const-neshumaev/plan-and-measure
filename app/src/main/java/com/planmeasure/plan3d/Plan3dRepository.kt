package com.planmeasure.plan3d

import kotlinx.coroutines.flow.StateFlow

/** Storage of saved 3D plans. Complete documents are kept in memory, as with plans (ADR 0004). */
interface Plan3dRepository {

    /** All 3D plans, newest update first. */
    val plans: StateFlow<List<Plan3dDocument>>

    suspend fun reload()

    suspend fun load(id: String): Plan3dDocument?

    fun hasDocument(id: String): Boolean

    suspend fun create(document: Plan3dDocument): Plan3dDocument

    suspend fun update(document: Plan3dDocument)

    suspend fun rename(id: String, name: String): Plan3dDocument?

    suspend fun delete(id: String)
}
