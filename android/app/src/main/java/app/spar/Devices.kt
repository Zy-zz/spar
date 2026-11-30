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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun DeviceSheet(store: LedgerStore, close: () -> Unit) {
    val c = Ledger.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val state = store.state
    var endpoint by remember { mutableStateOf(state.session?.endpoint.orEmpty()) }
    var codeText by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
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
            (problem ?: store.syncError)?.let { ErrorText(it) }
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
