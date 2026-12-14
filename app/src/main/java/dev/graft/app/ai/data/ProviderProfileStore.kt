package dev.graft.app.ai.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
private data class PersistedModel(val id: String, val label: String = "", val enabled: Boolean = true)

/**
 * On-disk shape: the key is encrypted, never written in plaintext. [model] is the legacy
 * single-model field from before providers had model lists; it is read once and migrated into
 * [models] so existing saved providers keep working untouched.
 */
@Serializable
private data class PersistedProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val encryptedApiKey: String,
    val model: String = "",
    val enabled: Boolean = true,
    val models: List<PersistedModel> = emptyList(),
    val createdAt: Long,
    val lastUsedAt: Long
)

/** Every saved provider (credentials + its models). Add once, switch models by name forever after. */
class ProviderProfileStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val file = File(context.filesDir, "provider_profiles.json")
    private val listSerializer = ListSerializer(PersistedProfile.serializer())
    private val lock = Any()

    suspend fun list(): List<AiProvider> = withContext(Dispatchers.IO) {
        synchronized(lock) { readAll() }.map { it.toRuntime() }.sortedBy { it.createdAt }
    }

    suspend fun get(id: String): AiProvider? = withContext(Dispatchers.IO) {
        synchronized(lock) { readAll() }.find { it.id == id }?.toRuntime()
    }

    suspend fun create(name: String, baseUrl: String, apiKey: String, models: List<ModelEntry>, enabled: Boolean = true): AiProvider =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val persisted = PersistedProfile(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { SettingsStore.providerLabel(baseUrl) },
                baseUrl = GeminiCompat.normalizeBaseUrl(baseUrl.trim().trimEnd('/')),
                encryptedApiKey = SecureCrypto.encrypt(apiKey.trim()),
                enabled = enabled, models = models.toPersisted(), createdAt = now, lastUsedAt = now
            )
            synchronized(lock) { writeAll(readAll() + persisted) }
            persisted.toRuntime()
        }

    /** Blank [apiKey] keeps the previously saved key rather than wiping it. */
    suspend fun update(id: String, name: String, baseUrl: String, apiKey: String, enabled: Boolean, models: List<ModelEntry>) =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                writeAll(readAll().map {
                    if (it.id != id) it else it.copy(
                        name = name.trim().ifBlank { it.name },
                        baseUrl = GeminiCompat.normalizeBaseUrl(baseUrl.trim().trimEnd('/')),
                        encryptedApiKey = if (apiKey.isBlank()) it.encryptedApiKey else SecureCrypto.encrypt(apiKey.trim()),
                        enabled = enabled, model = "", models = models.toPersisted()
                    )
                })
            }
        }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) { writeAll(readAll().map { if (it.id == id) it.copy(enabled = enabled) else it }) }
    }

    suspend fun setModelEnabled(id: String, modelId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            writeAll(readAll().map { p ->
                if (p.id != id) p else {
                    val models = p.toRuntime().models.map { if (it.id == modelId) it.copy(enabled = enabled) else it }
                    p.copy(model = "", models = models.toPersisted())
                }
            })
        }
    }

    suspend fun touch(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) { writeAll(readAll().map { if (it.id == id) it.copy(lastUsedAt = System.currentTimeMillis()) else it }) }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) { writeAll(readAll().filterNot { it.id == id }) }
    }

    private fun List<ModelEntry>.toPersisted() = map { PersistedModel(GeminiCompat.normalizeModelId(it.id), it.label, it.enabled) }
        .filter { it.id.isNotBlank() }.distinctBy { it.id }

    private fun PersistedProfile.toRuntime(): AiProvider {
        val migrated = if (models.isEmpty() && model.isNotBlank()) listOf(PersistedModel(GeminiCompat.normalizeModelId(model))) else models
        return AiProvider(
            id = id, name = name, baseUrl = baseUrl, apiKey = SecureCrypto.decrypt(encryptedApiKey), enabled = enabled,
            models = migrated.map { ModelEntry(GeminiCompat.normalizeModelId(it.id), it.label, it.enabled) },
            createdAt = createdAt, lastUsedAt = lastUsedAt
        )
    }

    private fun readAll(): List<PersistedProfile> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, file.readText()) }.getOrDefault(emptyList())
    }

    private fun writeAll(profiles: List<PersistedProfile>) {
        file.writeText(json.encodeToString(listSerializer, profiles))
    }
}
