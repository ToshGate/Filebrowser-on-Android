package com.toshgate.filebrowser.data

import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Erros que não vale a pena repetir (permissões, conflitos, sessão expirada…). */
open class FatalApiException(message: String) : IOException(message)
open class SessionExpiredException(
    message: String = "A sessão expirou. Inicia sessão novamente.",
) : FatalApiException(message)
class ConflictException(message: String = "Já existe um item com esse nome.") : FatalApiException(message)
class NotFoundException : FatalApiException("O item já não existe no servidor.")

/** Converte um código HTTP numa excepção. 5xx é tratado como transitório (IOException simples). */
fun httpError(code: Int): IOException = when (code) {
    401 -> SessionExpiredException()
    403 -> FatalApiException("Sem permissão para esta operação.")
    404 -> NotFoundException()
    409 -> ConflictException()
    413 -> FatalApiException("O servidor recusou o ficheiro por ser demasiado grande.")
    in 500..599 -> IOException("Erro no servidor ($code).")
    else -> FatalApiException("Pedido rejeitado pelo servidor ($code).")
}

/** Mensagem compreensível para falhas de ligação (servidor desligado, endereço errado, certificado…). */
fun friendlyError(e: Throwable): String = when (e) {
    is FatalApiException -> e.message ?: "O pedido falhou."
    is UnknownHostException -> "Não foi possível encontrar o servidor. Confirma o endereço e a ligação à rede."
    is ConnectException -> "O servidor não respondeu. Confirma o endereço, a porta e se o servidor está ligado."
    is SocketTimeoutException -> "O servidor demorou demasiado a responder."
    is SSLException -> "Não foi possível estabelecer uma ligação segura. Se o servidor não tiver HTTPS, " +
        "usa um endereço começado por http://."
    else -> e.message ?: "O pedido falhou."
}

object ServerUrl {
    /**
     * Aceita "exemplo.pt", "192.168.1.x:8080" ou um endereço completo, com ou sem
     * subcaminho (ex.: https://exemplo.pt/files). Sem esquema, assume https://.
     */
    fun normalize(input: String): String {
        var url = input.trim().trimEnd('/')
        if (url.isEmpty()) throw FatalApiException("Indica o endereço do servidor.")
        if (!url.contains("://")) url = "https://$url"
        val parsed = url.toHttpUrlOrNull()
            ?: throw FatalApiException("Endereço inválido. Usa algo como https://exemplo.pt")
        return parsed.toString().trimEnd('/')
    }
}

/** Servidores guardados e operações sobre o servidor activo. */
class FileBrowserRepository(
    private val servers: ServerStore,
    private val credentials: CredentialStore,
    private val connections: ConnectionManager,
) {
    val serverList: StateFlow<List<ServerProfile>> get() = servers.servers
    val activeServer: ServerProfile? get() = servers.active

    fun active(): ServerConnection {
        val id = servers.activeId ?: throw SessionExpiredException("Escolhe um servidor.")
        return connections.get(id)
    }

    fun hasSession(serverId: String): Boolean =
        servers.token(serverId).isNotBlank() || credentials.hasPassword(serverId)

    fun hasSavedPassword(serverId: String): Boolean = credentials.hasPassword(serverId)

    /**
     * Entra num servidor guardado. Usa o token ou a palavra-passe guardada; se não houver
     * nenhum dos dois lança [SessionExpiredException] e a UI pede a palavra-passe.
     */
    suspend fun connect(serverId: String) {
        val connection = connections.get(serverId)
        if (!connection.hasSession) throw SessionExpiredException("Indica a palavra-passe para entrar.")
        connection.renewIfNeeded()
        servers.activeId = serverId
    }

    /**
     * Cria ou edita um servidor. Só guarda depois de um login bem-sucedido, para nunca ficar
     * um servidor com dados errados na lista.
     *
     * @param password vazio ao editar = manter a palavra-passe guardada.
     * @param remember guardar a palavra-passe (cifrada) para login automático.
     */
    suspend fun saveServer(
        existing: ServerProfile?,
        name: String,
        url: String,
        username: String,
        password: String,
        remember: Boolean,
    ): ServerProfile {
        val baseUrl = ServerUrl.normalize(url)
        if (username.isBlank()) throw FatalApiException("Indica o utilizador.")
        val effectivePassword = password.ifEmpty {
            existing?.let { credentials.load(it.id) }
                ?: throw FatalApiException("Indica a palavra-passe.")
        }
        val token = Auth.login(connections.loginClient, baseUrl, username.trim(), effectivePassword)

        val profile = servers.upsert(
            (existing ?: ServerProfile()).copy(name = name.trim(), baseUrl = baseUrl, username = username.trim())
        )
        // O endereço pode ter mudado: a ligação antiga (Retrofit, miniaturas) deixa de servir.
        connections.forget(profile.id)
        servers.saveToken(profile.id, token)
        if (remember) credentials.save(profile.id, effectivePassword) else credentials.forget(profile.id)
        servers.activeId = profile.id
        return profile
    }

    /** Esquece o token e a palavra-passe deste servidor, mas mantém-no na lista. */
    fun signOut(serverId: String) {
        servers.clearToken(serverId)
        credentials.forget(serverId)
        if (servers.activeId == serverId) servers.activeId = null
    }

    fun removeServer(serverId: String) {
        credentials.forget(serverId)
        servers.remove(serverId)
        connections.forget(serverId)
    }

    /** Descarta só o token; a palavra-passe guardada (se houver) permite voltar a entrar. */
    fun dropToken(serverId: String) = servers.clearToken(serverId)

    fun leaveActive() {
        servers.activeId = null
    }

    // --- Atalhos para o servidor activo ---

    suspend fun renewIfNeeded() = active().renewIfNeeded()
    suspend fun list(path: String) = active().list(path)
    suspend fun delete(path: String) = active().delete(path)
    suspend fun createFolder(parent: String, name: String) = active().createFolder(parent, name)
    suspend fun rename(path: String, newName: String) = active().rename(path, newName)
    suspend fun copyOrMove(path: String, destinationDir: String, copy: Boolean, policy: ConflictPolicy) =
        active().copyOrMove(path, destinationDir, copy, policy)
    fun thumbnailUrl(item: Resource): String? = runCatching { active().thumbnailUrl(item) }.getOrNull()
}
