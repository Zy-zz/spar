package app.timeledger

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LedgerStore(application: Application) : AndroidViewModel(application) {
    var state by mutableStateOf(LedgerState())
        private set
    var storageError by mutableStateOf(false)
        private set
    var status by mutableStateOf("仅此设备")
        private set
    var syncError by mutableStateOf<String?>(null)
        private set
    var pairStatus by mutableStateOf<LedgerPairStatus?>(null)
        private set
    var busyPairing by mutableStateOf(false)
        private set
    var undoVersion by mutableStateOf<LedgerVersion?>(null)
        private set
    private var vault: LedgerVault? = null
    private var syncing = false
    private val deviceName = (Build.MODEL.ifBlank { "Android" }).take(64)

    init { open() }

    fun open() {
        try {
            val store = LedgerVault(getApplication())
            state = store.read() ?: LedgerState().also(store::write)
            vault = store
            storageError = false
            if (state.linked) status = "已连接 2 台设备"
        } catch (_: Exception) { storageError = true }
    }

    private fun commit(next: LedgerState) {
        checkNotNull(vault) { "无法读取设备上的加密账本" }.write(next)
        state = next
    }

    private fun queueSync() { viewModelScope.launch { sync() } }
    private fun requireEditable() {
        check(state.session != null || state.pairing == null) { "请先完成或取消配对" }
    }

    fun save(draft: LedgerRecord, revision: Int?): Boolean {
        requireEditable()
        if (!draft.hasContent) return false
        val record = draft.prepare(state.device)
        val item = LedgerItem(record = record)
        val current = state.items[record.id]
        val next = if (current != null && current.revision != revision)
            state.copy(conflicts = state.conflicts + (record.id to LedgerConflict(item, current)))
        else state.enqueue(item)
        commit(next)
        queueSync()
        return true
    }

    fun addCategory(text: String): LedgerCategory? {
        requireEditable()
        val name = text.trim().take(40)
        if (name.isEmpty()) return null
        state.categories.firstOrNull { it.key == categoryKey(name) }?.let { return it }
        val category = LedgerCategory(name)
        commit(state.enqueue(LedgerItem(category = category)))
        queueSync()
        return category
    }

    fun delete(id: String) {
        val current = state.items[id] ?: return
        val record = current.item.record ?: return
        if (current.item.deleted) return
        commit(state.enqueue(LedgerItem(record = record, deleted = true)))
        undoVersion = state.items[id]
        queueSync()
    }

    fun undoDelete() {
        val deleted = undoVersion ?: return
        val record = deleted.item.record
        if (record != null && state.items[record.id] == deleted) {
            commit(state.enqueue(LedgerItem(record = record)))
            queueSync()
        }
        undoVersion = null
    }

    fun clearUndo() { undoVersion = null }

    fun resolve(conflict: LedgerConflict, keepMine: Boolean) {
        val id = conflict.local.id
        val known = state.conflicts[id] ?: return
        val current = state.items[id] ?: return
        if (keepMine && current != conflict.remote) {
            commit(state.copy(conflicts = state.conflicts + (id to known.copy(remote = current))))
            error("这条记录已有更新，请再确认一次")
        }
        var next = state.copy(conflicts = state.conflicts - id)
        if (keepMine) {
            val newRecord = known.local.record?.takeIf { !known.local.deleted && current.item.deleted }
                ?.copy(id = ledgerID(), createdAt = 0, createdBy = "")?.prepare(state.device)
            next = next.enqueue(newRecord?.let { LedgerItem(record = it) } ?: known.local)
        }
        commit(next)
        queueSync()
    }

    val verificationCode: String? get() {
        val pair = state.pairing ?: return null
        val remote = pairStatus ?: return null
        return runCatching { pair.keys(remote, state.device).code }.getOrNull()
    }

    private fun wire(pair: LedgerPairing) = LedgerRelay(pair.invite.endpoint, pair.invite.book, state.device, pair.token)

    suspend fun invite(endpoint: String) {
        if (busyPairing || state.pairing != null) return
        val normalized = relayURI(endpoint).toString()
        busyPairing = true
        try {
            val session = state.session ?: LedgerSession(normalized, ledgerID(), LedgerCrypto.key(), LedgerCrypto.key())
            require(session.endpoint == normalized) { "当前账本已配置中继" }
            val api = LedgerRelay(normalized, session.book, state.device, session.token)
            val pair = LedgerPairing.host(session, state.device)
            withContext(Dispatchers.IO) { api.create(deviceName) }
            commit(state.copy(session = session))
            val expires = withContext(Dispatchers.IO) { api.start(pair) }
            commit(state.copy(pairing = pair.copy(invite = pair.invite.copy(expires = expires))))
            pairStatus = null
        } finally { busyPairing = false }
    }

    suspend fun join(text: String) {
        check(!busyPairing && state.session == null && state.pairing == null && state.items.isEmpty() && state.conflicts.isEmpty()) {
            "请在空白设备上加入账本"
        }
        val invite = LedgerInvite.parse(text)
        require(invite.owner != state.device) { "请用另一台设备扫描" }
        commit(state.copy(pairing = LedgerPairing.guest(invite)))
        pollPair()
    }

    suspend fun pollPair() {
        val pair = state.pairing ?: return
        if (busyPairing) return
        busyPairing = true
        try {
            val api = wire(pair)
            val host = pair.invite.owner == state.device
            val remote = withContext(Dispatchers.IO) {
                if (host) api.status(pair.invite.invite) else api.claim(pair, deviceName)
            }
            finishPair(pair, remote)
        } catch (error: LedgerFailure) {
            if (error.status == 410) {
                commit(state.copy(pairing = null))
                pairStatus = null
            }
            throw error
        } finally { busyPairing = false }
    }

    suspend fun approve() {
        val pair = state.pairing ?: return
        val remote = pairStatus ?: return
        if (busyPairing) return
        busyPairing = true
        try {
            val keys = pair.keys(remote, state.device)
            val envelope = state.session?.let { session ->
                LedgerCrypto.encode(LedgerCrypto.seal(LedgerCrypto.decode(session.key, 32), keys.key, keys.context))
            }
            val api = wire(pair)
            finishPair(pair, withContext(Dispatchers.IO) { api.approve(pair.invite.invite, envelope) })
        } finally { busyPairing = false }
    }

    suspend fun cancelPair() {
        val pair = state.pairing ?: return
        if (busyPairing) return
        busyPairing = true
        try {
            val api = wire(pair)
            try { withContext(Dispatchers.IO) { api.cancel(pair.invite.invite) } }
            catch (error: LedgerFailure) { if (error.status != 410) throw error }
            commit(state.copy(pairing = null))
            pairStatus = null
        } finally { busyPairing = false }
    }

    private fun finishPair(pair: LedgerPairing, remote: LedgerPairStatus) {
        val keys = remote.guest?.let { pair.keys(remote, state.device) }
        pairStatus = remote
        if (!remote.complete) return
        val session = state.session ?: run {
            val match = requireNotNull(keys)
            val envelope = LedgerCrypto.decode(requireNotNull(remote.envelope), 60)
            val key = LedgerCrypto.open(envelope, match.key, match.context)
            require(key.size == 32) { "邀请无法验证" }
            LedgerSession(pair.invite.endpoint, pair.invite.book, pair.token, LedgerCrypto.encode(key))
        }
        commit(state.copy(session = session, pairing = null, linked = true))
        status = "已连接 2 台设备"
        queueSync()
    }

    suspend fun sync() {
        val session = state.session ?: return
        if (syncing || vault == null) return
        syncing = true
        try {
            val api = LedgerRelay(session.endpoint, session.book, state.device, session.token)
            for (attempt in 0 until 128) {
                val mutation = state.pending.firstOrNull() ?: break
                val response = withContext(Dispatchers.IO) { api.push(mutation, session) }
                val next = when (response) {
                    is LedgerPush.Accepted -> {
                        val event = response.event
                        check(event.operation == mutation.operation && event.id == mutation.item.id && event.device == state.device &&
                            event.base == mutation.base) { "收到的数据无法验证" }
                        state.accept(event.version(session), mutation.operation)
                    }
                    is LedgerPush.Conflict -> {
                        check(response.event.id == mutation.item.id) { "收到的数据无法验证" }
                        state.reject(response.event.id, response.event.version(session))
                    }
                }
                commit(next)
            }
            for (attempt in 0 until 10) {
                val after = state.cursor
                val batch = withContext(Dispatchers.IO) { api.pull(after) }
                if (batch.changes.isEmpty()) {
                    if (batch.peerAck != null && !state.linked) commit(state.copy(linked = true))
                    status = when {
                        state.pending.isNotEmpty() -> "已存本机 · 待同步"
                        batch.peerAck == null -> "仅此设备"
                        batch.peerAck >= batch.latest -> "两端已同步"
                        else -> "已上传 · 等另一台"
                    }
                    break
                }
                var next = state
                for (event in batch.changes) {
                    check(event.seq > next.cursor) { "收到的数据无法验证" }
                    val operation = event.operation.takeIf { event.device == state.device }
                    next = next.accept(event.version(session), operation).copy(cursor = event.seq)
                }
                commit(next)
            }
            syncError = null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            status = if (state.pending.isEmpty()) "等待连接" else "已存本机 · 待同步"
            syncError = error.message ?: "同步暂时失败"
        } finally { syncing = false }
    }
}
