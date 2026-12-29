package com.mesflit.mlbbskinswap.transport

import java.io.File

object MlbbPaths {
    const val REMOTE_ASSETS = "/sdcard/Android/data/com.mobile.legends/files/dragon2017/assets"
    const val MLBB_PACKAGE = "com.mobile.legends"

    fun remoteFullPath(relPath: String): String =
        "$REMOTE_ASSETS/${relPath.trimStart('/')}"
}

interface PrivilegedTransport {
    val label: String

    suspend fun testConnection(): Result<String>

    suspend fun batchExists(relPaths: List<String>): Set<String>

    suspend fun listAudioMatching(regexPatterns: List<String>): List<String>

    suspend fun pullFile(relPath: String, localDst: File): Boolean

    suspend fun pushFile(localSrc: File, relPath: String)

    suspend fun deleteFile(relPath: String)

    suspend fun forceStopMlbb()

    fun close() {}
}
