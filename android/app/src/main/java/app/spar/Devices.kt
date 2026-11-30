package app.spar

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun DeviceSheet(store: LedgerStore, close: () -> Unit) {
    val c = Ledger.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = store.state
    var endpoint by remember { mutableStateOf(state.session?.endpoint.orEmpty()) }
    var codeText by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var updateStatus by remember { mutableStateOf<UpdateStatus>(UpdateStatus.Idle) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(lifecycleOwner, updateStatus) {
        val observer = LifecycleEventObserver { _, event ->
            val current = updateStatus
            if (event == Lifecycle.Event.ON_RESUME && current is UpdateStatus.ReadyToInstall && current.needsPermission) {
                if (context.packageManager.canRequestPackageInstalls()) {
                    updateStatus = current.copy(needsPermission = false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun checkForUpdate() {
        if (updateStatus is UpdateStatus.Checking || updateStatus is UpdateStatus.Downloading) return
        scope.launch {
            updateStatus = UpdateStatus.Checking
            updateStatus = SparUpdater.checkLatest()
        }
    }
    fun startDownload(release: ReleaseInfo) {
        if (release.apkUrl == null) {
            SparUpdater.openReleasePage(context, release.pageUrl)
            return
        }
        downloadJob?.cancel()
        downloadJob = scope.launch {
            updateStatus = UpdateStatus.Downloading(release, 0f)
            try {
                val apkFile = SparUpdater.downloadApk(context, release) { progress ->
                    updateStatus = UpdateStatus.Downloading(release, progress)
                }
                val launched = SparUpdater.installApk(context, apkFile)
                updateStatus = UpdateStatus.ReadyToInstall(release, apkFile.absolutePath, needsPermission = !launched)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                updateStatus = UpdateStatus.Failed(error.message ?: "下载安装包失败，请重试")
            }
        }
    }
    fun request(action: suspend () -> Unit) {
        scope.launch {
            problem = null
            try { action() } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { problem = error.message ?: "连接暂时失败" }
        }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { request { store.join(it) } }
    }
    val pair = state.pairing
    LaunchedEffect(pair?.invite?.invite) {
        if (pair != null) while (true) {
            try { store.pollPair() } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { problem = error.message ?: "连接暂时失败" }
            delay(1_800)
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 690.dp).verticalScroll(rememberScrollState())) {
        SheetHeader("设备与同步", close, cancel = "关闭", action = if (state.session != null) "同步" else null, submit = { request { store.sync() } })
        Column(Modifier.padding(horizontal = Space.page).padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = when {
                    store.syncError != null -> c.seal
                    store.status == "两端已同步" -> c.accent
                    else -> c.faint
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Text(store.status, Modifier.padding(start = Space.s), style = LedgerType.callout, color = c.ink)
            }
            if (pair != null) {
                val remote = store.pairStatus
                val host = pair.invite.owner == state.device
                if (host && remote?.guest == null) {
                    val text = remember(pair.invite) { pair.invite.text() }
                    val qr = remember(text) { qrImage(text) }
                    LedgerCard(Modifier.fillMaxWidth()) {
                        SectionLabel("邀请另一台设备")
                        Text("用另一台设备扫描，邀请有效期 5 分钟。", style = LedgerType.caption, color = c.muted)
                        // 二维码始终放在白底卡片上，保证深色模式下也能被识别。
                        Box(Modifier.align(Alignment.CenterHorizontally).clip(Radius.Card).background(Color.White).padding(Space.m)) {
                            Image(qr.asImageBitmap(), "设备邀请二维码", Modifier.size(184.dp))
                        }
                        FieldPill("复制邀请", {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            val clip = ClipData.newPlainText("账本邀请", text)
                            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                            clipboard.setPrimaryClip(clip)
                        }, Modifier.align(Alignment.CenterHorizontally))
                    }
                }
                store.verificationCode?.let { code ->
                    LedgerCard(Modifier.fillMaxWidth()) {
                        SectionLabel("核对码")
                        val peer = if (host) remote?.guestName.orEmpty() else remote?.ownerName.orEmpty()
                        if (peer.isNotBlank()) Text("正在连接 $peer", style = LedgerType.caption, color = c.muted)
                        Text(code.chunked(3).joinToString(" "), style = LedgerType.title.copy(letterSpacing = .18.em), color = c.ink)
                        Text("两台设备的核对码一致时，分别确认。", style = LedgerType.caption, color = c.muted)
                        val approved = if (host) remote?.ownerOK == true else remote?.guestOK == true
                        InkPill(if (approved) "等另一台确认" else "数字一致，确认", { request { store.approve() } },
                            enabled = !store.busyPairing && !approved)
                    }
                }
                QuietButton("取消配对", { if (!store.busyPairing) request { store.cancelPair() } }, color = c.seal)
            } else if (!state.linked) {
                LedgerCard(Modifier.fillMaxWidth()) {
                    SectionLabel("中继地址")
                    LedgerField(endpoint, { endpoint = it }, "https://…", Modifier.fillMaxWidth(), readOnly = state.session != null)
                    InkPill("生成配对码", { request { store.invite(endpoint) } }, enabled = endpoint.isNotBlank() && !store.busyPairing)
                }
                if (state.session == null) {
                    LedgerCard(Modifier.fillMaxWidth()) {
                        SectionLabel("加入另一台的账本")
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            InkPill("扫码加入", {
                                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("扫描账本邀请"))
                            })
                            FieldPill(if (manual) "收起" else "粘贴邀请", { manual = !manual })
                        }
                        if (manual) {
                            LedgerField(codeText, { codeText = it.take(4096) }, "邀请内容", Modifier.fillMaxWidth(), single = false, minLines = 3)
                            InkPill("加入", { request { store.join(codeText) } }, enabled = codeText.isNotBlank())
                        }
                    }
                }
            } else {
                LedgerCard(Modifier.fillMaxWidth()) {
                    SectionLabel("已连接")
                    Text("两台设备共享同一本加密账本，改动会自动同步。", style = LedgerType.callout, color = c.ink)
                    state.session?.endpoint?.let { Text(it, style = LedgerType.mono, color = c.muted) }
                }
            }
            UpdateCard(
                status = updateStatus,
                onCheck = ::checkForUpdate,
                onDownload = ::startDownload,
                onCancelDownload = {
                    downloadJob?.cancel()
                    downloadJob = null
                    val current = updateStatus
                    updateStatus = if (current is UpdateStatus.Downloading) UpdateStatus.Available(current.release) else UpdateStatus.Idle
                },
                onInstall = { path, release ->
                    val launched = SparUpdater.installApk(context, File(path))
                    updateStatus = UpdateStatus.ReadyToInstall(release, path, needsPermission = !launched)
                },
                onOpenPage = { url -> SparUpdater.openReleasePage(context, url) },
            )
            (problem ?: store.syncError)?.let { ErrorText(it) }
        }
    }
}

@Composable
private fun UpdateCard(
    status: UpdateStatus,
    onCheck: () -> Unit,
    onDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (String, ReleaseInfo) -> Unit,
    onOpenPage: (String) -> Unit,
) {
    val c = Ledger.colors
    LedgerCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("应用更新", Modifier.weight(1f))
            Text("v${BuildConfig.VERSION_NAME}", style = LedgerType.mono, color = c.faint)
        }
        when (status) {
            UpdateStatus.Idle -> {
                Text("直接从 GitHub Releases 检查并拉取最新版本。", style = LedgerType.caption, color = c.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    FieldPill("检查更新", onCheck)
                    QuietButton("发布页", { onOpenPage(SparUpdater.RELEASES_URL) })
                }
            }
            UpdateStatus.Checking -> {
                Text("正在从 GitHub 获取最新版本信息…", style = LedgerType.caption, color = c.muted)
                FieldPill("检查中…", {}, enabled = false)
            }
            is UpdateStatus.UpToDate -> {
                Text("已是最新版本（v${status.latest.version}）", style = LedgerType.callout, color = c.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    FieldPill("重新检查", onCheck)
                    QuietButton("发布页", { onOpenPage(status.latest.pageUrl) })
                }
            }
            UpdateStatus.NoRelease -> {
                Text("GitHub 仓库暂无已发布版本", style = LedgerType.caption, color = c.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    FieldPill("重新检查", onCheck)
                    QuietButton("发布页", { onOpenPage(SparUpdater.RELEASES_URL) })
                }
            }
            is UpdateStatus.Available -> {
                val sizeLabel = SparUpdater.formatSize(status.release.apkSize)
                val header = buildString {
                    append("发现新版本 v")
                    append(status.release.version)
                    if (sizeLabel.isNotEmpty()) append(" · $sizeLabel")
                }
                Text(header, style = LedgerType.callout, color = c.accent)
                if (status.release.notes.isNotBlank()) {
                    Text(
                        status.release.notes,
                        style = LedgerType.caption,
                        color = c.muted,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    InkPill(if (status.release.apkUrl != null) "下载并安装" else "前往下载", { onDownload(status.release) })
                    FieldPill("发布页", { onOpenPage(status.release.pageUrl) })
                }
            }
            is UpdateStatus.Downloading -> {
                val pct = status.progress?.let { "${(it * 100f).roundToInt()}%" } ?: "请稍候"
                Text("正在下载 v${status.release.version}（$pct）…", style = LedgerType.caption, color = c.ink)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(Radius.Pill).background(c.field)) {
                    Box(Modifier.fillMaxWidth((status.progress ?: 0.35f).coerceIn(0.04f, 1f)).fillMaxHeight().clip(Radius.Pill).background(c.accent))
                }
                QuietButton("取消", onCancelDownload, color = c.seal)
            }
            is UpdateStatus.ReadyToInstall -> {
                val prompt = if (status.needsPermission) {
                    "已下载 v${status.release.version}。请在系统设置允许「安装未知应用」后点击立即安装。"
                } else {
                    "已下载 v${status.release.version} 安装包，升级会保留当前加密账本。"
                }
                Text(prompt, style = LedgerType.caption, color = c.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    InkPill("立即安装", { onInstall(status.apkPath, status.release) })
                    QuietButton("重新检查", onCheck)
                }
            }
            is UpdateStatus.Failed -> {
                ErrorText(status.message)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    FieldPill("重试", onCheck)
                    QuietButton("发布页", { onOpenPage(SparUpdater.RELEASES_URL) })
                }
            }
        }
    }
}

private fun qrImage(value: String): Bitmap {
    val size = 556
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { pixel ->
        if (matrix[pixel % size, pixel / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
