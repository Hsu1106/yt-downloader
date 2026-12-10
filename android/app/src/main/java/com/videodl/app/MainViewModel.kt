package com.videodl.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** GitHub 上查到的新版本 */
data class AppRelease(val version: String, val download: String, val page: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    var ready by mutableStateOf(false)
        private set
    var item by mutableStateOf<VideoItem?>(null)
        private set
    var selected by mutableIntStateOf(0)
    var message by mutableStateOf("")
        private set
    /** 每次提示 +1（同一句話連續出現也能再跳一次） */
    var toastSeq by mutableIntStateOf(0)
        private set
    var update by mutableStateOf<AppRelease?>(null)
        private set

    val appVersion: String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull() ?: ""

    init {
        DownloadRepo.attach(app)
        DownloadRepo.onMessage = { toast(it) }
        viewModelScope.launch(Dispatchers.IO) {
            PyBridge.init(getApplication())      // 第一次開啟要解壓 Python 執行環境，比較慢
            withContext(Dispatchers.Main) { ready = true }
            delay(3000)                           // 不和啟動時的其他事情搶網路
            checkApp()
        }
    }

    override fun onCleared() {
        DownloadRepo.onMessage = null
        super.onCleared()
    }

    fun toast(text: String) { message = text; toastSeq++ }

    private suspend fun awaitReady() { while (!ready) delay(100) }

    /** 從貼上 / 分享過來的文字裡找出連結並解析（只看第一個） */
    fun submit(text: String) {
        if (text.isBlank()) { toast("剪貼簿是空的，請先在 YouTube 按「分享」→「複製連結」"); return }
        viewModelScope.launch(Dispatchers.IO) {
            awaitReady()
            val urls = runCatching { PyBridge.extractUrls(text) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (urls.isEmpty()) toast("沒有找到影片連結，請先在 YouTube 按「分享」→「複製連結」")
                else parse(urls[0])
            }
        }
    }

    fun parse(url: String) {
        val v = VideoItem(url)
        item = v
        selected = 0
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { PyBridge.parse(url) }
                .getOrElse { e -> JSONObject().put("error", e.message ?: "讀取影片失敗") }
            withContext(Dispatchers.Main) {
                apply(v, r)
                if (v.state == "ok") selected = defaultOption(v.options)
            }
        }
    }

    fun retryParse() { item?.let { parse(it.url) } }

    private fun apply(v: VideoItem, r0: JSONObject) {
        // 一個連結裡有好幾部影片：只取第一部
        val r = r0.optJSONArray("videos")?.optJSONObject(0) ?: r0
        when {
            r.has("error") -> { v.error = r.getString("error"); v.state = "error" }
            r.has("playlist") -> {
                val p = r.getJSONObject("playlist")
                val arr = p.optJSONArray("entries")
                v.title = p.optString("title").ifEmpty { "播放清單" }
                v.entries = List(arr?.length() ?: 0) { i ->
                    val e = arr!!.getJSONObject(i)
                    Entry(e.getString("url"), e.optString("title"), e.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0)
                }
                picked.clear()
                if (v.entries.isEmpty()) { v.error = "播放清單是空的"; v.state = "error" } else v.state = "list"
            }
            !r.has("options") -> { v.error = "讀不到這部影片"; v.state = "error" }
            else -> {
                v.key = r.getString("key")
                v.title = r.optString("title")
                v.uploader = r.optString("uploader")
                v.duration = r.optDouble("duration", 0.0)
                v.thumbnail = r.optString("thumbnail")
                val arr = r.getJSONArray("options")
                v.options = List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    QualityOpt(o.getString("label"), o.getString("tag"), o.getString("kind"), o.optLong("size"), o.optInt("res"))
                }
                v.state = "ok"
            }
        }
    }

    /** 預設選 1080P 以下最清楚的影片（太大的檔案長輩手機放不下，也比較慢） */
    private fun defaultOption(opts: List<QualityOpt>): Int {
        val videos = opts.withIndex().filter { it.value.kind == "video" }
        return videos.firstOrNull { it.value.res in 1..1080 }?.index ?: videos.firstOrNull()?.index ?: 0
    }

    // ------------------------------------------------------------ 播放清單：勾選幾首再下載
    /** 勾選的影片（播放清單裡的位置） */
    val picked = mutableStateListOf<Int>()
    /** 播放清單要下載成：true = 只要聲音（MP3），false = 影片（MP4） */
    var listAsMp3 by mutableStateOf(true)
    var batchStatus by mutableStateOf("")
        private set

    fun togglePick(i: Int) { if (i in picked) picked.remove(i) else picked.add(i) }

    fun pickAll(on: Boolean) {
        picked.clear()
        if (on) item?.entries?.indices?.let { picked.addAll(it) }
    }

    fun downloadPicked() {
        val list = item ?: return
        val chosen = picked.sorted().mapNotNull { list.entries.getOrNull(it) }
        if (chosen.isEmpty()) { toast("請先勾選要下載的影片"); return }
        if (batchStatus.isNotEmpty()) { toast("上一批還在準備中，請稍等"); return }
        val mp3 = listAsMp3
        picked.clear()
        toast("✓ 開始下載 ${chosen.size} 首，可以先去做別的事")
        viewModelScope.launch(Dispatchers.IO) {
            var failed = 0
            chosen.forEachIndexed { i, e ->
                withContext(Dispatchers.Main) { batchStatus = "正在準備第 ${i + 1} / ${chosen.size} 首…" }
                val r = runCatching { PyBridge.parse(e.url) }.getOrElse { JSONObject().put("error", it.message ?: "") }
                val v = VideoItem(e.url)
                withContext(Dispatchers.Main) {
                    apply(v, r)
                    val idx = if (mp3) v.options.indexOfFirst { it.kind == "audio" } else defaultOption(v.options)
                    if (v.state == "ok" && idx >= 0 && idx < v.options.size) DownloadRepo.enqueue(v, idx) else failed++
                }
            }
            withContext(Dispatchers.Main) {
                batchStatus = ""
                if (failed > 0) toast("有 $failed 首讀取失敗（可能是私人或已刪除的影片）")
            }
        }
    }

    fun download() {
        val v = item ?: return
        if (v.state != "ok" || v.options.isEmpty()) return
        DownloadRepo.enqueue(v, selected.coerceIn(0, v.options.size - 1))
        toast("✓ 開始下載了，可以先去做別的事，下載好會通知您")
    }

    fun clearItem() { item = null }

    private suspend fun checkApp() {
        val r = runCatching { PyBridge.appCheck(appVersion) }.getOrNull() ?: return
        val v = r.optString("version")
        if (!r.optBoolean("ok") || v.isEmpty()) return
        withContext(Dispatchers.Main) {
            update = AppRelease(v, r.optString("download"), r.optString("page"))
        }
    }
}
