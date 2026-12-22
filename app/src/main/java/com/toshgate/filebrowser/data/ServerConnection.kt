package com.toshgate.filebrowser.data

import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Tudo o que é preciso para falar com um servidor: cliente HTTP com o token desse servidor,
 * re-login automático, API Retrofit e carregador de miniaturas.
 *
 * Cada transferência guarda o id do seu servidor e usa a ligação correspondente, por isso
 * um upload para o servidor A continua a funcionar depois de mudar para o servidor B.
 */
class ServerConnection internal constructor(
    val serverId: String,
    private val servers: ServerStore,
    private val credentials: CredentialStore,
    baseClient: OkHttpClient,
    private val loginClient: OkHttpClient,
    private val imageLoaderFactory: (OkHttpClient) -> ImageLoader,
) {
    /** newBuilder() partilha o pool de ligações e as threads com o cliente base. */
    val client: OkHttpClient = baseClient.newBuilder()
        .addInterceptor(AuthInterceptor())
        // Token expirado (401): volta a entrar com a palavra-passe guardada e repete o pedido.
        .authenticator(ReLoginAuthenticator())
        .build()

    val imageLoader: ImageLoader by lazy { imageLoaderFactory(client) }

    private val renewLock = Mutex()
    @Volatile private var cachedApi: Pair<String, FileBrowserApi>? = null
    @Volatile private var cachedLongApi: Pair<String, FileBrowserApi>? = null

    /**
     * Copiar ou mover uma pasta grande é um único pedido que o servidor só responde no fim:
     * estes pedidos esperam até 30 minutos em vez dos 2 habituais.
     */
    private val longClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(30, TimeUnit.MINUTES).callTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    val profile: ServerProfile
        get() = servers.get(serverId) ?: throw SessionExpiredException("Este servidor foi removido da app.")

    val baseUrl: String get() = profile.baseUrl

    val hasSession: Boolean get() = servers.token(serverId).isNotBlank() || credentials.hasPassword(serverId)

    private fun api(): FileBrowserApi = buildApi(client, cachedApi).also { cachedApi = baseKey() to it }

    private fun longApi(): FileBrowserApi = buildApi(longClient, cachedLongApi).also { cachedLongApi = baseKey() to it }

    private fun baseKey() = baseUrl.trimEnd('/') + "/"

    private fun buildApi(httpClient: OkHttpClient, cached: Pair<String, FileBrowserApi>?): FileBrowserApi {
        val base = baseKey()
        cached?.takeIf { it.first == base }?.let { return it.second }
        return Retrofit.Builder()
            .baseUrl(base)
            .client(httpClient)
            // A ordem importa: scalars primeiro para String, Gson para o resto.
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(FileBrowserApi::class.java)
    }

    /**
     * Garante um token válido: faz login com a palavra-passe guardada se não houver token, e
     * renova-o quando tem mais de [maxAgeMs] (os tokens expiram em 2 h por omissão).
     */
    suspend fun renewIfNeeded(maxAgeMs: Long = 30 * 60_000L) {
        renewLock.withLock {
            if (servers.token(serverId).isBlank()) {
                val password = credentials.load(serverId) ?: throw SessionExpiredException()
                val token = try {
                    Auth.login(loginClient, baseUrl, profile.username, password)
                } catch (e: InvalidCredentialsException) {
                    // A palavra-passe mudou no servidor: esquecê-la e pedir login.
                    credentials.forget(serverId)
                    throw SessionExpiredException("A palavra-passe guardada já não é válida. Inicia sessão novamente.")
                }
                servers.saveToken(serverId, token)
                return
            }
            if (System.currentTimeMillis() - servers.tokenSavedAt(serverId) < maxAgeMs) return
            val token = call { api().renew() }.trim()
            if (token.looksLikeJwt()) servers.saveToken(serverId, token)
        }
    }

    // --- Operações ---

    suspend fun list(path: String): Listing =
        call { api().list(RemotePath.encode(path, trailingSlash = true)) }

    suspend fun statOrNull(path: String): Resource? = try {
        call { api().stat(RemotePath.encode(path)) }
    } catch (e: NotFoundException) {
        null
    }

    suspend fun delete(path: String) = call { api().delete(RemotePath.encode(path)) }

    suspend fun createFolder(parent: String, name: String) {
        val target = RemotePath.join(parent, RemotePath.validateName(name))
        // O servidor usa MkdirAll, que não falha se a pasta já existir: verificamos antes.
        if (statOrNull(target) != null) throw ConflictException()
        call { api().create(RemotePath.encode(target, trailingSlash = true)) }
    }

    /** Cria a pasta e as pastas-pai que faltem; não falha se já existir. */
    suspend fun mkdirs(path: String) {
        call { api().create(RemotePath.encode(path, trailingSlash = true)) }
    }

    suspend fun rename(path: String, newName: String) {
        val source = RemotePath.normalize(path)
        val destination = RemotePath.join(RemotePath.parent(source), RemotePath.validateName(newName))
        if (destination == source) return
        call {
            api().patch(
                path = RemotePath.encode(source),
                action = "rename",
                destination = URLEncoder.encode(destination, "UTF-8"),
            )
        }
    }

    /**
     * Copia ou move [path] para dentro da pasta [destinationDir], mantendo o nome.
     * Sem [policy], um item com o mesmo nome no destino dá [ConflictException].
     */
    suspend fun copyOrMove(path: String, destinationDir: String, copy: Boolean, policy: ConflictPolicy) {
        val source = RemotePath.normalize(path)
        val targetDir = RemotePath.normalize(destinationDir)
        if (targetDir == source || targetDir.startsWith("$source/")) {
            throw FatalApiException("Não é possível ${if (copy) "copiar" else "mover"} uma pasta para dentro dela própria.")
        }
        if (!copy && targetDir == RemotePath.parent(source)) {
            throw FatalApiException("O item já está nesta pasta.")
        }
        val destination = RemotePath.join(targetDir, RemotePath.name(source))
        try {
            longApi().patch(
                path = RemotePath.encode(source),
                action = if (copy) "copy" else "rename",
                // Codificado uma vez aqui; o Retrofit codifica a segunda (o servidor descodifica duas).
                destination = URLEncoder.encode(destination, "UTF-8"),
                override = policy == ConflictPolicy.REPLACE,
                rename = policy == ConflictPolicy.KEEP_BOTH,
            )
        } catch (e: HttpException) {
            throw when (e.code()) {
                409 -> ConflictException("Já existe \"${RemotePath.name(source)}\" na pasta de destino.")
                400 -> FatalApiException("O servidor recusou o destino escolhido.")
                403 -> FatalApiException(
                    if (policy == ConflictPolicy.REPLACE) "Sem permissão para substituir ficheiros neste servidor."
                    else "Sem permissão para ${if (copy) "copiar" else "mover"} neste servidor."
                )
                else -> httpError(e.code())
            }
        }
    }

    /** Miniatura do servidor (`/api/preview/thumb/...`), só para imagens. */
    fun thumbnailUrl(item: Resource): String? {
        if (item.isDir || item.type != "image") return null
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        return base.newBuilder().apply {
            addPathSegment("api")
            addPathSegment("preview")
            addPathSegment("thumb")
            RemotePath.segments(item.path).forEach { addPathSegment(it) }
            // Muda quando o ficheiro muda, para a cache não mostrar uma miniatura antiga.
            item.modified?.let { addQueryParameter("k", it) }
        }.build().toString()
    }

    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        throw httpError(e.code())
    }

    // --- Autenticação dos pedidos ---

    /** Põe o token deste servidor no X-Auth, e só em pedidos para este servidor. */
    private inner class AuthInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val token = servers.token(serverId)
            val base = servers.get(serverId)?.baseUrl?.toHttpUrlOrNull()
            val sameServer = base != null && request.url.host == base.host && request.url.port == base.port
            if (token.isBlank() || !sameServer) return chain.proceed(request)
            return chain.proceed(request.newBuilder().header("X-Auth", token).build())
        }
    }

    /**
     * Resposta 401: volta a entrar com a palavra-passe guardada e repete o pedido. Cobre
     * listagens, uploads, downloads e miniaturas, também em segundo plano.
     */
    private inner class ReLoginAuthenticator : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            val request = response.request
            val failedToken = request.header("X-Auth") ?: return null
            if (response.priorResponse != null) return null // já tentámos uma vez: desistir
            val server = servers.get(serverId) ?: return null
            val base = server.baseUrl.toHttpUrlOrNull() ?: return null
            if (request.url.host != base.host || request.url.port != base.port) return null

            val token = synchronized(this) {
                val current = servers.token(serverId)
                // Vários pedidos podem falhar ao mesmo tempo: se outro já fez login, usar esse token.
                if (current.isNotBlank() && current != failedToken) {
                    current
                } else {
                    val password = credentials.load(serverId) ?: return null
                    try {
                        Auth.loginBlocking(loginClient, server.baseUrl, server.username, password)
                            .also { servers.saveToken(serverId, it) }
                    } catch (e: InvalidCredentialsException) {
                        // Não insistir com uma palavra-passe errada (evita bloqueios por tentativas).
                        credentials.forget(serverId)
                        servers.clearToken(serverId)
                        return null
                    } catch (e: Exception) {
                        return null
                    }
                }
            }
            return request.newBuilder().header("X-Auth", token).build()
        }
    }
}

