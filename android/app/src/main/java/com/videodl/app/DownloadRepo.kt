package com.videodl.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** 一個畫質選項（Python 端解析出來的）。kind：video / audio */
data class QualityOpt(val label: String, val tag: String, val kind: String, val size: Long, val res: Int)

/** 解析出來的一部影片 */
class VideoItem(val url: String) {
    var state by mutableStateOf("parsing")        // parsing / ok / error
    var title by mutableStateOf("")
    var uploader by mutableStateOf("")
    var duration by mutableStateOf(0.0)
    var thumbnail by mutableStateOf("")
    var error by mutableStateOf("")
    var options by mutableStateOf(listOf<QualityOpt>())
    var key = ""
    // 播放清單：state = "list"
    var entries by mutableStateOf(listOf<Entry>())
}

/** 播放清單裡的一部影片 */
data class Entry(val url: String, val title: String, val duration: Double)

class DownloadTask(val id: Long, val item: VideoItem, val optIndex: Int) {
    val tag = item.options[optIndex].tag
    val mp3 = item.options[optIndex].kind == "audio"      // 只要聲音：下載後轉成 MP3
    val title = item.title
    // queued / running / merging / converting / saving / done / failed / cancelled
    var status by mutableStateOf("queued")
    var progress by mutableStateOf(0f)
    var done by mutableStateOf(0L)
    var total by mutableStateOf(item.options[optIndex].size)
    var speed by mutableStateOf(0L)
    var error by mutableStateOf("")
    var savedUri by mutableStateOf<Uri?>(null)
    var mime = "video/mp4"
    var callback: DownloadCallback? = null
    val active get() = status in ACTIVE
    val isCancelled get() = callback?.cancelled == true

    companion object {
        val ACTIVE = setOf("queued", "running", "merging", "converting", "saving")
    }
}

fun fmtSize(n: Long): String = when {
    n >= 1L shl 30 -> String.format(Locale.TAIWAN, "%.2f GB", n / (1L shl 30).toDouble())
    n >= 1L shl 20 -> String.format(Locale.TAIWAN, "%.1f MB", n / (1L shl 20).toDouble())
    n >= 1L shl 10 -> String.format(Locale.TAIWAN, "%.0f KB", n / (1L shl 10).toDouble())
    else -> "$n B"
}

/**
 * 下載佇列：和畫面分開（畫面關掉、切到背景也繼續），由 DownloadService 保持前景執行並在通知列顯示進度。
 * 所有 Compose 狀態只在主執行緒修改。
 */
object DownloadRepo {
    val tasks = mutableStateListOf<DownloadTask>()
    var onMessage: ((String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val ids = AtomicLong(1)
    private lateinit var app: Context

    fun attach(ctx: Context) { app = ctx.applicationContext }

    val activeTasks get() = tasks.filter { it.active }

    fun enqueue(item: VideoItem, index: Int) {
        val task = DownloadTask(ids.getAndIncrement(), item, index)
        tasks.add(0, task)
        start(task)
    }

    fun retry(task: DownloadTask) {
        task.status = "queued"; task.error = ""; task.progress = 0f; task.done = 0
        start(task)
    }

    fun cancel(task: DownloadTask) {
        task.callback?.cancelled = true
        if (task.status == "queued") task.status = "cancelled"
    }

    fun remove(task: DownloadTask) { if (!task.active) tasks.remove(task) }

    private fun start(task: DownloadTask) {
        DownloadService.start(app)
        scope.launch {
            slots.withPermit {
                if (task.status == "cancelled") return@withPermit
                setStatus(task, "running")
                val work = File(app.cacheDir, "dl/${task.id}").apply { mkdirs() }
                val cb = DownloadCallback { d, t, sp, _ ->
                    scope.launch(Dispatchers.Main) {
                        task.done = d; if (t > 0) task.total = t; task.speed = sp
                        task.progress = if (t > 0) (d.toFloat() / t).coerceIn(0f, 1f) else 0f
                    }
                }
                task.callback = cb
                try {
                    val r = PyBridge.download(task.item.key, task.optIndex, work.absolutePath, cb, false)
                    if (r.has("error")) {
                        val cancelled = r.optBoolean("cancelled")
                        setStatus(task, if (cancelled) "cancelled" else "failed", r.getString("error"))
                        if (!cancelled) Notifier.failed(app, task)
                        return@withPermit
                    }
                    val files = r.getJSONArray("files").let { a -> List(a.length()) { File(a.getString(it)) } }
                    val stop = { task.isCancelled }
                    if (stop()) throw CancellationException("已取消")
                    var ext = r.optString("ext", "mp4")
                    var output: File
                    if (task.mp3) {
                        setStatus(task, "converting")
                        output = File(work, "audio.mp3")
                        Mp3Encoder.convert(files[0], output, isCancelled = stop, onProgress = { p ->
                            scope.launch(Dispatchers.Main) { task.progress = p }
                        })
                        ext = "mp3"
                    } else {
                        output = if (files.size == 2) {
                            setStatus(task, "merging")
                            File(work, "merged.mp4").also {
                                Muxer.merge(files[0], files[1], it, false, isCancelled = stop)
                                ext = "mp4"
                            }
                        } else files[0]
                        if (files.size == 1 && Muxer.isMpegTs(output)) {
                            setStatus(task, "converting")
                            val mp4 = File(work, "remux.mp4")
                            try {
                                Muxer.remux(output, mp4, isCancelled = stop)
                                output = mp4
                                ext = "mp4"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                mp4.delete()
                                ext = "ts"
                            }
                        }
                    }
                    if (stop()) throw CancellationException("已取消")
                    setStatus(task, "saving")
                    task.mime = Storage.mimeOf(ext)
                    val name = Storage.safeName(r.getString("title")) + ".$ext"
                    val uri = Storage.saveToDownloads(app, output, name, task.mime, isCancelled = stop)
                    runCatching { PyBridge.historyAdd(task.item.key, r.optInt("index", task.optIndex), uri.toString(), output.length()) }
                    withContext(Dispatchers.Main) {
                        task.savedUri = uri
                        task.progress = 1f
                        task.status = "done"
                        onMessage?.invoke("✓ 下載好了，存在「下載/${Storage.FOLDER}」")
                    }
                    Notifier.done(app, task)
                } catch (e: CancellationException) {
                    setStatus(task, "cancelled", "已取消")
                } catch (e: Exception) {
                    setStatus(task, "failed", e.message ?: e.javaClass.simpleName)
                    Notifier.failed(app, task)
                } finally {
                    work.deleteRecursively()
                }
            }
        }
    }

    private suspend fun setStatus(task: DownloadTask, status: String, error: String = "") =
        withContext(Dispatchers.Main) { task.status = status; task.error = error; if (status != "running") task.speed = 0 }
}
