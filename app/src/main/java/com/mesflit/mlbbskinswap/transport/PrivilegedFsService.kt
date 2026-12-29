package com.mesflit.mlbbskinswap.transport

import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.Keep
import com.mesflit.mlbbskinswap.IPrivilegedFsService
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Shizuku UserService running inside the privileged UID 2000 (shell) process.
 * Grants direct POSIX I/O to /sdcard/Android/data/com.mobile.legends on Android 11-16.
 */
@Keep
class PrivilegedFsService : IPrivilegedFsService.Stub() {

    override fun ping(): String = "uid=${Process.myUid()}"

    override fun filterExisting(fullPaths: MutableList<String>?): MutableList<String> {
        val result = ArrayList<String>()
        if (fullPaths == null) return result
        for (p in fullPaths) {
            if (File(p).isFile) result.add(p)
        }
        return result
    }

    override fun listDirMatching(dirPath: String?, regexPatterns: MutableList<String>?): MutableList<String> {
        val result = ArrayList<String>()
        if (dirPath.isNullOrBlank() || regexPatterns.isNullOrEmpty()) return result
        val dir = File(dirPath)
        val names = dir.list() ?: return result
        val compiled = regexPatterns.mapNotNull { runCatching { Regex(it) }.getOrNull() }
        for (name in names) {
            if (name.endsWith(".bnk") && compiled.any { it.containsMatchIn(name) }) {
                result.add(name)
            }
        }
        return result
    }

    override fun copyFromRemote(remoteFullPath: String?, dstFd: ParcelFileDescriptor?): Boolean {
        if (remoteFullPath.isNullOrBlank() || dstFd == null) return false
        return try {
            val src = File(remoteFullPath)
            if (!src.isFile) {
                dstFd.close()
                return false
            }
            dstFd.use { pfd ->
                FileInputStream(src).use { input ->
                    FileOutputStream(pfd.fileDescriptor).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                        }
                        output.flush()
                    }
                }
            }
            true
        } catch (_: Throwable) {
            runCatching { dstFd.close() }
            false
        }
    }

    override fun copyToRemote(srcFd: ParcelFileDescriptor?, remoteFullPath: String?): Boolean {
        if (srcFd == null || remoteFullPath.isNullOrBlank()) return false
        return try {
            val dst = File(remoteFullPath)
            dst.parentFile?.mkdirs()
            srcFd.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(dst).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                        }
                        output.flush()
                    }
                }
            }
            true
        } catch (_: Throwable) {
            runCatching { srcFd.close() }
            false
        }
    }

    override fun deleteFile(remoteFullPath: String?): Boolean {
        if (remoteFullPath.isNullOrBlank()) return false
        val f = File(remoteFullPath)
        return !f.exists() || f.delete()
    }

    override fun forceStopPackage(packageName: String?) {
        if (packageName.isNullOrBlank()) return
        runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("am", "force-stop", packageName))
            proc.waitFor()
        }
    }

    override fun destroy() {
        System.exit(0)
    }
}