/** O que fazer quando já existe um item com o mesmo nome no destino. */
enum class ConflictPolicy {
    /** Falhar com ConflictException, para a UI perguntar. */
    ASK,
    /** Substituir o que existe. */
    REPLACE,
    /** Manter os dois: o servidor dá ao novo o nome "nome(1)". */
    KEEP_BOTH,
}

class InvalidCredentialsException : FatalApiException("Utilizador ou palavra-passe incorrectos.")

/** Pedido de login, partilhado pelo formulário e pelo re-login automático. */
object Auth {
    private val gson = Gson()
    private val JSON = "application/json".toMediaType()

    suspend fun login(client: OkHttpClient, baseUrl: String, username: String, password: String): String =
        withContext(Dispatchers.IO) { loginBlocking(client, baseUrl, username, password) }

    fun loginBlocking(client: OkHttpClient, baseUrl: String, username: String, password: String): String {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/api/login")
            .post(gson.toJson(LoginRequest(username, password)).toRequestBody(JSON))
            .build()
        return client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) throw InvalidCredentialsException()
            if (response.code == 404) {
                throw FatalApiException("Não foi encontrado um servidor File Browser neste endereço.")
            }
            if (!response.isSuccessful) throw httpError(response.code)
            val token = response.body?.string()?.trim().orEmpty()
            if (!token.looksLikeJwt()) {
                throw FatalApiException("O endereço respondeu, mas não parece ser um servidor File Browser.")
            }
            token
        }
    }
}

