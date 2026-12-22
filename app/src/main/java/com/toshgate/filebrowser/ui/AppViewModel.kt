package com.toshgate.filebrowser.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.toshgate.filebrowser.AppGraph
import com.toshgate.filebrowser.data.ConflictException
import com.toshgate.filebrowser.data.ConflictPolicy
import com.toshgate.filebrowser.data.RemotePath
import com.toshgate.filebrowser.data.Resource
import com.toshgate.filebrowser.data.ServerProfile
import com.toshgate.filebrowser.data.SessionExpiredException
import com.toshgate.filebrowser.data.friendlyError
import com.toshgate.filebrowser.download.DownloadRecord
import com.toshgate.filebrowser.transfer.TransferStatus
import com.toshgate.filebrowser.upload.UploadRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

enum class SortBy(val label: String) { NAME("Nome"), SIZE("Tamanho"), MODIFIED("Data de alteração") }

sealed interface Screen {
    /** Lista de servidores guardados. */
    data object Servers : Screen
    /** Adicionar (server = null) ou editar um servidor. [message] explica porque se chegou aqui. */
    data class Editor(val server: ServerProfile?, val message: String? = null) : Screen
    /** Ficheiros do servidor activo. */
    data object Files : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = AppGraph.get(app)
    private val repo = graph.repository
    private val uploadManager = graph.uploads
    private val downloadManager = graph.downloads
    val appLock = graph.appLock

    val servers: StateFlow<List<ServerProfile>> = repo.serverList

    var screen by mutableStateOf(initialScreen())
        private set
    var activeServer by mutableStateOf(repo.activeServer)
        private set

    /** Servidor a que se está a ligar a partir da lista (mostra progresso no cartão). */
    var connectingId by mutableStateOf<String?>(null)
        private set
    /** A guardar no editor (testa o login antes de guardar). */
    var saving by mutableStateOf(false)
        private set
    var editorError by mutableStateOf<String?>(null)
        private set

    var path by mutableStateOf("/")
        private set
    var items by mutableStateOf<List<Resource>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var sortBy by mutableStateOf(runCatching { SortBy.valueOf(graph.settings.sortBy) }.getOrDefault(SortBy.NAME))
        private set
    var sortAscending by mutableStateOf(graph.settings.sortAscending)
        private set

    /** Listagem tal como veio do servidor; [items] é esta lista ordenada. */
    private var rawItems: List<Resource> = emptyList()

    // --- Selecção múltipla (caminhos dos itens seleccionados na pasta aberta) ---

    var selected by mutableStateOf<Set<String>>(emptySet())
        private set
    val selectionMode: Boolean get() = selected.isNotEmpty()
    val selectedItems: List<Resource> get() = items.filter { it.path in selected }

    fun toggleSelection(item: Resource) {
        selected = if (item.path in selected) selected - item.path else selected + item.path
    }

    fun selectAll() {
        selected = items.map { it.path }.toSet()
    }

    fun clearSelection() {
        selected = emptySet()
    }

    /** Itens à espera do selector do sistema (descarregar a selecção). */
    var pendingSelection: List<Resource>? = null

    private var lastImageLoader: ImageLoader? = null
    /** Miniaturas do servidor activo (com o token dele). */
    val imageLoader: ImageLoader
        get() = runCatching { repo.active().imageLoader }.getOrNull()?.also { lastImageLoader = it }
            ?: lastImageLoader
            ?: ImageLoader(getApplication<Application>()).also { lastImageLoader = it }

    fun thumbnailUrl(item: Resource): String? = repo.thumbnailUrl(item)

    val uploads: StateFlow<List<UploadRecord>> = graph.uploadStore.items
    val downloads: StateFlow<List<DownloadRecord>> = graph.downloadStore.items

    /**
     * Item à espera de o utilizador escolher o destino no selector do sistema. Fica no
     * ViewModel para sobreviver à rotação do ecrã enquanto o selector está aberto.
     */
    var pendingDownload: Resource? = null

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Mensagens curtas para a Snackbar. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var loadJob: Job? = null
    private val finishedSeen = mutableSetOf<String>()

    init {
        viewModelScope.launch { uploadManager.reconcile() }
        viewModelScope.launch { downloadManager.reconcile() }
        // Quando um upload para a pasta aberta termina, actualiza a listagem.
        viewModelScope.launch {
            graph.uploadStore.items.collect { list ->
                val newlyDone = list.filter { it.status == TransferStatus.DONE && finishedSeen.add(it.id) }
                val activeId = activeServer?.id
                if (screen == Screen.Files && newlyDone.any { it.serverId == activeId && it.remoteDir == path }) load()
            }
        }
        if (screen == Screen.Files) load("/")
    }

