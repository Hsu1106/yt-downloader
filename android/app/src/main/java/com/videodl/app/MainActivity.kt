package com.videodl.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

private val Red = Color(0xFFC62828)
private val Green = Color(0xFF2E7D32)
private val Gray = Color(0xFF616161)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Notifier.ensureChannels(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        if (savedInstanceState == null) handleShare(intent)
        setContent { ElderTheme { Screen(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** 在 YouTube 按「分享」選了本 App：直接開始讀取 */
    private fun handleShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.submit(it) }
        }
    }
}

@Composable
private fun ElderTheme(content: @Composable () -> Unit) {
    val b = Typography()
    val big = Typography(
        headlineLarge = b.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold),
        titleLarge = b.titleLarge.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
        titleMedium = b.titleMedium.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = b.bodyLarge.copy(fontSize = 21.sp, lineHeight = 30.sp),
        bodyMedium = b.bodyMedium.copy(fontSize = 19.sp, lineHeight = 27.sp),
        labelLarge = b.labelLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    )
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Red, onPrimary = Color.White, background = Color(0xFFFAFAF7),
            surface = Color.White),
        typography = big,
        content = content,
    )
}

private fun clipboardText(ctx: Context): String = runCatching {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
}.getOrNull() ?: ""

private fun openUri(ctx: Context, uri: Uri, mime: String) {
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openWeb(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun fmtDuration(sec: Double): String {
    val s = sec.toLong()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun BigButton(text: String, modifier: Modifier = Modifier, color: Color = Red, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().height(72.dp),
        shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = color)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Screen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.toastSeq) {
        if (vm.message.isNotEmpty()) snack.showSnackbar(vm.message)
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("影片下載", style = MaterialTheme.typography.headlineLarge)

            vm.update?.let { u ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("有新版本 ${u.version}", style = MaterialTheme.typography.titleMedium)
                        Text("按下面的按鈕下載，下載好後點開安裝就可以了。", style = MaterialTheme.typography.bodyMedium)
                        BigButton("下載新版本", color = Color(0xFFEF6C00)) { openWeb(ctx, u.download.ifEmpty { u.page }) }
                    }
                }
            }

            if (!vm.ready) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("第一次打開要準備一下，請稍等…", style = MaterialTheme.typography.bodyLarge)
                }
            }

            BigButton("📋  貼上連結") { vm.submit(clipboardText(ctx)) }
            Text("在 YouTube 影片下面按「分享」→「複製連結」，再回來按上面的按鈕。\n也可以在「分享」裡直接選「影片下載」。",
                style = MaterialTheme.typography.bodyMedium, color = Gray)

            vm.item?.let { VideoCard(it, vm) }

            val tasks = DownloadRepo.tasks
            if (tasks.isNotEmpty()) {
                Text("下載清單", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
                tasks.forEach { TaskCard(it) }
            }
            Text("版本 ${vm.appVersion}", style = MaterialTheme.typography.bodyMedium, color = Gray,
                modifier = Modifier.padding(top = 24.dp))
        }
    }
}

@Composable
private fun VideoCard(item: VideoItem, vm: MainViewModel) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (item.state) {
                "parsing" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("正在讀取影片資料…", style = MaterialTheme.typography.bodyLarge)
                }
                "list" -> PlaylistBody(item, vm)
                "error" -> {
                    Text("讀取失敗", style = MaterialTheme.typography.titleMedium, color = Red)
                    Text(item.error, style = MaterialTheme.typography.bodyMedium)
                    BigButton("再試一次") { vm.retryParse() }
                }
                else -> {
                    if (item.thumbnail.isNotEmpty()) {
                        AsyncImage(model = item.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFEEEEEE)))
                    }
                    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val meta = listOf(item.uploader, if (item.duration > 0) "長度 ${fmtDuration(item.duration)}" else "")
                        .filter { it.isNotEmpty() }.joinToString("  ·  ")
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = Gray)
                    Text("要下載成", style = MaterialTheme.typography.titleMedium)
                    // 只列 MP4 影片各畫質 + 一個「只要聲音（MP3）」
                    val firstAudio = item.options.indexOfFirst { it.kind == "audio" }
                    item.options.forEachIndexed { i, o ->
                        if (o.kind == "audio" && i != firstAudio) return@forEachIndexed
                        if (o.label.contains("WebM", ignoreCase = true)) return@forEachIndexed
                        val name = if (o.kind == "audio") "只要聲音（MP3）" else "影片 MP4 · ${o.tag}"
                        val size = if (o.size > 0 && o.kind != "audio") "（約 ${fmtSize(o.size)}）" else ""
                        Choice(name + size, vm.selected == i) { vm.selected = i }
                    }
                    BigButton("⬇  下載") { vm.download() }
                }
            }
        }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 播放清單：勾選要的幾首，選 MP3 或 MP4，一次下載 */
