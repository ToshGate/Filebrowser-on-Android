package com.toshgate.filebrowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.toshgate.filebrowser.data.ServerProfile
import com.toshgate.filebrowser.ui.components.IconTile

/**
 * Adicionar ou editar um servidor. Só guarda depois de conseguir entrar, por isso um
 * servidor guardado tem sempre o endereço e o utilizador certos.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerEditorScreen(vm: AppViewModel, server: ServerProfile?, message: String?) {
    val key = server?.id ?: "new"
    var name by rememberSaveable(key) { mutableStateOf(server?.name.orEmpty()) }
    var url by rememberSaveable(key) { mutableStateOf(server?.baseUrl ?: "https://") }
    var user by rememberSaveable(key) { mutableStateOf(server?.username.orEmpty()) }
    var password by rememberSaveable(key) { mutableStateOf("") }
    var showPassword by rememberSaveable(key) { mutableStateOf(false) }
    val hasSaved = server != null && vm.hasSavedPassword(server)
    var keepSignedIn by rememberSaveable(key) { mutableStateOf(server == null || hasSaved) }
    var confirmDelete by remember { mutableStateOf(false) }
    val servers by vm.servers.collectAsState()

    val isHttp = url.trim().startsWith("http://", ignoreCase = true)
    val urlFilled = url.trim().removePrefix("https://").removePrefix("http://").isNotBlank()
    // Ao editar com palavra-passe guardada, o campo vazio mantém a que existe.
    val passwordOk = password.isNotEmpty() || hasSaved
    val canSubmit = !vm.saving && urlFilled && user.isNotBlank() && passwordOk
    val submit = { if (canSubmit) vm.saveServer(server, name, url, user, password, keepSignedIn) }

    BackHandler(enabled = servers.isNotEmpty()) { vm.navigateBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (server == null) "Adicionar servidor" else "Editar servidor") },
                navigationIcon = {
                    if (servers.isNotEmpty()) {
                        IconButton(onClick = { vm.navigateBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                    }
                },
                actions = {
                    if (server != null) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Remover servidor") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (servers.isEmpty()) {
                    IconTile(
                        Icons.Default.FolderOpen,
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 72.dp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text("Bem-vindo", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Adiciona o teu servidor File Browser. Podes guardar vários e mudar entre eles.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                }

                message?.let {
                    Notice(Icons.Default.Info, it, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.height(16.dp))
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome (opcional)") },
                    placeholder = { Text("Casa, Trabalho…") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Endereço do servidor") },
                    supportingText = { Text("Ex.: https://exemplo.pt ou http://192.168.1.x:8080") },
                    leadingIcon = { Icon(Icons.Default.Dns, null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isHttp) {
                    Spacer(Modifier.height(4.dp))
                    Notice(
                        Icons.Default.LockOpen,
                        "Ligação sem cifra: a palavra-passe e os ficheiros passam pela rede sem protecção. " +
                            "Usa http:// só na tua rede local ou numa VPN.",
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Utilizador") },
                    leadingIcon = { Icon(Icons.Default.Person, null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Palavra-passe") },
                    placeholder = if (hasSaved) {
                        { Text("Guardada; deixa vazio para a manter") }
                    } else null,
                    leadingIcon = { Icon(Icons.Default.Lock, null) },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                if (showPassword) "Esconder palavra-passe" else "Mostrar palavra-passe",
                            )
                        }
                    },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = keepSignedIn, role = Role.Switch, onValueChange = { keepSignedIn = it })
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Guardar palavra-passe", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Entra sozinha neste servidor. Fica cifrada, só neste telemóvel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = keepSignedIn, onCheckedChange = null)
                }

                vm.editorError?.let {
                    Spacer(Modifier.height(16.dp))
                    Notice(Icons.Default.ErrorOutline, it, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                }

                Spacer(Modifier.height(24.dp))
                Button(onClick = submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    if (vm.saving) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text(if (server == null) "Ligar e guardar" else "Guardar e entrar")
                    }
                }
            }
        }
    }

    if (confirmDelete && server != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remover \"${server.displayName}\"?") },
            text = {
                Text("A app esquece o endereço e a palavra-passe e cancela as transferências deste servidor. Os ficheiros no servidor não são afectados.")
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.removeServer(server) }) {
                    Text("Remover", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
fun Notice(icon: ImageVector, text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
