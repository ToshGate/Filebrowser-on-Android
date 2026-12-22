package com.toshgate.filebrowser.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.toshgate.filebrowser.security.AppLock
import com.toshgate.filebrowser.ui.components.IconTile

fun Context.findActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Ecrã por cima de tudo enquanto a app está bloqueada. Pede a impressão digital ao aparecer. */
@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    var error by remember { mutableStateOf<String?>(null) }
    val authenticate = {
        if (activity != null) {
            AppLock.authenticate(
                activity,
                title = "Desbloquear File Browser",
                onSuccess = onUnlocked,
                onError = { error = it },
            )
        }
    }
    LaunchedEffect(Unit) { authenticate() }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            IconTile(
                Icons.Default.Lock,
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
                size = 80.dp,
            )
            Spacer(Modifier.height(24.dp))
            Text("File Browser está bloqueado", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "As transferências continuam em segundo plano.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            error?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(32.dp))
            Button(onClick = { error = null; authenticate() }) {
                Icon(Icons.Default.Fingerprint, null)
                Spacer(Modifier.width(8.dp))
                Text("Desbloquear")
            }
        }
    }
}

/**
 * Entrada de menu para ligar/desligar o bloqueio. Ligar exige autenticar primeiro, para
 * confirmar que funciona; se o telemóvel não tiver bloqueio de ecrã, explica porquê.
 */
@Composable
fun AppLockMenuItem(vm: AppViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val available = remember { AppLock.isAvailable(context) }
    DropdownMenuItem(
        text = {
            Column {
                Text("Bloquear com impressão digital")
                Text(
                    if (available) "Pede autenticação ao abrir a app"
                    else "Configura primeiro um bloqueio de ecrã no telemóvel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = { Icon(Icons.Default.Fingerprint, null) },
        trailingIcon = { Switch(checked = vm.appLockEnabled, onCheckedChange = null, enabled = available) },
        enabled = available,
        onClick = {
            onDone()
            if (vm.appLockEnabled) {
                vm.setAppLock(false)
            } else {
                context.findActivity()?.let { activity ->
                    AppLock.authenticate(
                        activity,
                        title = "Activar bloqueio",
                        onSuccess = { vm.setAppLock(true) },
                        onError = { vm.showMessage(it) },
                    )
                }
            }
        },
    )
}