    private fun initialScreen(): Screen {
        val active = repo.activeServer
        return when {
            active != null && repo.hasSession(active.id) -> Screen.Files
            repo.serverList.value.isNotEmpty() -> Screen.Servers
            else -> Screen.Editor(null)
        }
    }

    // --- Servidores ---

    fun showServers() {
        editorError = null
        screen = Screen.Servers
    }

    fun addServer() {
        editorError = null
        screen = Screen.Editor(null)
    }

    fun editServer(server: ServerProfile) {
        editorError = null
        screen = Screen.Editor(server)
    }

    /** Voltar do editor ou da lista: para os ficheiros se houver sessão, senão para a lista. */
    fun navigateBack(): Boolean {
        val current = screen
        val active = activeServer
        val canShowFiles = active != null && repo.hasSession(active.id) && repo.activeServer != null
        return when {
            current is Screen.Editor && servers.value.isNotEmpty() -> { showServers(); true }
            current is Screen.Servers && canShowFiles -> { screen = Screen.Files; true }
            current is Screen.Files && selectionMode -> { clearSelection(); true }
            current is Screen.Files && path != "/" -> { back(); true }
            else -> false
        }
    }

    fun hasSavedPassword(server: ServerProfile) = repo.hasSavedPassword(server.id)

    /** Entrar num servidor da lista. Sem palavra-passe guardada, abre o editor para a pedir. */
    fun openServer(server: ServerProfile) {
        if (connectingId != null) return
        if (!repo.hasSession(server.id)) {
            editorError = null
            screen = Screen.Editor(server, "Indica a palavra-passe para entrar.")
            return
        }
        viewModelScope.launch {
            connectingId = server.id
            try {
                repo.connect(server.id)
                enterFiles()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                screen = Screen.Editor(server, e.message)
            } catch (e: Exception) {
                _messages.emit("${server.displayName}: ${friendlyError(e)}")
            } finally {
                connectingId = null
            }
        }
    }

    fun saveServer(existing: ServerProfile?, name: String, url: String, user: String, password: String, remember: Boolean) {
        if (saving) return
        viewModelScope.launch {
            saving = true
            editorError = null
            try {
                repo.saveServer(existing, name, url, user, password, remember)
                enterFiles()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                editorError = friendlyError(e)
            } finally {
                saving = false
            }
        }
    }

    fun removeServer(server: ServerProfile) {
        viewModelScope.launch {
            uploadManager.cancelServer(server.id)
            downloadManager.cancelServer(server.id)
            repo.removeServer(server.id)
            if (activeServer?.id == server.id) clearFiles()
            activeServer = repo.activeServer
            _messages.emit("\"${server.displayName}\" removido.")
            if (servers.value.isEmpty()) screen = Screen.Editor(null)
        }
    }

    private fun enterFiles() {
        val switched = activeServer?.id != repo.activeServer?.id
        activeServer = repo.activeServer
        editorError = null
        screen = Screen.Files
        if (switched) clearFiles()
        load(if (switched) "/" else path)
    }

    private fun clearFiles() {
        loadJob?.cancel()
        selected = emptySet()
        items = emptyList()
        rawItems = emptyList()
        path = "/"
        error = null
    }

    // --- Ficheiros ---

