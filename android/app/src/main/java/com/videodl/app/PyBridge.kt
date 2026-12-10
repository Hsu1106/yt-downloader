package com.videodl.app

import android.content.Context
import com.chaquo.python.Python
import org.json.JSONArray
import org.json.JSONObject

/** 呼叫 Python 端（android_bridge.py → 共用電腦版的解析核心 yt-dlp）。長輩版只留下解析、下載和檢查更新。 */
object PyBridge {
    private val module by lazy { Python.getInstance().getModule("android_bridge") }
    @Volatile private var initialized = false

    fun init(ctx: Context) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                module.callAttr("init", ctx.filesDir.absolutePath, ctx.cacheDir.absolutePath, SecureStore)
                JsEngine.attach(ctx)
                MediaCaps.attach(ctx)
                module.callAttr("set_media_caps", MediaCaps)    // 這支手機能合併 / 播放哪些編碼（YouTube 2K、4K）
                module.callAttr("set_js_engine", JsEngine)      // YouTube 的 JS 驗證交給系統 V8
                initialized = true
            }
        }
    }

    fun parse(url: String): JSONObject = JSONObject(module.callAttr("parse", url, false).toString())

    fun download(key: String, index: Int, outDir: String, cb: DownloadCallback, wantSubs: Boolean): JSONObject =
        JSONObject(module.callAttr("download", key, index, outDir, cb, wantSubs).toString())

    fun historyAdd(key: String, index: Int, uri: String, size: Long) {
        module.callAttr("history_add", key, index, uri, size, "")
    }

    /** GitHub（Hsu1106/yt-downloader）上有沒有比 current 新的版本 */
    fun appCheck(current: String): JSONObject = JSONObject(module.callAttr("app_check", current).toString())

    fun extractUrls(text: String): List<String> {
        val arr = JSONArray(module.callAttr("extract_urls", text).toString())
        return List(arr.length()) { arr.getString(it) }
    }
}

/** Python 下載時回呼：回報進度、詢問是否取消（方法名要和 Python 端一致）。 */
@Suppress("FunctionName")
class DownloadCallback(private val onProgress: (Long, Long, Long, String) -> Unit) {
    @Volatile var cancelled = false

    fun on_progress(done: Long, total: Long, speed: Long, stage: String) = onProgress(done, total, speed, stage)

    fun is_cancelled(): Boolean = cancelled
}
