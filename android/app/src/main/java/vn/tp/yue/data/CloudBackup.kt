package vn.tp.yue.data

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup on Yue Hub. The phone makes a random 128-bit sync key; the storage id and
 * the AES-256-GCM key are both derived from it, so the worker only ever holds ciphertext under an
 * id it cannot link to anyone, and a lost key means a lost backup.
 *
 * Envelope: "YUEC1" + 12-byte nonce + AES-GCM(gzip(backup JSON)), the magic bound as AAD.
 */
object CloudBackup {
    enum class Result { OK, NO_KEY, NOT_FOUND, BAD_KEY, TOO_SOON, TOO_LARGE, NETWORK }

    private val MAGIC = "YUEC1".toByteArray(Charsets.US_ASCII)
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val KEY_CHARS = 26 // 128 bits in base32
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val AUTO_INTERVAL_MS = 24L * 60L * 60L * 1000L

    // ---- Sync key ----------------------------------------------------------

    fun newKey(): String {
        val raw = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in raw) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    /** The key as typed or pasted: spaces, dashes and case do not matter. Null when it is not a key. */
    fun normalizeKey(input: String): String? {
        val k = input.uppercase().filter { it.isLetterOrDigit() }
        if (k.length != KEY_CHARS || k.any { it !in ALPHABET }) return null
        return k
    }

    /** Shown in groups of five: ABCDE-FGHIJ-KLMNO-PQRST-UVWXY-Z. */
    fun formatKey(key: String): String = key.chunked(5).joinToString("-")

    fun currentKey(ctx: Context): String? =
        normalizeKey(YuePrefsClient.getString(ctx, YuePrefsClient.KEY_CLOUD_SYNC_KEY, ""))

    fun ensureKey(ctx: Context): String =
        currentKey(ctx) ?: newKey().also { YuePrefsClient.putString(ctx, YuePrefsClient.KEY_CLOUD_SYNC_KEY, it) }

    private fun derive(label: String, key: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("$label:$key".toByteArray(Charsets.UTF_8))

    private fun storageId(key: String): String =
        derive("yue-sync-id-v1", key).joinToString("") { "%02x".format(it) }

    // ---- Envelope ----------------------------------------------------------

    internal fun seal(key: String, plain: ByteArray): ByteArray {
        val zipped = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(plain) } }.toByteArray()
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive("yue-sync-enc-v1", key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(MAGIC)
        return MAGIC + nonce + cipher.doFinal(zipped)
    }

    /** Null when the blob is not ours or the key does not open it. */
    internal fun open(key: String, blob: ByteArray): ByteArray? = runCatching {
        if (blob.size < MAGIC.size + 12 + 16 || !blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        val nonce = blob.copyOfRange(MAGIC.size, MAGIC.size + 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derive("yue-sync-enc-v1", key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(MAGIC)
        val zipped = cipher.doFinal(blob, MAGIC.size + 12, blob.size - MAGIC.size - 12)
        GZIPInputStream(ByteArrayInputStream(zipped)).use { it.readBytes() }
    }.getOrNull()

    // ---- Network -----------------------------------------------------------

    private class Reply(val code: Int, val body: ByteArray)

    private fun request(method: String, key: String, body: ByteArray? = null): Reply? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("${YueHub.BASE_URL}/sync/v1/${storageId(key)}").openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 12_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "YueBrowser/1.0")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setFixedLengthStreamingMode(body.size)
                }
            }
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val out = ByteArrayOutputStream()
            stream?.use { inp ->
                val buf = ByteArray(16_384)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES + 64) return null
                }
            }
            Reply(code, out.toByteArray())
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** Encrypts this phone's backup and replaces the copy on Yue Hub. Blocking: call off the main thread. */
    fun upload(ctx: Context): Result {
        val key = currentKey(ctx) ?: return Result.NO_KEY
        val plain = YueBackupManager.buildBackupRoot(ctx).toString().toByteArray(Charsets.UTF_8)
        val blob = seal(key, plain)
        if (blob.size > MAX_BYTES) return Result.TOO_LARGE
        val reply = request("PUT", key, blob) ?: return Result.NETWORK
        return when (reply.code) {
            200 -> {
                YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_CLOUD_SYNC_LAST_MS, System.currentTimeMillis())
                Result.OK
            }
            429 -> Result.TOO_SOON
            413 -> Result.TOO_LARGE
            else -> Result.NETWORK
        }
    }

    /**
     * Fetches the backup saved under [key] and merges it into this phone. On success the key
     * becomes this phone's key, so later backups go to the same place.
     */
    suspend fun restore(ctx: Context, key: String): Pair<Result, Int> {
        val reply = request("GET", key) ?: return Result.NETWORK to 0
        if (reply.code == 404) return Result.NOT_FOUND to 0
        if (reply.code != 200) return Result.NETWORK to 0
        val plain = open(key, reply.body) ?: return Result.BAD_KEY to 0
        val (ok, count) = YueBackupManager.applyBackupJson(ctx, plain.toString(Charsets.UTF_8))
        if (!ok) return Result.BAD_KEY to 0
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_CLOUD_SYNC_KEY, key)
        return Result.OK to count
    }

    /** Removes the copy on Yue Hub. Blocking. */
    fun deleteRemote(ctx: Context): Result {
        val key = currentKey(ctx) ?: return Result.NO_KEY
        val reply = request("DELETE", key) ?: return Result.NETWORK
        return if (reply.code == 200) Result.OK else Result.NETWORK
    }

    fun isEnabled(ctx: Context): Boolean =
        YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_CLOUD_SYNC_ENABLED, false) && currentKey(ctx) != null

    fun lastBackupMs(ctx: Context): Long = YuePrefsClient.getLong(ctx, YuePrefsClient.KEY_CLOUD_SYNC_LAST_MS, 0L)

    /** Daily backup, run when Yue goes to the background. */
    fun autoBackupIfDue(ctx: Context) {
        if (!isEnabled(ctx)) return
        if (System.currentTimeMillis() - lastBackupMs(ctx) < AUTO_INTERVAL_MS) return
        val app = ctx.applicationContext
        Thread({ runCatching { upload(app) } }, "YueCloudBackup").apply { isDaemon = true; start() }
    }
}