internal fun String.looksLikeJwt() = count { it == '.' } == 2 && !contains(' ') && !contains('<')

/** Uma ligação por servidor, criada quando é precisa. */
class ConnectionManager(
    private val servers: ServerStore,
    private val credentials: CredentialStore,
    private val baseClient: OkHttpClient,
    imageLoaderBuilder: () -> ImageLoader.Builder,
) {
    /** Cliente sem token nem re-login, para o login não entrar em ciclo. */
    val loginClient: OkHttpClient = baseClient.newBuilder().build()

    private val connections = HashMap<String, ServerConnection>()
    private val imageLoaderFactory: (OkHttpClient) -> ImageLoader = { client ->
        imageLoaderBuilder().okHttpClient(client).build()
    }

    @Synchronized
    fun get(serverId: String): ServerConnection {
        if (servers.get(serverId) == null) {
            connections.remove(serverId)
            throw SessionExpiredException("Este servidor foi removido da app.")
        }
        return connections.getOrPut(serverId) {
            ServerConnection(serverId, servers, credentials, baseClient, loginClient, imageLoaderFactory)
        }
    }

    @Synchronized
    fun forget(serverId: String) {
        connections.remove(serverId)
    }

    companion object {
        /** Caches de miniaturas partilhadas por todos os servidores (uma pasta só no disco). */
        fun sharedImageCaches(context: android.content.Context): Pair<MemoryCache, DiskCache> =
            MemoryCache.Builder(context).maxSizePercent(0.2).build() to
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("thumbnails"))
                    .maxSizeBytes(100L * 1024 * 1024)
                    .build()
    }
}