    fun load(newPath: String = path) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loading = true
            error = null
            try {
                repo.renewIfNeeded()
                val listing = repo.list(newPath)
                val loadedPath = RemotePath.normalize(listing.path.ifBlank { newPath })
                rawItems = listing.items.orEmpty()
                // Noutra pasta a selecção não faz sentido; na mesma, tiram-se os itens que já não existem.
                selected = if (loadedPath != path) emptySet() else selected.intersect(rawItems.map { it.path }.toSet())
                path = loadedPath
                applySort()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                sessionLost(e)
            } catch (e: Exception) {
                error = friendlyError(e)
            } finally {
                if (loadJob === coroutineContext[Job]) loading = false
            }
        }
    }

    /** Escolher o critério actual inverte o sentido; escolher outro começa no sentido natural. */
    fun sort(by: SortBy) {
        if (by == sortBy) {
            sortAscending = !sortAscending
        } else {
            sortBy = by
            // Tamanho e data fazem mais sentido do maior/mais recente para o menor/mais antigo.
            sortAscending = by == SortBy.NAME
        }
        graph.settings.sortBy = sortBy.name
        graph.settings.sortAscending = sortAscending
        applySort()
    }

    private fun applySort() {
        val comparator: Comparator<Resource> = when (sortBy) {
            SortBy.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.SIZE -> compareBy { it.size }
            SortBy.MODIFIED -> compareBy { parseInstant(it.modified) }
        }
        // As pastas ficam sempre primeiro, seja qual for a ordem.
        items = rawItems.sortedWith(
            compareByDescending<Resource> { it.isDir }
                .then(if (sortAscending) comparator else comparator.reversed())
        )
    }

    fun open(item: Resource) {
        if (item.isDir) load(item.path)
    }

    fun back() {
        if (path != "/") load(RemotePath.parent(path))
    }

    fun delete(item: Resource) = mutate("\"${item.name}\" apagado.") { repo.delete(item.path) }

    /** Apaga vários itens, um a um; os que falharem não impedem os restantes. */
    fun deleteItems(targets: List<Resource>) {
        if (targets.isEmpty()) return
        if (targets.size == 1) {
            delete(targets.first())
            clearSelection()
            return
        }
        clearSelection()
        viewModelScope.launch {
            var done = 0
            var lastError: String? = null
            try {
                repo.renewIfNeeded()
                for (item in targets) {
                    try {
                        repo.delete(item.path)
                        done++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SessionExpiredException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = friendlyError(e)
                    }
                }
            } catch (e: SessionExpiredException) {
                sessionLost(e)
                return@launch
            }
            val failed = targets.size - done
            _messages.emit(
                if (failed == 0) "$done itens apagados."
                else "$done de ${targets.size} itens apagados. ${lastError.orEmpty()}"
            )
            load()
        }
    }

    fun createFolder(name: String) = mutate("Pasta criada.") { repo.createFolder(path, name) }

    fun rename(item: Resource, newName: String) =
        mutate("Nome alterado para \"${newName.trim()}\".") { repo.rename(item.path, newName) }

    private fun mutate(success: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                repo.renewIfNeeded()
                block()
                _messages.emit(success)
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                sessionLost(e)
            } catch (e: Exception) {
                _messages.emit(friendlyError(e))
            }
        }
    }

    // --- Copiar e mover ---

    /** Copiar/mover à espera de o utilizador decidir o que fazer com os nomes repetidos. */
    data class PendingCopyMove(val items: List<Resource>, val destinationDir: String, val copy: Boolean)

    var pendingConflict by mutableStateOf<PendingCopyMove?>(null)
        private set

    /** Pastas de [path], para o selector de destino. */
    suspend fun listFolders(path: String): List<Resource> {
        repo.renewIfNeeded()
        return repo.list(path).items.orEmpty()
            .filter { it.isDir }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    suspend fun createFolderIn(parent: String, name: String) {
        repo.renewIfNeeded()
        repo.createFolder(parent, name)
    }

    /**
     * Copia ou move [targets] para [destinationDir], um a um. Os que já existirem no destino
     * ficam para uma única pergunta no fim (substituir, manter os dois ou ignorar).
     */
    fun copyOrMove(
        targets: List<Resource>,
        destinationDir: String,
        copy: Boolean,
        policy: ConflictPolicy = ConflictPolicy.ASK,
    ) {
        if (targets.isEmpty()) return
        pendingConflict = null
        clearSelection()
        viewModelScope.launch {
            val verb = if (copy) "copiar" else "mover"
            _messages.emit(if (targets.size == 1) "A $verb \"${targets.first().name}\"…" else "A $verb ${targets.size} itens…")
            val conflicts = mutableListOf<Resource>()
            var done = 0
            var lastError: String? = null
            try {
                repo.renewIfNeeded()
                for (item in targets) {
                    try {
                        repo.copyOrMove(item.path, destinationDir, copy, policy)
                        done++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SessionExpiredException) {
                        throw e
                    } catch (e: ConflictException) {
                        conflicts += item
                    } catch (e: Exception) {
                        lastError = friendlyError(e)
                    }
                }
            } catch (e: SessionExpiredException) {
                sessionLost(e)
                return@launch
            }

            val where = if (destinationDir == "/") (activeServer?.displayName ?: "raiz") else RemotePath.name(destinationDir)
            val failed = targets.size - done - conflicts.size
            when {
                done == 0 && failed == 0 -> Unit // só conflitos: a pergunta diz tudo
                failed == 0 && targets.size == 1 ->
                    _messages.emit("\"${targets.first().name}\" ${if (copy) "copiado" else "movido"} para \"$where\".")
                failed == 0 -> _messages.emit("$done itens ${if (copy) "copiados" else "movidos"} para \"$where\".")
                targets.size == 1 -> _messages.emit(lastError ?: "A operação falhou.")
                else -> _messages.emit("$done de ${targets.size} itens ${if (copy) "copiados" else "movidos"}. ${lastError.orEmpty()}")
            }
            if (conflicts.isNotEmpty()) pendingConflict = PendingCopyMove(conflicts, destinationDir, copy)
            if (done > 0) load()
        }
    }

    fun resolveConflict(policy: ConflictPolicy?) {
        val pending = pendingConflict ?: return
        pendingConflict = null
        if (policy != null) copyOrMove(pending.items, pending.destinationDir, pending.copy, policy)
    }

    // --- Uploads ---

    private fun activeId(): String? = activeServer?.id

    fun upload(uris: List<Uri>) {
        val serverId = activeId() ?: return
        val target = path
        viewModelScope.launch {
            val result = uploadManager.enqueueFiles(serverId, uris, target)
            val msg = buildString {
                if (result.queued > 0) append("${result.queued} ficheiro(s) em fila.")
                if (result.skipped.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("${result.skipped.size} ignorado(s): tamanho desconhecido.")
                }
            }
            if (msg.isNotEmpty()) _messages.emit(msg)
        }
    }

    fun uploadFolder(treeUri: Uri) {
        val serverId = activeId() ?: return
        val target = path
        viewModelScope.launch {
            _messages.emit("A ler a pasta…")
            try {
                repo.renewIfNeeded()
                val r = uploadManager.enqueueFolder(serverId, treeUri, target)
                val msg = buildString {
                    append("\"${r.folderName}\": ")
                    if (r.queued > 0) append("${r.queued} ficheiro(s), ${formatSize(r.totalBytes)} em fila.")
                    else append("sem ficheiros para enviar.")
                    if (r.skipped > 0) append(" ${r.skipped} ignorado(s).")
                    if (r.emptyDirsFailed > 0) append(" ${r.emptyDirsFailed} pasta(s) vazia(s) não criada(s).")
                }
                _messages.emit(msg)
                // Pastas vazias já existem no servidor; a pasta nova aparece logo na listagem.
                if (path == target && activeId() == serverId) load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                sessionLost(e)
            } catch (e: Exception) {
                _messages.emit(friendlyError(e))
            }
        }
    }

    fun pauseUpload(id: String) = uploadManager.pause(id)
    fun resumeUpload(id: String) = uploadManager.resume(id)
    fun overrideUpload(id: String) = uploadManager.retryWithOverride(id)
    fun cancelUpload(id: String) {
        viewModelScope.launch { uploadManager.cancel(id) }
    }

    fun pauseBatch(batchId: String) = uploadManager.pauseBatch(batchId)
    fun resumeBatch(batchId: String) = uploadManager.resumeBatch(batchId)
    fun overrideBatch(batchId: String) = uploadManager.overrideBatchConflicts(batchId)
    fun cancelBatch(batchId: String) {
        viewModelScope.launch { uploadManager.cancelBatch(batchId) }
    }

    fun clearFinishedUploads() = uploadManager.clearFinished()

    // --- Downloads ---

    fun downloadFile(item: Resource, target: Uri) {
        val serverId = activeId() ?: return
        downloadManager.enqueueFile(serverId, item, target)
        _messages.tryEmit("A descarregar \"${item.name}\"…")
    }

    fun downloadArchive(folder: Resource, target: Uri) {
        val serverId = activeId() ?: return
        downloadManager.enqueueArchive(serverId, folder, target)
        _messages.tryEmit("A descarregar \"${folder.name}\" como ZIP…")
    }

    fun downloadFolder(folder: Resource, treeUri: Uri) {
        val serverId = activeId() ?: return
        viewModelScope.launch {
            _messages.emit("A preparar \"${folder.name}\"…")
            try {
                repo.renewIfNeeded()
                val r = downloadManager.enqueueFolder(serverId, folder, treeUri)
                val msg = buildString {
                    append("\"${r.folderName}\": ")
                    if (r.queued > 0) append("${r.queued} ficheiro(s), ${formatSize(r.totalBytes)} em fila.")
                    else append("pasta criada, sem ficheiros para descarregar.")
                    if (r.skipped > 0) append(" ${r.skipped} ligação(ões) simbólica(s) ignorada(s).")
                }
                _messages.emit(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                sessionLost(e)
            } catch (e: Exception) {
                _messages.emit(friendlyError(e))
            }
        }
    }

    /** Descarrega a selecção (ficheiros e pastas) para uma pasta escolhida no telemóvel. */
    fun downloadItems(targets: List<Resource>, treeUri: Uri) {
        val serverId = activeId() ?: return
        if (targets.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            _messages.emit("A preparar ${targets.size} itens…")
            try {
                repo.renewIfNeeded()
                val name = if (path == "/") (activeServer?.displayName ?: "Ficheiros") else RemotePath.name(path)
                val r = downloadManager.enqueueItems(serverId, targets, treeUri, batchName = "$name (${targets.size} itens)")
                val msg = buildString {
                    if (r.queued > 0) append("${r.queued} ficheiro(s), ${formatSize(r.totalBytes)} em fila.")
                    else append("Pastas criadas, sem ficheiros para descarregar.")
                    if (r.skipped > 0) append(" ${r.skipped} ligação(ões) simbólica(s) ignorada(s).")
                }
                _messages.emit(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpiredException) {
                sessionLost(e)
            } catch (e: Exception) {
                _messages.emit(friendlyError(e))
            }
        }
    }

    /** Nome sugerido para o ZIP da selecção. */
    fun selectionZipName(): String {
        val base = if (path == "/") (activeServer?.displayName ?: "ficheiros") else RemotePath.name(path)
        return "$base.zip"
    }

    /** A selecção num único ZIP, gerado pelo servidor. */
    fun downloadItemsZip(targets: List<Resource>, target: Uri, zipName: String) {
        val serverId = activeId() ?: return
        if (targets.isEmpty()) return
        clearSelection()
        downloadManager.enqueueArchiveOf(serverId, path, targets.map { it.name }, target, zipName)
        _messages.tryEmit("A descarregar ${targets.size} itens como ZIP…")
    }

    fun pauseDownload(id: String) = downloadManager.pause(id)
    fun resumeDownload(id: String) = downloadManager.resume(id)
    fun cancelDownload(id: String) {
        viewModelScope.launch { downloadManager.cancel(id) }
    }
    fun pauseDownloadBatch(batchId: String) = downloadManager.pauseBatch(batchId)
    fun resumeDownloadBatch(batchId: String) = downloadManager.resumeBatch(batchId)
    fun cancelDownloadBatch(batchId: String) {
        viewModelScope.launch { downloadManager.cancelBatch(batchId) }
    }
    fun clearFinishedDownloads() = downloadManager.clearFinished()

    /** Nome do servidor de uma transferência (para o painel, quando há vários servidores). */
    fun serverName(serverId: String): String? =
        if (servers.value.size > 1) servers.value.firstOrNull { it.id == serverId }?.displayName else null

    fun showMessage(message: String) {
        _messages.tryEmit(message)
    }

    // --- Bloqueio ---

    var appLockEnabled by mutableStateOf(appLock.enabled)
        private set

    /** Chamado depois de a autenticação ter sido confirmada (ao ligar) ou directamente (ao desligar). */
    fun setAppLock(enabled: Boolean) {
        appLock.setEnabled(enabled)
        appLockEnabled = enabled
        _messages.tryEmit(if (enabled) "A app passa a pedir a impressão digital ao abrir." else "Bloqueio desligado.")
    }

    // --- Sessão ---

    /**
     * "Terminar sessão" no servidor activo: esquece a palavra-passe guardada, cancela as
     * transferências desse servidor e volta à lista. O servidor continua guardado.
     */
    fun signOut() {
        val server = activeServer ?: return
        viewModelScope.launch {
            uploadManager.cancelServer(server.id)
            downloadManager.cancelServer(server.id)
            repo.signOut(server.id)
            clearFiles()
            activeServer = null
            screen = if (servers.value.isEmpty()) Screen.Editor(null) else Screen.Servers
        }
    }

    /**
     * A sessão caiu sem o utilizador pedir. Se a palavra-passe ainda estiver guardada, o
     * login automático só falhou por agora (ex.: sem rede): mostra-se o erro e fica tudo como
     * está. Se já não estiver (mudou no servidor), pede-se de novo no editor.
     */
    private fun sessionLost(e: SessionExpiredException) {
        val server = activeServer ?: run { screen = Screen.Servers; return }
        repo.dropToken(server.id)
        if (repo.hasSession(server.id)) {
            error = "Não foi possível voltar a entrar no servidor. Puxa a lista para tentar de novo."
        } else {
            clearFiles()
            repo.leaveActive()
            activeServer = null
            screen = Screen.Editor(server, e.message)
        }
    }
}
