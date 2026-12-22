package com.toshgate.filebrowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toshgate.filebrowser.data.ServerProfile
import com.toshgate.filebrowser.ui.components.IconTile
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(vm: AppViewModel) {
    val servers by vm.servers.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    val canGoBack = vm.activeServer != null

    LaunchedEffect(Unit) { vm.messages.collectLatest { snackbar.showSnackbar(it) } }
    BackHandler(enabled = canGoBack) { vm.navigateBack() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Servidores") },
                navigationIcon = {
                    if (canGoBack) {
                        IconButton(onClick = { vm.navigateBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais opções") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            AppLockMenuItem(vm, onDone = { menu = false })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("Adicionar") },
                icon = { Icon(Icons.Default.Add, null) },
                onClick = vm::addServer,
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(servers.sortedBy { it.displayName.lowercase() }, key = { it.id }) { server ->
                ServerCard(
                    server = server,
                    active = server.id == vm.activeServer?.id,
                    connecting = server.id == vm.connectingId,
                    hasPassword = vm.hasSavedPassword(server),
                    onOpen = { vm.openServer(server) },
                    onEdit = { vm.editServer(server) },
                )
            }
        }
    }
}

@Composable
private fun ServerCard(
    server: ServerProfile,
    active: Boolean,
    connecting: Boolean,
    hasPassword: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    ElevatedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (connecting) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
            } else {
                IconTile(
                    if (active) Icons.Default.CheckCircle else Icons.Default.Dns,
                    if (active) c.primaryContainer else c.secondaryContainer,
                    if (active) c.onPrimaryContainer else c.onSecondaryContainer,
                    size = 48.dp,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(server.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    server.accountLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!server.isHttps) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LockOpen, null, Modifier.size(14.dp), tint = c.tertiary)
                            Spacer(Modifier.width(4.dp))
                            Text("Sem cifra (http)", style = MaterialTheme.typography.labelSmall, color = c.tertiary)
                        }
                    }
                    if (!hasPassword) {
                        Text("Pede palavra-passe", style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                    }
                }
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Editar ${server.displayName}") }
        }
    }
}
