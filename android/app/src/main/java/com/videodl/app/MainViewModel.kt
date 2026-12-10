package com.videodl.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
            withContext(Dispatchers.Main) { apply(v, r) }
        }
    }

    fun retryParse() { item?.let { parse(it.url) } }

    private fun apply(v: VideoItem, r0: JSONObject) {
        // 一個連結裡有好幾部影片：只取第一部
        val r = r0.optJSONArray("videos")?.optJSONObject(0) ?: r0
        when {
            r.has("error") -> { v.error = r.getString("error"); v.state = "error" }
            r.has("playlist") || !r.has("options") -> {
                v.error = "這是一個播放清單，請打開其中一部影片，再按「分享」→「複製連結」"
                v.state = "error"
            }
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
                selected = defaultOption(v.options)
                v.state = "ok"
            }
        }
    }

    /** 預設選 1080P 以下最清楚的影片（太大的檔案長輩手機放不下，也比較慢） */
    private fun defaultOption(opts: List<QualityOpt>): Int {
        val videos = opts.withIndex().filter { it.value.kind == "video" }
        return videos.firstOrNull { it.value.res in 1..1080 }?.index ?: videos.firstOrNull()?.index ?: 0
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
