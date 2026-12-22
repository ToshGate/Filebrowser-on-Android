package com.toshgate.filebrowser.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun App(vm: AppViewModel = viewModel()) {
    val locked by vm.appLock.locked.collectAsStateWithLifecycle()
    Box {
        AnimatedContent(
            targetState = vm.screen,
            // Só o tipo de ecrã conta para a animação (mudar de servidor no editor não anima).
            contentKey = { it::class },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.Files -> FilesScreen(vm)
                Screen.Servers -> ServersScreen(vm)
                is Screen.Editor -> ServerEditorScreen(vm, screen.server, screen.message)
            }
        }
        // Por cima de tudo: enquanto estiver bloqueada, nada da app fica visível.
        if (locked) LockScreen(onUnlocked = vm.appLock::unlock)
    }
}