@Composable
private fun PlaylistBody(item: VideoItem, vm: MainViewModel) {
    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text("播放清單，共 ${item.entries.size} 首。勾選想要的，再按下面的「下載」。",
        style = MaterialTheme.typography.bodyMedium, color = Gray)
    Text("要下載成", style = MaterialTheme.typography.titleMedium)
    Choice("只要聲音（MP3）", vm.listAsMp3) { vm.listAsMp3 = true }
    Choice("影片（MP4）", !vm.listAsMp3) { vm.listAsMp3 = false }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { vm.pickAll(true) }, modifier = Modifier.height(56.dp)) {
            Text("全選", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(onClick = { vm.pickAll(false) }, modifier = Modifier.height(56.dp)) {
            Text("全不選", style = MaterialTheme.typography.labelLarge)
        }
    }
    item.entries.forEachIndexed { i, e ->
        val on = i in vm.picked
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.togglePick(i) }
            .background(if (on) Color(0xFFFFEBEE) else Color.Transparent).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = on, onCheckedChange = { vm.togglePick(i) })
            Column(Modifier.weight(1f)) {
                Text("${i + 1}. ${e.title}", style = MaterialTheme.typography.bodyLarge, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (e.duration > 0) Text(fmtDuration(e.duration), style = MaterialTheme.typography.bodyMedium, color = Gray)
            }
        }
    }
    if (vm.batchStatus.isNotEmpty()) Text(vm.batchStatus, style = MaterialTheme.typography.bodyLarge, color = Red)
    BigButton(if (vm.picked.isEmpty()) "請先勾選" else "⬇  下載選的 ${vm.picked.size} 首") { vm.downloadPicked() }
}

@Composable
private fun TaskCard(task: DownloadTask) {
    val ctx = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(task.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val (label, color) = when (task.status) {
                "queued" -> "排隊中" to Gray
                "running" -> (if (task.total > 0) "下載中 ${(task.progress * 100).toInt()}%" else "下載中") to Red
                "merging" -> "合併聲音和畫面…" to Red
                "converting" -> (if (task.mp3) "轉成 MP3 ${(task.progress * 100).toInt()}%" else "轉換格式…") to Red
                "saving" -> "存到手機裡…" to Red
                "done" -> "✓ 下載好了" to Green
                "cancelled" -> "已取消" to Gray
                else -> "下載失敗" to Red
            }
            Text(label, style = MaterialTheme.typography.titleMedium, color = color)
            if (task.active) {
                LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth().height(10.dp))
            }
            if (task.status == "failed" && task.error.isNotEmpty()) {
                Text(task.error, style = MaterialTheme.typography.bodyMedium, color = Gray)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    task.status == "done" -> task.savedUri?.let { uri ->
                        Button(onClick = { openUri(ctx, uri, task.mime) }, modifier = Modifier.height(60.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                            Text("▶  播放", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    task.status == "failed" || task.status == "cancelled" ->
                        Button(onClick = { DownloadRepo.retry(task) }, modifier = Modifier.height(60.dp)) {
                            Text("重試", style = MaterialTheme.typography.labelLarge)
                        }
                    task.active -> OutlinedButton(onClick = { DownloadRepo.cancel(task) }, modifier = Modifier.height(60.dp)) {
                        Text("取消", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (!task.active) {
                    OutlinedButton(onClick = { DownloadRepo.remove(task) }, modifier = Modifier.height(60.dp)) {
                        Text("移除", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
