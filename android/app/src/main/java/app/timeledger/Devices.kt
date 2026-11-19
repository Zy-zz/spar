package app.timeledger

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun DeviceSheet(store: LedgerStore, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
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
    Column(Modifier.fillMaxWidth().heightIn(max = 670.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("设备", close, { request { store.sync() } }, "同步")
        Column(Modifier.padding(horizontal = 17.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(store.status, color = colors.primary, fontSize = 13.sp)
            if (pair != null) {
                val remote = store.pairStatus
                val host = pair.invite.owner == state.device
                if (host && remote?.guest == null) {
                    val text = remember(pair.invite) { pair.invite.text() }
                    val qr = remember(text) { qrImage(text) }
                    Text("用另一台设备扫描，邀请有效期 5 分钟")
                    Image(qr.asImageBitmap(), "设备邀请二维码", Modifier.size(184.dp))
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val clip = ClipData.newPlainText("账本邀请", text)
                        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                        clipboard.setPrimaryClip(clip)
                    }) { Text("复制邀请") }
                }
                store.verificationCode?.let { code ->
                    Text(if (host) remote?.guestName.orEmpty() else remote?.ownerName.orEmpty())
                    Text(code.chunked(3).joinToString(" "), fontSize = 33.sp, fontWeight = FontWeight.SemiBold)
                    Text("两台设备的核对码一致时，分别确认。", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    val approved = if (host) remote?.ownerOK == true else remote?.guestOK == true
                    TextButton(enabled = !store.busyPairing && !approved, onClick = { request { store.approve() } }) {
                        Text(if (approved) "等另一台确认" else "数字一致，确认")
                    }
                }
                TextButton(enabled = !store.busyPairing, onClick = { request { store.cancelPair() } }) { Text("取消配对") }
            } else if (!state.linked) {
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text("HTTPS 中继地址") }, singleLine = true,
                    readOnly = state.session != null, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = endpoint.isNotBlank() && !store.busyPairing, onClick = { request { store.invite(endpoint) } }) {
                    Text("生成配对码")
                }
                if (state.session == null) {
                    Row {
                        TextButton(onClick = { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("扫描账本邀请")) }) { Text("扫码加入") }
                        TextButton(onClick = { manual = !manual }) { Text("粘贴邀请") }
                    }
                    if (manual) {
                        OutlinedTextField(codeText, { codeText = it.take(4096) }, label = { Text("邀请内容") },
                            maxLines = 3, modifier = Modifier.fillMaxWidth())
                        TextButton(enabled = codeText.isNotBlank(), onClick = { request { store.join(codeText) } }) { Text("加入") }
                    }
                }
            }
            (problem ?: store.syncError)?.let { Text(it, fontSize = 13.sp, color = colors.error) }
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
