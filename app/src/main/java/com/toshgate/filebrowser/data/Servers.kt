package com.toshgate.filebrowser.data

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

/** Um servidor guardado. A palavra-passe não está aqui: fica cifrada no [CredentialStore]. */
data class ServerProfile(
    val id: String = "",
    /** Nome escolhido pelo utilizador; vazio = usar o endereço. */
    val name: String = "",
    val baseUrl: String = "",
    val username: String = "",
    val addedAt: Long = 0,
) {
    val host: String get() = baseUrl.toHttpUrlOrNull()?.host ?: baseUrl
    val isHttps: Boolean get() = baseUrl.startsWith("https://", ignoreCase = true)
    val displayName: String get() = name.ifBlank { host }
    /** "utilizador em servidor", para menus e cartões. */
    val accountLabel: String get() = if (username.isNotBlank()) "$username em $host" else host
}

/**
 * Lista de servidores, o servidor activo e o token de sessão de cada um.
 * Os tokens ficam por servidor para que trocar de servidor não obrigue a novo login, e para
 * que uma transferência em curso no servidor A continue a funcionar com o B aberto.
 */
class ServerStore(context: Context) {
    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val state = MutableStateFlow(read())

    val servers: StateFlow<List<ServerProfile>> = state.asStateFlow()

    var activeId: String?
        get() = prefs.getString(KEY_ACTIVE, null)?.takeIf { id -> state.value.any { it.id == id } }
        set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    val active: ServerProfile? get() = activeId?.let(::get)

    fun get(id: String): ServerProfile? = state.value.firstOrNull { it.id == id }

    @Synchronized
    fun upsert(profile: ServerProfile): ServerProfile {
        val saved = if (profile.id.isBlank()) {
            profile.copy(id = UUID.randomUUID().toString(), addedAt = System.currentTimeMillis())
        } else profile
        val exists = state.value.any { it.id == saved.id }
        state.value = if (exists) state.value.map { if (it.id == saved.id) saved else it } else state.value + saved
        write()
        return saved
    }

    @Synchronized
    fun remove(id: String) {
        state.value = state.value.filterNot { it.id == id }
        write()
        clearToken(id)
        if (prefs.getString(KEY_ACTIVE, null) == id) prefs.edit().remove(KEY_ACTIVE).apply()
    }

    // --- Tokens por servidor ---

    fun token(id: String): String = prefs.getString("token_$id", "") ?: ""

    fun tokenSavedAt(id: String): Long = prefs.getLong("tokenAt_$id", 0L)

    fun saveToken(id: String, token: String) {
        prefs.edit()
            .putString("token_$id", token)
            .putLong("tokenAt_$id", System.currentTimeMillis())
            .apply()
    }

    fun clearToken(id: String) {
        prefs.edit().remove("token_$id").remove("tokenAt_$id").apply()
    }

    private fun read(): List<ServerProfile> = try {
        prefs.getString(KEY_LIST, null)
            ?.let { gson.fromJson(it, Array<ServerProfile>::class.java)?.toList() }
            .orEmpty()
    } catch (e: Exception) {
        emptyList()
    }

    private fun write() {
        prefs.edit().putString(KEY_LIST, gson.toJson(state.value)).apply()
    }

    private companion object {
        const val KEY_LIST = "list"
        const val KEY_ACTIVE = "active"
    }
}

/** Preferências da app que não dependem do servidor. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var sortBy: String
        get() = prefs.getString("sortBy", "NAME") ?: "NAME"
        set(value) = prefs.edit().putString("sortBy", value).apply()

    var sortAscending: Boolean
        get() = prefs.getBoolean("sortAscending", true)
        set(value) = prefs.edit().putBoolean("sortAscending", value).apply()

    /** Pedir impressão digital (ou o bloqueio do telemóvel) ao abrir a app. */
    var appLockEnabled: Boolean
        get() = prefs.getBoolean("appLock", false)
        set(value) = prefs.edit().putBoolean("appLock", value).apply()
}

/**
 * Passa os dados da v1.0 (um só servidor, em "filebrowser_session" e "credentials") para
 * o formato com vários servidores. Corre uma vez; não faz nada numa instalação nova.
 */
object LegacyMigration {
    fun run(context: Context, servers: ServerStore, credentials: CredentialStore, settings: AppSettings) {
        val old = context.getSharedPreferences("filebrowser_session", Context.MODE_PRIVATE)
        val baseUrl = old.getString("baseUrl", null)
        if (baseUrl.isNullOrBlank()) return
        val username = credentials.legacyUsername()
        val profile = servers.upsert(ServerProfile(baseUrl = baseUrl, username = username))
        old.getString("token", null)?.takeIf { it.isNotBlank() }?.let { servers.saveToken(profile.id, it) }
        credentials.migrateLegacy(profile.id)
        settings.sortBy = old.getString("sortBy", settings.sortBy) ?: settings.sortBy
        settings.sortAscending = old.getBoolean("sortAscending", settings.sortAscending)
        servers.activeId = profile.id
        old.edit().clear().apply()
    }
}
