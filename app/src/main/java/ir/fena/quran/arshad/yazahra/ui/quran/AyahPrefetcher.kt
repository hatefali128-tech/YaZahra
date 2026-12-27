package ir.fena.quran.arshad.yazahra.ui.quran

import ir.fena.quran.arshad.yazahra.allSurahs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** همیشه آیه جاری و ۱۰ آیه بعد را با چند دانلود همزمان آماده نگه می‌دارد. */
class AyahPrefetcher(
    private val filesDir: File,
    scope: CoroutineScope,
    private val ahead: Int = 10,
    parallel: Int = 4
) {
    private data class Ayah(val qari: String, val surah: Int, val ayah: Int)

    @Volatile private var window: List<Ayah> = emptyList()
    private val version = MutableStateFlow(0L)
    private val inFlight = ConcurrentHashMap.newKeySet<Ayah>()
    private val failedAt = ConcurrentHashMap<Ayah, Long>()
    private val job = SupervisorJob(scope.coroutineContext[Job])

    init {
        repeat(parallel) {
            CoroutineScope(job + Dispatchers.IO).launch { worker() }
        }
    }

    /** با شروع هر آیه (و تغییر قاری) صدا زده شود. */
    fun setPosition(qari: String, surah: Int, ayah: Int) {
        var s = surah
        var a = ayah
        val list = ArrayList<Ayah>(ahead + 1)
        while (list.size <= ahead) {
            val count = allSurahs.getOrNull(s - 1)?.ayahCount ?: break
            if (a > count) { s++; a = 1; continue }
            list += Ayah(qari, s, a++)
        }
        // بسم‌الله هم همیشه آماده باشد
        val bismillah = Ayah(qari, 1, 1)
        if (bismillah !in list) list.add(minOf(1, list.size), bismillah)
        window = list
        version.update { it + 1 }
    }

    fun isReady(qari: String, surah: Int, ayah: Int) = fileOf(Ayah(qari, surah, ayah)).isReady()

    /** بعد از setPosition: منتظر فایل می‌ماند. null یعنی دانلود نشد. */
    suspend fun await(qari: String, surah: Int, ayah: Int, timeoutMs: Long = 30_000): File? {
        val file = fileOf(Ayah(qari, surah, ayah))
        return withTimeoutOrNull(timeoutMs) {
            while (!file.isReady()) delay(100)
            file
        }
    }

    fun close() = job.cancel()

    private fun File.isReady() = isFile && length() > 0

    private fun name(x: Ayah) =
        x.surah.toString().padStart(3, '0') to
            (x.surah.toString().padStart(3, '0') + x.ayah.toString().padStart(3, '0') + ".mp3")

    private fun fileOf(x: Ayah): File {
        val (dir, file) = name(x)
        return File(filesDir, "audio/${x.qari}/$dir/$file")
    }

    private suspend fun worker() {
        while (currentCoroutineContext().isActive) {
            val seen = version.value
            val now = System.currentTimeMillis()
            // اولویت با نزدیک‌ترین آیه
            val next = window.firstOrNull {
                !fileOf(it).isReady() &&
                    now - (failedAt[it] ?: 0L) > 3_000 &&
                    inFlight.add(it)
            }
            if (next == null) {
                // بررسی دوره‌ای هر ۱۰ ثانیه، یا فوری با تغییر آیه
                val wait = if (failedAt.isEmpty()) 10_000L else 3_000L
                withTimeoutOrNull(wait) { version.first { it != seen } }
                continue
            }
            try {
                download(next)
                failedAt.remove(next)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (next in window) failedAt[next] = System.currentTimeMillis()
            } finally {
                inFlight.remove(next)
            }
        }
    }

    private suspend fun download(x: Ayah) {
        val target = fileOf(x)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        val (dir, file) = name(x)
        var error: Exception = IOException("download failed")
        for (scheme in listOf("https", "http")) {
            var c: HttpURLConnection? = null
            try {
                c = URL("$scheme://quran.1fe.ir/${x.qari}/$dir/$file").openConnection() as HttpURLConnection
                c.connectTimeout = 7_000
                c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "YaZahraApp")
                c.setRequestProperty("Accept-Encoding", "identity")
                if (c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${c.responseCode}")
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            // پرش کاربر: دانلود بی‌مصرف رها شود
                            if (x !in window) throw IOException("stale")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                val expected = c.contentLength.toLong()
                if (part.length() == 0L || (expected > 0 && part.length() != expected)) throw IOException("incomplete")
                // فقط فایل کامل نام نهایی می‌گیرد
                if (!part.renameTo(target)) throw IOException("rename failed")
                return
            } catch (e: CancellationException) {
                part.delete()
                throw e
            } catch (e: Exception) {
                part.delete()
                error = e
                if (x !in window) break
            } finally {
                c?.disconnect()
            }
        }
        throw error
    }
}
