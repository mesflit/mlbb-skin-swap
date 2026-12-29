package com.mesflit.mlbbskinswap.transport

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Pure-Kotlin ADB over TCP/Wi-Fi client supporting RSA-2048 authentication,
 * shell execution, and binary ADB sync: (SEND / RECV) transfers.
 */
class AdbWifiTransport(
    private val host: String,
    private val port: Int,
    private val keyDir: File,
) : PrivilegedTransport {

    override val label: String = "ADB Wi-Fi ($host:$port)"

    private val ioMutex = Mutex()
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var maxPayload: Int = 256 * 1024
    private var nextLocalId: Int = 1

    private data class AdbMsg(
        val cmd: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray,
    )

    private fun loadOrGenerateKeyPair(): KeyPair {
        keyDir.mkdirs()
        val privFile = File(keyDir, "adbkey.pkcs8")
        val pubFile = File(keyDir, "adbkey.x509")
        if (privFile.isFile && pubFile.isFile) {
            return runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                KeyPair(pub, priv)
            }.getOrElse { generateAndSaveKeyPair(privFile, pubFile) }
        }
        return generateAndSaveKeyPair(privFile, pubFile)
    }

    private fun generateAndSaveKeyPair(privFile: File, pubFile: File): KeyPair {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        privFile.writeBytes(kp.private.encoded)
        pubFile.writeBytes(kp.public.encoded)
        return kp
    }

    /**
     * Signs an ADB 20-byte AUTH_TOKEN using RSASSA-PKCS1-v1_5 with SHA-1 DigestInfo prefix
     * (without double-hashing, matching Android adbd's RSA_verify expectation).
     */
    private fun signAdbToken(token: ByteArray, kp: KeyPair): ByteArray {
        val sha1Prefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )
        val digestInfo = ByteArray(sha1Prefix.size + token.size)
        System.arraycopy(sha1Prefix, 0, digestInfo, 0, sha1Prefix.size)
        System.arraycopy(token, 0, digestInfo, sha1Prefix.size, token.size)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, kp.private)
        return cipher.doFinal(digestInfo)
    }

    /**
     * Encodes an RSA-2048 public key into Android's RSAPublicKey struct (524 bytes) + Base64 + identifier.
     */
    private fun encodeAndroidAdbPubKey(pub: RSAPublicKey): ByteArray {
        val nWords = 64
        val mod = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val r = BigInteger.ONE.shiftLeft(nWords * 32)
        val rr = r.multiply(r).mod(mod)
        val n0inv = r32.subtract(mod.modInverse(r32)).mod(r32)

        val buf = ByteBuffer.allocate(4 + 4 + nWords * 4 + nWords * 4 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(nWords)
        buf.putInt(n0inv.toInt())

        var tmpN = mod
        for (i in 0 until nWords) {
            buf.putInt(tmpN.and(BigInteger.valueOf(0xFFFFFFFFL)).toInt())
            tmpN = tmpN.shiftRight(32)
        }
        var tmpRR = rr
        for (i in 0 until nWords) {
            buf.putInt(tmpRR.and(BigInteger.valueOf(0xFFFFFFFFL)).toInt())
            tmpRR = tmpRR.shiftRight(32)
        }
        buf.putInt(pub.publicExponent.toInt())

        val b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        return "$b64 mlbb-skin-swap@android\u0000".toByteArray(Charsets.US_ASCII)
    }

    private fun writeMsg(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray = EMPTY_BYTES) {
        val out = output ?: throw IllegalStateException("ADB bağlantısı açık değil")
        var sum = 0
        for (b in payload) sum += (b.toInt() and 0xFF)
        val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putInt(cmd)
        hdr.putInt(arg0)
        hdr.putInt(arg1)
        hdr.putInt(payload.size)
        hdr.putInt(sum)
        hdr.putInt(cmd xor -1)
        out.write(hdr.array())
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }

    private fun readMsg(): AdbMsg {
        val inp = input ?: throw IllegalStateException("ADB bağlantısı açık değil")
        val hdrBytes = ByteArray(24)
        inp.readFully(hdrBytes)
        val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = hdr.int
        val arg0 = hdr.int
        val arg1 = hdr.int
        val len = hdr.int
        hdr.int // checksum
        hdr.int // magic
        val payload = if (len > 0) ByteArray(len).also { inp.readFully(it) } else EMPTY_BYTES
        return AdbMsg(cmd, arg0, arg1, payload)
    }

    private fun ensureConnectedLocked() {
        val s = socket
        if (s != null && s.isConnected && !s.isClosed) return
        closeLocked()

        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 8_000)
        sock.soTimeout = 45_000
        sock.tcpNoDelay = true
        socket = sock
        input = DataInputStream(BufferedInputStream(sock.getInputStream(), 65536))
        output = sock.getOutputStream()

        val kp = loadOrGenerateKeyPair()
        writeMsg(A_CNXN, 0x01000000, 256 * 1024, "host::\u0000".toByteArray(Charsets.US_ASCII))

        var sentSig = false
        var sentPub = false
        while (true) {
            val msg = readMsg()
            when (msg.cmd) {
                A_CNXN -> {
                    maxPayload = minOf(maxOf(4096, msg.arg1), 256 * 1024)
                    return
                }
                A_AUTH -> {
                    if (msg.arg0 == AUTH_TOKEN) {
                        if (!sentSig) {
                            sentSig = true
                            writeMsg(A_AUTH, AUTH_SIGNATURE, 0, signAdbToken(msg.payload, kp))
                        } else if (!sentPub) {
                            sentPub = true
                            writeMsg(A_AUTH, AUTH_RSAPUBLICKEY, 0, encodeAndroidAdbPubKey(kp.public as RSAPublicKey))
                        } else {
                            closeLocked()
                            throw IllegalStateException("ADB authorization rejected. Accept the debugging prompt on your phone.")
                        }
                    }
                }
                else -> {
                    closeLocked()
                    throw IllegalStateException("Beklenmeyen ADB yanıtı: 0x${msg.cmd.toString(16)}")
                }
            }
        }
    }

    private fun closeLocked() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
    }

    private fun openStreamLocked(destination: String): Pair<Int, Int> {
        ensureConnectedLocked()
        val localId = nextLocalId++
        writeMsg(A_OPEN, localId, 0, "$destination\u0000".toByteArray(Charsets.UTF_8))
        while (true) {
            val msg = readMsg()
            if (msg.cmd == A_OKAY && msg.arg1 == localId) {
                return localId to msg.arg0
            }
            if (msg.cmd == A_CLSE && msg.arg1 == localId) {
                throw IllegalStateException("ADB akışı reddedildi: $destination")
            }
        }
    }

    private fun execShellLocked(command: String): String {
        val (localId, remoteId) = openStreamLocked("shell:$command")
        val out = ByteArrayOutputStream()
        while (true) {
            val msg = readMsg()
            if (msg.arg1 != localId) continue
            when (msg.cmd) {
                A_WRTE -> {
                    if (msg.payload.isNotEmpty()) out.write(msg.payload)
                    writeMsg(A_OKAY, localId, remoteId)
                }
                A_CLSE -> {
                    writeMsg(A_CLSE, localId, remoteId)
                    break
                }
            }
        }
        return out.toString("UTF-8")
    }

    private fun writeStreamDataLocked(localId: Int, remoteId: Int, data: ByteArray, offset: Int = 0, len: Int = data.size) {
        var pos = offset
        val end = offset + len
        while (pos < end) {
            val chunk = minOf(maxPayload, end - pos)
            val slice = if (pos == 0 && chunk == data.size) data else data.copyOfRange(pos, pos + chunk)
            writeMsg(A_WRTE, localId, remoteId, slice)
            while (true) {
                val resp = readMsg()
                if (resp.arg1 != localId) continue
                if (resp.cmd == A_OKAY) break
                if (resp.cmd == A_CLSE) throw IllegalStateException("ADB sync akışı beklenmedik şekilde kapandı")
            }
            pos += chunk
        }
    }

    private class SyncStreamReader(
        private val localId: Int,
        private val remoteId: Int,
        private val readMessage: () -> AdbMsg,
        private val sendOkay: (Int, Int) -> Unit,
    ) {
        private var buf = EMPTY_BYTES
        private var pos = 0
        var closed = false

        fun readFully(dst: ByteArray, off: Int = 0, len: Int = dst.size) {
            var written = 0
            while (written < len) {
                if (pos >= buf.size) {
                    fill()
                }
                val avail = buf.size - pos
                val take = minOf(avail, len - written)
                System.arraycopy(buf, pos, dst, off + written, take)
                pos += take
                written += take
            }
        }

        private fun fill() {
            while (true) {
                val msg = readMessage()
                if (msg.arg1 != localId) continue
                when (msg.cmd) {
                    A_WRTE -> {
                        sendOkay(localId, remoteId)
                        if (msg.payload.isNotEmpty()) {
                            buf = msg.payload
                            pos = 0
                            return
                        }
                    }
                    A_CLSE -> {
                        closed = true
                        throw IllegalStateException("ADB akışı erken kapandı")
                    }
                }
            }
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            runCatching {
                ensureConnectedLocked()
                val idOut = execShellLocked("id").trim()
                val chk = execShellLocked("[ -f '${MlbbPaths.remoteFullPath("Document/android/Document.unity3d")}' ] && echo OK || echo NO").trim()
                val brief = idOut.substringBefore(' ').ifBlank { "connected" }
                if (chk.contains("OK")) {
                    "ADB Wi-Fi active ($brief), MLBB files accessible"
                } else {
                    "ADB Wi-Fi active ($brief), MLBB data folder not found"
                }
            }.onFailure {
                closeLocked()
            }
        }
    }

    override suspend fun batchExists(relPaths: List<String>): Set<String> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val found = HashSet<String>()
            val base = MlbbPaths.REMOTE_ASSETS
            for (chunk in relPaths.distinct().chunked(75)) {
                val sb = StringBuilder("b=\"$base\";")
                for (rel in chunk) {
                    val safe = rel.replace("'", "'\\''")
                    sb.append("[ -f \"\$b/$safe\" ] && echo '$safe';")
                }
                val out = execShellLocked(sb.toString())
                for (line in out.lineSequence()) {
                    val s = line.trim()
                    if (s.isNotEmpty()) found.add(s)
                }
            }
            found
        }
    }

    override suspend fun listAudioMatching(regexPatterns: List<String>): List<String> = withContext(Dispatchers.IO) {
        if (regexPatterns.isEmpty()) return@withContext emptyList()
        ioMutex.withLock {
            val rx = regexPatterns.joinToString("|").replace("'", "'\\''")
            val dir = MlbbPaths.remoteFullPath("Audio/android")
            val out = execShellLocked("ls '$dir' 2>/dev/null | grep -E '$rx' || true")
            out.lineSequence()
                .map { it.trim() }
                .filter { it.endsWith(".bnk") }
                .map { "Audio/android/$it" }
                .toList()
        }
    }

    override suspend fun pullFile(relPath: String, localDst: File): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            localDst.parentFile?.mkdirs()
            val remotePath = MlbbPaths.remoteFullPath(relPath)
            val (localId, remoteId) = openStreamLocked("sync:")
            try {
                val pathBytes = remotePath.toByteArray(Charsets.UTF_8)
                val req = ByteBuffer.allocate(8 + pathBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                req.put("RECV".toByteArray(Charsets.US_ASCII))
                req.putInt(pathBytes.size)
                req.put(pathBytes)
                writeStreamDataLocked(localId, remoteId, req.array())

                val reader = SyncStreamReader(
                    localId = localId,
                    remoteId = remoteId,
                    readMessage = { readMsg() },
                    sendOkay = { l, r -> writeMsg(A_OKAY, l, r) },
                )
                val tagBuf = ByteArray(8)
                var ok = false
                FileOutputStream(localDst).use { fos ->
                    val chunkBuf = ByteArray(65536)
                    while (true) {
                        reader.readFully(tagBuf)
                        val tag = String(tagBuf, 0, 4, Charsets.US_ASCII)
                        val sz = ByteBuffer.wrap(tagBuf, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        when (tag) {
                            "DATA" -> {
                                var rem = sz
                                while (rem > 0) {
                                    val toRead = minOf(rem, chunkBuf.size)
                                    reader.readFully(chunkBuf, 0, toRead)
                                    fos.write(chunkBuf, 0, toRead)
                                    rem -= toRead
                                }
                            }
                            "DONE" -> {
                                ok = true
                                break
                            }
                            "FAIL" -> {
                                if (sz > 0) {
                                    val err = ByteArray(sz)
                                    reader.readFully(err)
                                }
                                ok = false
                                break
                            }
                            else -> {
                                ok = false
                                break
                            }
                        }
                    }
                    fos.flush()
                }
                runCatching { writeMsg(A_CLSE, localId, remoteId) }
                if (!ok) localDst.delete()
                ok && localDst.isFile && localDst.length() > 0L
            } catch (_: Throwable) {
                localDst.delete()
                closeLocked()
                false
            }
        }
    }

    override suspend fun pushFile(localSrc: File, relPath: String) = withContext(Dispatchers.IO) {
        require(localSrc.isFile) { "Gönderilecek yerel dosya bulunamadı: ${localSrc.name}" }
        ioMutex.withLock {
            val remotePath = MlbbPaths.remoteFullPath(relPath)
            val remoteDir = remotePath.substringBeforeLast('/')
            execShellLocked("mkdir -p '${remoteDir.replace("'", "'\\''")}'")

            val (localId, remoteId) = openStreamLocked("sync:")
            try {
                val spec = "$remotePath,33188".toByteArray(Charsets.UTF_8)
                val req = ByteBuffer.allocate(8 + spec.size).order(ByteOrder.LITTLE_ENDIAN)
                req.put("SEND".toByteArray(Charsets.US_ASCII))
                req.putInt(spec.size)
                req.put(spec)
                writeStreamDataLocked(localId, remoteId, req.array())

                val readBuf = ByteArray(32 * 1024)
                val packet = ByteArray(8 + readBuf.size)
                packet[0] = 'D'.code.toByte()
                packet[1] = 'A'.code.toByte()
                packet[2] = 'T'.code.toByte()
                packet[3] = 'A'.code.toByte()

                FileInputStream(localSrc).use { fis ->
                    while (true) {
                        val n = fis.read(readBuf)
                        if (n <= 0) break
                        packet[4] = n.toByte()
                        packet[5] = (n ushr 8).toByte()
                        packet[6] = (n ushr 16).toByte()
                        packet[7] = (n ushr 24).toByte()
                        System.arraycopy(readBuf, 0, packet, 8, n)
                        writeStreamDataLocked(localId, remoteId, packet, 0, 8 + n)
                    }
                }

                val mtime = (System.currentTimeMillis() / 1000L).toInt()
                val done = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                done.put("DONE".toByteArray(Charsets.US_ASCII))
                done.putInt(mtime)
                writeStreamDataLocked(localId, remoteId, done.array())

                val reader = SyncStreamReader(
                    localId = localId,
                    remoteId = remoteId,
                    readMessage = { readMsg() },
                    sendOkay = { l, r -> writeMsg(A_OKAY, l, r) },
                )
                val statusBuf = ByteArray(8)
                reader.readFully(statusBuf)
                val status = String(statusBuf, 0, 4, Charsets.US_ASCII)
                val errLen = ByteBuffer.wrap(statusBuf, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (status != "OKAY") {
                    val errMsg = if (errLen > 0) {
                        ByteArray(errLen).also { reader.readFully(it) }.toString(Charsets.UTF_8)
                    } else {
                        status
                    }
                    throw IllegalStateException("ADB SEND başarısız ($relPath): $errMsg")
                }
                runCatching { writeMsg(A_CLSE, localId, remoteId) }
                Unit
            } catch (t: Throwable) {
                closeLocked()
                throw t
            }
        }
    }

    override suspend fun deleteFile(relPath: String) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val safe = MlbbPaths.remoteFullPath(relPath).replace("'", "'\\''")
            execShellLocked("rm -f '$safe'")
            Unit
        }
    }

    override suspend fun forceStopMlbb() = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            runCatching { execShellLocked("am force-stop ${MlbbPaths.MLBB_PACKAGE}") }
            Unit
        }
    }

    override fun close() {
        closeLocked()
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private const val A_CNXN = 0x4E584E43
        private const val A_AUTH = 0x48545541
        private const val A_OPEN = 0x4E45504F
        private const val A_OKAY = 0x59414B4F
        private const val A_CLSE = 0x45534C43
        private const val A_WRTE = 0x45545257

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3
    }
}
