package com.planmeasure.plan3d

import com.planmeasure.storage.JsonDocumentStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Stores every 3D plan as one JSON document in [directory], with the same atomic write and backup
 * rules as plans and measurement lists. A single [Mutex] serializes file access.
 */
class JsonPlan3dRepository(
    directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
) : Plan3dRepository {

    private val store = JsonDocumentStore(directory)
    private val mutex = Mutex()
    private val documents = LinkedHashMap<String, Plan3dDocument>()

    private val _plans = MutableStateFlow<List<Plan3dDocument>>(emptyList())
    override val plans: StateFlow<List<Plan3dDocument>> = _plans.asStateFlow()

    override suspend fun reload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            store.prepare()
            documents.clear()
            store.documents().forEach { file ->
                val document = readDocument(file) ?: return@forEach
                documents[document.id] = document
            }
            publishLocked()
        }
    }

    override suspend fun load(id: String): Plan3dDocument? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!isValidId(id)) return@withLock null
            readDocument(store.fileFor(id))
        }
    }

    override fun hasDocument(id: String): Boolean =
        isValidId(id) && store.hasAnyVersion(store.fileFor(id))

    override suspend fun create(document: Plan3dDocument): Plan3dDocument =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                require(document.name.isNotBlank()) { "3D plan name must not be blank" }
                require(isValidId(document.id)) { "3D plan id must be a UUID" }
                val now = clock()
                val created = document.copy(createdAt = now, updatedAt = now)
                writeDocument(created)
                documents[created.id] = created
                publishLocked()
                created
            }
        }

    override suspend fun update(document: Plan3dDocument) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!isValidId(document.id)) return@withLock
            writeDocument(document)
            documents[document.id] = document
            publishLocked()
        }
    }

    override suspend fun rename(id: String, name: String): Plan3dDocument? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val trimmed = name.trim()
                if (trimmed.isEmpty() || !isValidId(id)) return@withLock null
                val current = readDocument(store.fileFor(id)) ?: return@withLock null
                val updated = current.copy(
                    name = trimmed,
                    base = current.base.copy(name = trimmed),
                    updatedAt = clock(),
                )
                writeDocument(updated)
                documents[updated.id] = updated
                publishLocked()
                updated
            }
        }

    override suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!isValidId(id)) return@withLock
            store.delete(id)
            documents.remove(id)
            publishLocked()
        }
    }

    private fun isValidId(id: String): Boolean = runCatching { UUID.fromString(id) }.isSuccess

    private fun publishLocked() {
        _plans.value = documents.values.sortedWith(
            compareByDescending<Plan3dDocument> { it.updatedAt }.thenBy { it.name },
        )
    }

    private fun readDocument(file: File): Plan3dDocument? {
        if (!file.isFile) return null
        for (text in store.readTexts(file)) {
            val document = runCatching { Plan3dJson.decode(text) }.getOrNull() ?: continue
            if (isValidId(document.id) && store.fileFor(document.id).name == file.name) {
                return document
            }
        }
        return null
    }

    private fun writeDocument(document: Plan3dDocument) {
        store.write(document.id, Plan3dJson.encode(document))
    }
}
