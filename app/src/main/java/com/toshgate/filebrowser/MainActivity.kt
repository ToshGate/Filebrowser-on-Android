package com.toshgate.filebrowser

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.toshgate.filebrowser.ui.App
import com.toshgate.filebrowser.ui.theme.FileBrowserTheme

/** FragmentActivity (e não ComponentActivity) porque o diálogo de impressão digital precisa dela. */
class MainActivity : FragmentActivity() {
    private val appLock by lazy { AppGraph.get(this).appLock }

    override fun onCreate(savedInstanceState: Bundle?) {
        // O Android 15+ força edge-to-edge; assim fica igual em todas as versões.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            FileBrowserTheme {
                Surface(Modifier.fillMaxSize()) {
                    App()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appLock.onForeground()
    }

    override fun onStop() {
        super.onStop()
        // Rodar o ecrã também passa por aqui, mas volta em milissegundos: não chega para bloquear.
        if (!isChangingConfigurations) appLock.onBackground()
    }
}
