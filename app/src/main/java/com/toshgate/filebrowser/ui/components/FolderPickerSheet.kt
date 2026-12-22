package com.toshgate.filebrowser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.toshgate.filebrowser.data.RemotePath
import com.toshgate.filebrowser.data.Resource
import com.toshgate.filebrowser.data.friendlyError
import com.toshgate.filebrowser.ui.NameDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Escolher a pasta de destino para copiar ou mover [sources]. Mostra só pastas; as pastas a
 * copiar/mover (e o que está dentro delas) não podem ser destino.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerSheet(
    sources: List<Resource>,
    copy: Boolean,
    startPath: String,
    rootLabel: String,
    listFolders: suspend (String) -> List<Resource>,
    createFolder: suspend (parent: String, name: String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (destinationDir: String) -> Unit,
) {
    var path by remember { mutableStateOf(RemotePath.normalize(startPath)) }
    var folders by remember { mutableStateOf<List<Resource>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var newFolder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Uma pasta não pode ir para dentro de si própria nem das suas subpastas.
    fun blocked(dir: String) = sources.any { it.isDir && (dir == it.path || dir.startsWith(it.path + "/")) }
    val alreadyHere = !copy && sources.all { RemotePath.parent(it.path) == path }
    val what = if (sources.size == 1) "\"${sources.first().name}\"" else "${sources.size} itens"
    val canConfirm = !loading && error == null && !blocked(path) && !alreadyHere

    LaunchedEffect(path, reload) {
        loading = true
        error = null
        try {
            folders = listFolders(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = friendlyError(e)
            folders = emptyList()
        } finally {
            loading = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Text(
                "${if (copy) "Copiar" else "Mover"} $what",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                "Escolhe a pasta de destino",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(8.dp))
            Breadcrumbs(path = path, onNavigate = { path = it }, rootLabel = rootLabel, modifier = Modifier.fillMaxWidth())
            TextButton(
                onClick = { newFolder = true },
                enabled = !loading && error == null && !blocked(path),
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                Icon(Icons.Default.CreateNewFolder, null)
                Spacer(Modifier.width(8.dp))
                Text("Nova pasta aqui")
            }
            HorizontalDivider()

            Box(Modifier.weight(1f).fillMaxWidth()) {
                val err = error
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    err != null -> MessageState(
                        icon = Icons.Default.CloudOff,
                        title = "Não foi possível abrir esta pasta",
                        body = err,
                        actionLabel = "Tentar de novo",
                        onAction = { reload++ },
                    )
                    folders.isEmpty() -> MessageState(
                        icon = Icons.Default.FolderOpen,
                        title = "Sem subpastas",
                        body = "Podes ${if (copy) "copiar" else "mover"} para esta pasta ou criar uma nova.",
                    )
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(folders, key = { it.path }) { folder ->
                            val disabled = blocked(folder.path)
                            ListItem(
                                headlineContent = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = if (disabled) {
                                    { Text("Faz parte da selecção") }
                                } else null,
                                leadingContent = {
                                    val c = MaterialTheme.colorScheme
                                    IconTile(
                                        if (disabled) Icons.Default.FolderOff else Icons.Default.Folder,
                                        if (disabled) c.surfaceContainerHighest else c.primaryContainer,
                                        if (disabled) c.onSurfaceVariant else c.onPrimaryContainer,
                                    )
                                },
                                modifier = if (disabled) Modifier else Modifier.clickable { path = folder.path },
                            )
                        }
                    }
                }
            }

            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                when {
                    blocked(path) -> Hint("Não é possível ${if (copy) "copiar" else "mover"} uma pasta para dentro dela própria.")
                    alreadyHere -> Hint(if (sources.size == 1) "$what já está nesta pasta." else "Os itens já estão nesta pasta.")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancelar") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onConfirm(path) }, enabled = canConfirm) {
                        Text(if (copy) "Copiar para aqui" else "Mover para aqui")
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }

    if (newFolder) {
        NameDialog(
            title = "Nova pasta",
            initial = "",
            confirmLabel = "Criar",
            onDismiss = { newFolder = false },
            onConfirm = { name ->
                newFolder = false
                scope.launch {
                    try {
                        createFolder(path, name)
                        // Entra logo na pasta nova: é quase sempre o destino pretendido.
                        path = RemotePath.join(path, name.trim())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = friendlyError(e)
                    }
                }
            },
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}
