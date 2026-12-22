package com.toshgate.filebrowser.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toshgate.filebrowser.data.ConflictPolicy
import com.toshgate.filebrowser.data.Resource
import com.toshgate.filebrowser.download.DownloadRecord
import com.toshgate.filebrowser.transfer.mimeTypeFor
import com.toshgate.filebrowser.ui.components.AboutDialog
import com.toshgate.filebrowser.ui.components.Breadcrumbs
import com.toshgate.filebrowser.ui.components.FileTile
import com.toshgate.filebrowser.ui.components.FolderPickerSheet
import com.toshgate.filebrowser.ui.components.ItemActionsSheet
import com.toshgate.filebrowser.ui.components.MessageState
import com.toshgate.filebrowser.ui.components.NewItemSheet
import com.toshgate.filebrowser.ui.components.TransfersBanner
import kotlinx.coroutines.flow.collectLatest

/** Só uma coisa aberta de cada vez por cima da lista. */
private sealed interface Overlay {
    data object NewItem : Overlay
    data class Actions(val item: Resource) : Overlay
    data class Transfers(val tab: Int) : Overlay
    data object NewFolder : Overlay
    data class Rename(val item: Resource) : Overlay
    data class Delete(val items: List<Resource>) : Overlay
    data object About : Overlay
    data class PickDestination(val items: List<Resource>, val copy: Boolean) : Overlay
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val uploads by vm.uploads.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val activeTransfers = uploads.count { it.isActive } + downloads.count { it.isActive }
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var accountMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // collectLatest: uma mensagem nova substitui a anterior em vez de esperar que desapareça.
        vm.messages.collectLatest { snackbar.showSnackbar(it) }
    }
    // Ao mudar de pasta, volta ao topo da lista.
    LaunchedEffect(vm.path) { listState.scrollToItem(0) }

    BackHandler(enabled = vm.selectionMode || vm.path != "/") {
        if (vm.selectionMode) vm.clearSelection() else vm.back()
    }

    // --- Selectores do Storage Access Framework ---
    // OpenDocument / OpenDocumentTree / CreateDocument (e não GetContent) para podermos pedir
    // uma permissão persistente e os workers conseguirem retomar depois de a app fechar.

    val uploadFilesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.upload(uris)
    }
    val uploadFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.uploadFolder(uri)
    }
    val saveAsPicker = rememberLauncherForActivityResult(CreateDocumentFor()) { uri ->
        vm.pendingSelection?.let { selection ->
            vm.pendingSelection = null
            if (uri != null) vm.downloadItemsZip(selection, uri, vm.selectionZipName())
            return@rememberLauncherForActivityResult
        }
        val item = vm.pendingDownload
        vm.pendingDownload = null
        if (uri != null && item != null) {
            if (item.isDir) vm.downloadArchive(item, uri) else vm.downloadFile(item, uri)
        }
    }
    val downloadFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        vm.pendingSelection?.let { selection ->
            vm.pendingSelection = null
            if (uri != null) vm.downloadItems(selection, uri)
            return@rememberLauncherForActivityResult
        }
        val item = vm.pendingDownload
        vm.pendingDownload = null
        if (uri != null && item != null) vm.downloadFolder(item, uri)
    }

    // Android 13+: sem esta permissão a notificação de progresso não aparece (a transferência
    // funciona na mesma). Pedimo-la antes da primeira transferência e depois seguimos em frente.
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterPermission?.invoke()
        afterPermission = null
    }
    val withNotifications: (() -> Unit) -> Unit = { action ->
        // Todos os selectores do sistema passam por aqui: voltar deles não volta a bloquear a app.
        vm.appLock.allowNextReturn()
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            afterPermission = action
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }
    val download: (Resource) -> Unit = { item ->
        withNotifications {
            vm.pendingDownload = item
            if (item.isDir) downloadFolderPicker.launch(null) else saveAsPicker.launch(item.name)
        }
    }
    val downloadZip: (Resource) -> Unit = { item ->
        withNotifications {
            vm.pendingDownload = item
            saveAsPicker.launch("${item.name}.zip")
        }
    }
    /** Descarregar a selecção: um só ficheiro usa "Guardar como"; o resto vai para uma pasta. */
    val downloadSelection: () -> Unit = {
        val selection = vm.selectedItems
        val single = selection.singleOrNull()
        if (single != null && !single.isDir) {
            vm.clearSelection()
            download(single)
        } else if (selection.isNotEmpty()) {
            withNotifications {
                vm.pendingSelection = selection
                downloadFolderPicker.launch(null)
            }
        }
    }
    val downloadSelectionZip: () -> Unit = {
        val selection = vm.selectedItems
        if (selection.isNotEmpty()) {
            withNotifications {
                vm.pendingSelection = selection
                saveAsPicker.launch(vm.selectionZipName())
            }
        }
    }
    val openTransfers = {
        val tab = if (uploads.isEmpty() || (downloads.any { it.isActive } && uploads.none { it.isActive })) {
            TAB_DOWNLOADS
        } else TAB_UPLOADS
        overlay = Overlay.Transfers(tab)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            // Cabeçalho fixo: barra com fundo tonal + faixa dos breadcrumbs. As cores são as
            // mesmas com e sem scroll, para o cabeçalho ter sempre o mesmo aspecto.
            Column {
                if (vm.selectionMode) SelectionTopBar(
                    count = vm.selected.size,
                    allSelected = vm.selected.size == vm.items.size,
                    onClose = vm::clearSelection,
                    onSelectAll = vm::selectAll,
                    onCopy = { overlay = Overlay.PickDestination(vm.selectedItems, copy = true) },
                    onMove = { overlay = Overlay.PickDestination(vm.selectedItems, copy = false) },
                    onDelete = { overlay = Overlay.Delete(vm.selectedItems) },
                    onDownload = downloadSelection,
                    onDownloadZip = downloadSelectionZip,
                ) else TopAppBar(
                    title = {
                        Text(
                            if (vm.path == "/") (vm.activeServer?.displayName ?: "Ficheiros") else vm.path.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        if (vm.path != "/") {
                            IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                        }
                    },
                    actions = {
                        if (uploads.isNotEmpty() || downloads.isNotEmpty()) {
                            IconButton(onClick = openTransfers) {
                                BadgedBox(badge = { if (activeTransfers > 0) Badge { Text("$activeTransfers") } }) {
                                    Icon(Icons.Default.SwapVert, "Transferências")
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { sortMenu = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, "Ordenar")
                            }
                            SortMenu(
                                expanded = sortMenu,
                                current = vm.sortBy,
                                ascending = vm.sortAscending,
                                onDismiss = { sortMenu = false },
                                onSelect = { vm.sort(it); sortMenu = false },
                            )
                        }
                        Box {
                            IconButton(onClick = { accountMenu = true }) { Icon(Icons.Default.MoreVert, "Mais opções") }
                            DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                                // Com que conta e em que servidor se está ligado.
                                vm.activeServer?.accountLabel?.let { label ->
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    )
                                    HorizontalDivider()
                                }
                                DropdownMenuItem(
                                    text = { Text("Mudar de servidor") },
                                    leadingIcon = { Icon(Icons.Default.Dns, null) },
                                    onClick = { accountMenu = false; vm.showServers() },
                                )
                                AppLockMenuItem(vm, onDone = { accountMenu = false })
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Acerca") },
                                    leadingIcon = { Icon(Icons.Default.Info, null) },
                                    onClick = { accountMenu = false; overlay = Overlay.About },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("Terminar sessão")
                                            Text(
                                                "Esquece a palavra-passe deste servidor",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                                    onClick = { accountMenu = false; vm.signOut() },
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Breadcrumbs(
                        path = vm.path,
                        onNavigate = { vm.load(it) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        rootLabel = vm.activeServer?.displayName ?: "Início",
                    )
                }
            }
        },
        floatingActionButton = {
            if (!vm.selectionMode) {
                ExtendedFloatingActionButton(
                    text = { Text("Novo") },
                    icon = { Icon(Icons.Default.Add, null) },
                    expanded = fabExpanded,
                    onClick = { overlay = Overlay.NewItem },
                )
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = vm.loading && vm.items.isNotEmpty(),
            onRefresh = { vm.load() },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
            ) {
                if (activeTransfers > 0) {
                    item(key = "transfers") {
                        TransfersBanner(uploads, downloads, onClick = openTransfers)
                    }
                }
                val error = vm.error
                when {
                    vm.loading && vm.items.isEmpty() -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    error != null -> item(key = "error") {
                        MessageState(
                            icon = Icons.Default.CloudOff,
                            title = "Não foi possível abrir esta pasta",
                            body = error,
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                            actionLabel = "Tentar de novo",
                            onAction = { vm.load() },
                        )
                    }
                    vm.items.isEmpty() -> item(key = "empty") {
                        MessageState(
                            icon = Icons.Default.FolderOpen,
                            title = "Esta pasta está vazia",
                            body = "Carrega ficheiros do telemóvel ou cria uma pasta nova.",
                            actionLabel = "Adicionar",
                            onAction = { overlay = Overlay.NewItem },
                        )
                    }
                    else -> items(vm.items, key = { it.path }) { item ->
                        FileRow(
                            item = item,
                            thumbnailUrl = vm.thumbnailUrl(item),
                            vm = vm,
                            modifier = Modifier.animateItem(),
                            selectionMode = vm.selectionMode,
                            selected = item.path in vm.selected,
                            onClick = {
                                when {
                                    vm.selectionMode -> vm.toggleSelection(item)
                                    item.isDir -> vm.open(item)
                                    else -> overlay = Overlay.Actions(item)
                                }
                            },
                            onLongClick = { vm.toggleSelection(item) },
                            onMore = { overlay = Overlay.Actions(item) },
                        )
                    }
                }
            }
        }
    }

    // --- Sheets e diálogos ---
    when (val o = overlay) {
        null -> Unit
        Overlay.NewItem -> NewItemSheet(
            onDismiss = { overlay = null },
            onUploadFiles = {
                overlay = null
                withNotifications { uploadFilesPicker.launch(arrayOf("*/*")) }
            },
            onUploadFolder = {
                overlay = null
                withNotifications { uploadFolderPicker.launch(null) }
            },
            onNewFolder = { overlay = Overlay.NewFolder },
        )
        is Overlay.Actions -> ItemActionsSheet(
            item = o.item,
            thumbnailUrl = vm.thumbnailUrl(o.item),
            imageLoader = vm.imageLoader,
            onDismiss = { overlay = null },
            onOpen = { overlay = null; vm.open(o.item) },
            onDownload = { overlay = null; download(o.item) },
            onDownloadZip = { overlay = null; downloadZip(o.item) },
            onCopy = { overlay = Overlay.PickDestination(listOf(o.item), copy = true) },
            onMove = { overlay = Overlay.PickDestination(listOf(o.item), copy = false) },
            onRename = { overlay = Overlay.Rename(o.item) },
            onDelete = { overlay = Overlay.Delete(listOf(o.item)) },
        )
        is Overlay.PickDestination -> FolderPickerSheet(
            sources = o.items,
            copy = o.copy,
            startPath = vm.path,
            rootLabel = vm.activeServer?.displayName ?: "Início",
            listFolders = vm::listFolders,
            createFolder = vm::createFolderIn,
            onDismiss = { overlay = null },
            onConfirm = { destination -> overlay = null; vm.copyOrMove(o.items, destination, o.copy) },
        )
        is Overlay.Transfers -> TransfersSheet(
            uploads = uploads,
            downloads = downloads,
            initialTab = o.tab,
            uploadActions = remember(vm) {
                TransferActions(
                    pause = vm::pauseUpload,
                    resume = vm::resumeUpload,
                    cancel = vm::cancelUpload,
                    pauseBatch = vm::pauseBatch,
                    resumeBatch = vm::resumeBatch,
                    cancelBatch = vm::cancelBatch,
                    clearFinished = vm::clearFinishedUploads,
                    override = vm::overrideUpload,
                    overrideBatch = vm::overrideBatch,
                    serverName = vm::serverName,
                )
            },
            downloadActions = remember(vm) {
                TransferActions(
                    pause = vm::pauseDownload,
                    resume = vm::resumeDownload,
                    cancel = vm::cancelDownload,
                    pauseBatch = vm::pauseDownloadBatch,
                    resumeBatch = vm::resumeDownloadBatch,
                    cancelBatch = vm::cancelDownloadBatch,
                    clearFinished = vm::clearFinishedDownloads,
                    serverName = vm::serverName,
                    open = { id ->
                        val record = vm.downloads.value.firstOrNull { it.id == id }
                        if (record != null && !openLocalFile(context, record)) {
                            vm.showMessage("Nenhuma app instalada abre \"${record.name}\".")
                        }
                    },
                )
            },
            onDismiss = { overlay = null },
        )
        Overlay.NewFolder -> NameDialog(
            title = "Nova pasta",
            initial = "",
            confirmLabel = "Criar",
            onDismiss = { overlay = null },
            onConfirm = { vm.createFolder(it); overlay = null },
        )
        is Overlay.Rename -> NameDialog(
            title = "Mudar o nome",
            initial = o.item.name,
            confirmLabel = "Mudar",
            onDismiss = { overlay = null },
            onConfirm = { vm.rename(o.item, it); overlay = null },
        )
        Overlay.About -> AboutDialog(onDismiss = { overlay = null })
        is Overlay.Delete -> ConfirmDeleteDialog(
            items = o.items,
            onDismiss = { overlay = null },
            onConfirm = { vm.deleteItems(o.items); overlay = null },
        )
    }

    vm.pendingConflict?.let { conflict ->
        CopyMoveConflictDialog(
            names = conflict.items.map { it.name },
            copy = conflict.copy,
            onResolve = vm::resolveConflict,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: Resource,
    thumbnailUrl: String?,
    vm: AppViewModel,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modified = formatModified(item.modified)
    val details = when {
        item.isDir -> modified
        modified != null -> "${formatSize(item.size)}, $modified"
        else -> formatSize(item.size)
    }
    ListItem(
        modifier = modifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = if (selected) "Desmarcar" else "Seleccionar",
            )
            .semantics { this.selected = selected },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else ListItemDefaults.colors(),
        leadingContent = {
            Box {
                FileTile(item, thumbnailUrl, vm.imageLoader)
                if (selected) {
                    // Visto sobre a miniatura: a selecção nota-se mesmo de relance.
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 4.dp, y = 4.dp)
                            .size(20.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape),
                    )
                }
            }
        },
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (details != null) {
            { Text(details, maxLines = 1) }
        } else null,
        trailingContent = {
            if (selectionMode) {
                // O toque na linha já marca; a caixa só mostra o estado.
                Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            } else {
                IconButton(onClick = onMore) { Icon(Icons.Default.MoreVert, "Opções de ${item.name}") }
            }
        },
    )
}

/** Barra de topo enquanto há itens seleccionados. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onDownload: () -> Unit,
    onDownloadZip: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(if (count == 1) "1 seleccionado" else "$count seleccionados", maxLines = 1) },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cancelar selecção") }
        },
        actions = {
            IconButton(onClick = onDownload) { Icon(Icons.Default.FileDownload, "Descarregar") }
            IconButton(onClick = onMove) { Icon(Icons.AutoMirrored.Filled.DriveFileMove, "Mover para…") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Apagar") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais acções") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!allSelected) {
                        DropdownMenuItem(
                            text = { Text("Seleccionar tudo") },
                            leadingIcon = { Icon(Icons.Default.SelectAll, null) },
                            onClick = { menu = false; onSelectAll() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Copiar para…") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = { menu = false; onCopy() },
                    )
                    DropdownMenuItem(
                        text = { Text("Descarregar como ZIP") },
                        leadingIcon = { Icon(Icons.Default.FolderZip, null) },
                        onClick = { menu = false; onDownloadZip() },
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            scrolledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            titleContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            navigationIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            actionIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    )
}

@Composable
private fun SortMenu(
    expanded: Boolean,
    current: SortBy,
    ascending: Boolean,
    onDismiss: () -> Unit,
    onSelect: (SortBy) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        SortBy.entries.forEach { option ->
            val selected = option == current
            DropdownMenuItem(
                text = { Text(option.label) },
                leadingIcon = {
                    if (selected) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp))
                },
                trailingIcon = if (selected) {
                    {
                        Icon(
                            if (ascending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                            if (ascending) "Crescente" else "Decrescente",
                        )
                    }
                } else null,
                onClick = { onSelect(option) },
            )
        }
    }
}

/** Abre um ficheiro descarregado noutra app. Devolve false se nenhuma o souber abrir. */
private fun openLocalFile(context: Context, record: DownloadRecord): Boolean {
    val uri = record.localUri ?: return false
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mimeTypeFor(record.name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

/** Já existem itens com o mesmo nome no destino. null = cancelar (ignorar esses itens). */
@Composable
private fun CopyMoveConflictDialog(names: List<String>, copy: Boolean, onResolve: (ConflictPolicy?) -> Unit) {
    val single = names.singleOrNull()
    val verb = if (copy) "copiar" else "mover"
    AlertDialog(
        onDismissRequest = { onResolve(null) },
        icon = { Icon(Icons.Default.FileCopy, null) },
        title = { Text(if (single != null) "\"$single\" já existe" else "${names.size} itens já existem") },
        text = {
            Text(
                if (single != null) {
                    "Na pasta de destino já há um item com este nome. Podes substituí-lo pelo que estás a " +
                        "$verb, ou manter os dois: o novo fica com \"(1)\" no nome."
                } else {
                    "Na pasta de destino já há itens com estes nomes: ${names.take(3).joinToString(", ") { "\"$it\"" }}" +
                        (if (names.size > 3) " e mais ${names.size - 3}" else "") +
                        ". Podes substituí-los, manter os dois (os novos ficam com \"(1)\" no nome) " +
                        "ou ignorar estes itens."
                }
            )
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onResolve(ConflictPolicy.KEEP_BOTH) }) { Text("Manter os dois") }
                TextButton(onClick = { onResolve(ConflictPolicy.REPLACE) }) {
                    Text(if (single != null) "Substituir" else "Substituir todos", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { onResolve(null) }) { Text(if (single != null) "Cancelar" else "Ignorar estes") }
            }
        },
    )
}
