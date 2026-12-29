package com.mesflit.mlbbskinswap.transport

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.mesflit.mlbbskinswap.IPrivilegedFsService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.File

enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_NEEDED,
    READY,
}

class ShizukuTransport(private val context: Context) : PrivilegedTransport {

    override val label: String = "Shizuku"

    private val bindMutex = Mutex()
    @Volatile
    private var service: IPrivilegedFsService? = null
    private var activeConnection: ServiceConnection? = null
    private var activeArgs: Shizuku.UserServiceArgs? = null

    private suspend fun ensureService(): IPrivilegedFsService = bindMutex.withLock {
        val current = service
        if (current != null && current.asBinder().isBinderAlive) {
            return current
        }
        val status = checkStatus(context)
        when (status) {
            ShizukuStatus.NOT_INSTALLED -> throw IllegalStateException(
                "Shizuku is not installed. Install Shizuku from Play Store or GitHub."
            )
            ShizukuStatus.NOT_RUNNING -> throw IllegalStateException(
                "Shizuku service is not running. Start it inside Shizuku via Wireless Debugging."
            )
            ShizukuStatus.PERMISSION_NEEDED -> throw IllegalStateException(
                "Shizuku permission is not granted. Request permission from the Connect tab."
            )
            ShizukuStatus.READY -> Unit
        }

        val deferred = CompletableDeferred<IPrivilegedFsService>()
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, PrivilegedFsService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("fs_service")
            .debuggable(false)
            .version(1)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) {
                    val iface = IPrivilegedFsService.Stub.asInterface(binder)
                    service = iface
                    if (!deferred.isCompleted) deferred.complete(iface)
                } else if (!deferred.isCompleted) {
                    deferred.completeExceptionally(IllegalStateException("Shizuku servisi geçersiz binder döndürdü"))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }

        activeArgs = args
        activeConnection = conn
        withContext(Dispatchers.Main) {
            Shizuku.bindUserService(args, conn)
        }
        withTimeout(10_000L) { deferred.await() }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val svc = ensureService()
            val info = svc.ping()
            val probe = svc.filterExisting(mutableListOf(MlbbPaths.remoteFullPath("Document/android/Document.unity3d")))
            val mlbbFound = probe.isNotEmpty()
            if (mlbbFound) {
                "Shizuku active ($info), MLBB files accessible"
            } else {
                "Shizuku active ($info), MLBB data folder not found"
            }
        }
    }

    override suspend fun batchExists(relPaths: List<String>): Set<String> = withContext(Dispatchers.IO) {
        val svc = ensureService()
        val uniq = relPaths.distinct()
        val found = HashSet<String>()
        val prefix = "${MlbbPaths.REMOTE_ASSETS}/"
        for (chunk in uniq.chunked(400)) {
            val fulls = chunk.mapTo(ArrayList(chunk.size)) { MlbbPaths.remoteFullPath(it) }
            val existing = svc.filterExisting(fulls)
            for (full in existing) {
                found.add(full.removePrefix(prefix))
            }
        }
        found
    }

    override suspend fun listAudioMatching(regexPatterns: List<String>): List<String> = withContext(Dispatchers.IO) {
        if (regexPatterns.isEmpty()) return@withContext emptyList()
        val svc = ensureService()
        val dir = MlbbPaths.remoteFullPath("Audio/android")
        val names = svc.listDirMatching(dir, ArrayList(regexPatterns))
        names.map { "Audio/android/$it" }
    }

    override suspend fun pullFile(relPath: String, localDst: File): Boolean = withContext(Dispatchers.IO) {
        val svc = ensureService()
        localDst.parentFile?.mkdirs()
        val pfd = ParcelFileDescriptor.open(
            localDst,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
        )
        val ok = try {
            svc.copyFromRemote(MlbbPaths.remoteFullPath(relPath), pfd)
        } finally {
            runCatching { pfd.close() }
        }
        if (!ok) {
            localDst.delete()
        }
        ok && localDst.isFile && localDst.length() > 0L
    }

    override suspend fun pushFile(localSrc: File, relPath: String) = withContext(Dispatchers.IO) {
        require(localSrc.isFile) { "Gönderilecek yerel dosya bulunamadı: ${localSrc.name}" }
        val svc = ensureService()
        val pfd = ParcelFileDescriptor.open(localSrc, ParcelFileDescriptor.MODE_READ_ONLY)
        val ok = try {
            svc.copyToRemote(pfd, MlbbPaths.remoteFullPath(relPath))
        } finally {
            runCatching { pfd.close() }
        }
        if (!ok) {
            throw IllegalStateException("Failed to write file via Shizuku: $relPath")
        }
    }

    override suspend fun deleteFile(relPath: String) = withContext(Dispatchers.IO) {
        val svc = ensureService()
        svc.deleteFile(MlbbPaths.remoteFullPath(relPath))
        Unit
    }

    override suspend fun forceStopMlbb() = withContext(Dispatchers.IO) {
        runCatching {
            ensureService().forceStopPackage(MlbbPaths.MLBB_PACKAGE)
        }
        Unit
    }

    override fun close() {
        val args = activeArgs
        val conn = activeConnection
        service = null
        activeArgs = null
        activeConnection = null
        if (args != null && conn != null) {
            runCatching { Shizuku.unbindUserService(args, conn, true) }
        }
    }

    companion object {
        private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
        const val PERMISSION_REQUEST_CODE = 5601

        fun isShizukuInstalled(context: Context): Boolean = runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            true
        }.getOrDefault(false)

        fun checkStatus(context: Context): ShizukuStatus {
            if (!Shizuku.pingBinder()) {
                return if (isShizukuInstalled(context)) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            }
            if (Shizuku.isPreV11()) return ShizukuStatus.NOT_RUNNING
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_NEEDED
        }
    }
}
