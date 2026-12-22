package com.toshgate.filebrowser

import android.content.Context
import coil.ImageLoader
import com.toshgate.filebrowser.data.AppSettings
import com.toshgate.filebrowser.data.ConnectionManager
import com.toshgate.filebrowser.data.CredentialStore
import com.toshgate.filebrowser.data.FileBrowserRepository
import com.toshgate.filebrowser.data.LegacyMigration
import com.toshgate.filebrowser.data.ServerStore
import com.toshgate.filebrowser.download.DownloadClient
import com.toshgate.filebrowser.download.DownloadManager
import com.toshgate.filebrowser.download.DownloadStore
import com.toshgate.filebrowser.security.AppLock
import com.toshgate.filebrowser.upload.TusClient
import com.toshgate.filebrowser.upload.UploadManager
import com.toshgate.filebrowser.upload.UploadStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Dependências partilhadas entre a UI e os workers (o WorkManager instancia
 * o worker sozinho, por isso precisa de um sítio onde as ir buscar).
 */
class AppGraph private constructor(context: Context) {
    val settings = AppSettings(context)
    val servers = ServerStore(context)
    val credentials = CredentialStore(context)

    /**
     * Cliente base, sem autenticação. Cada servidor deriva dele o seu próprio cliente (com o
     * seu token), partilhando o mesmo pool de ligações e as mesmas threads.
     */
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        // Depois de receber um chunk o servidor faz fsync, que pode demorar em discos lentos.
        .readTimeout(2, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    private val imageCaches = ConnectionManager.sharedImageCaches(context)

    val connections = ConnectionManager(servers, credentials, baseClient) {
        ImageLoader.Builder(context)
            .memoryCache(imageCaches.first)
            .diskCache(imageCaches.second)
            .crossfade(true)
    }

    val repository = FileBrowserRepository(servers, credentials, connections)
    val appLock = AppLock(settings)

    val uploadStore = UploadStore(context)
    val tus = TusClient(connections, context.contentResolver)
    val uploads = UploadManager(context, uploadStore, tus, connections)

    val downloadStore = DownloadStore(context)
    val downloadClient = DownloadClient(connections, context.contentResolver)
    val downloads = DownloadManager(context, downloadStore, connections)

    init {
        LegacyMigration.run(context, servers, credentials, settings)
        // Transferências da v1.0 não tinham servidor: pertencem ao servidor migrado.
        servers.activeId?.let { id ->
            uploadStore.updateWhere({ it.serverId.isBlank() }) { it.copy(serverId = id) }
            downloadStore.updateWhere({ it.serverId.isBlank() }) { it.copy(serverId = id) }
        }
    }

    companion object {
        @Volatile private var instance: AppGraph? = null

        fun get(context: Context): AppGraph =
            instance ?: synchronized(this) {
                instance ?: AppGraph(context.applicationContext).also { instance = it }
            }
    }
}
