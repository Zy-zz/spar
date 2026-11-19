package app.timeledger

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class LedgerFailure(val status: Int, val code: String) : IllegalStateException(when {
    code == "book_already_paired" -> "账本已连接两台设备"
    code == "invite_already_claimed" -> "邀请已被另一台设备领取"
    status == 410 -> "配对邀请已过期"
    else -> "中继请求失败（$status）"
})

internal object LedgerCrypto {
    private val random = SecureRandom()
    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun decode(text: String, size: Int? = null): ByteArray = Base64.getUrlDecoder().decode(text).also {
        require(encode(it) == text && (size == null || it.size == size)) { "收到的数据无法验证" }
    }
    fun key(): String = encode(ByteArray(32).also(random::nextBytes))
    fun seal(data: ByteArray, key: ByteArray, context: String): ByteArray {
        require(key.size == 32)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(context.toByteArray())
        return nonce + cipher.doFinal(data)
    }
    fun open(data: ByteArray, key: ByteArray, context: String): ByteArray {
        require(key.size == 32 && data.size >= 28) { "收到的数据无法验证" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(context.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12)
    }
    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }
}

@Serializable
data class LedgerInvite(
    val endpoint: String,
    val book: String,
    val invite: String,
    val owner: String,
    val ownerPublic: String,
    val secret: String,
    val expires: Long,
) {
    fun text(): String = "TL1." + LedgerCrypto.encode(ledgerJson.encodeToString(this).toByteArray())
    fun proof(): String = LedgerCrypto.encode(MessageDigest.getInstance("SHA-256")
        .digest("time-ledger/1/invite|".toByteArray() + LedgerCrypto.decode(secret, 32)))

    companion object {
        fun parse(text: String): LedgerInvite {
            val value = text.trim()
            require(value.startsWith("TL1.") && value.length <= 4096) { "邀请无法验证，或已过期" }
            val invite = runCatching { ledgerJson.decodeFromString<LedgerInvite>(LedgerCrypto.decode(value.drop(4)).decodeToString()) }
                .getOrElse { throw IllegalArgumentException("邀请无法验证，或已过期") }
            return invite.also {
                require(it.expires > System.currentTimeMillis() / 1000 && listOf(it.book, it.invite, it.owner).all(::validID)) {
                    "邀请无法验证，或已过期"
                }
                LedgerCrypto.decode(it.secret, 32)
                decodePublic(it.ownerPublic)
                relayURI(it.endpoint)
            }
        }
    }
}

@Serializable
data class LedgerPairing(val invite: LedgerInvite, val token: String, val privateKey: String, val publicKey: String) {
    companion object {
        fun host(session: LedgerSession, device: String): LedgerPairing {
            val key = pairKey()
            val exported = encodePublic(key.public as ECPublicKey)
            val invite = LedgerInvite(session.endpoint, session.book, ledgerID(), device, exported, LedgerCrypto.key(), 0)
            return LedgerPairing(invite, session.token, LedgerCrypto.encode(key.private.encoded), exported)
        }

        fun guest(invite: LedgerInvite): LedgerPairing {
            val key = pairKey()
            return LedgerPairing(invite, LedgerCrypto.key(), LedgerCrypto.encode(key.private.encoded), encodePublic(key.public as ECPublicKey))
        }
    }

    internal fun keys(status: LedgerPairStatus, device: String): PairKeys {
        val guest = status.guest
        val guestPublic = status.guestPublic
        require(status.owner == invite.owner && status.ownerPublic == invite.ownerPublic &&
            guest != null && guestPublic != null && validID(guest) && guest != status.owner &&
            (device == status.owner || (device == guest && publicKey == guestPublic))) { "邀请无法验证" }
        val peer = decodePublic(if (device == status.owner) guestPublic else status.ownerPublic)
        val own = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(LedgerCrypto.decode(privateKey)))
        val shared = KeyAgreement.getInstance("ECDH").run { init(own); doPhase(peer, true); generateSecret() }
        val context = listOf("time-ledger/1/pair", invite.book, invite.invite, status.owner, guest, status.ownerPublic, guestPublic).joinToString("|")
        val prk = LedgerCrypto.hmac(LedgerCrypto.decode(invite.secret, 32), shared)
        val key = LedgerCrypto.hmac(prk, context.toByteArray() + byteArrayOf(1))
        val raw = LedgerCrypto.hmac(key, "time-ledger/1/verify".toByteArray()).take(4)
            .fold(0L) { result, byte -> (result shl 8) or (byte.toLong() and 255) }
        return PairKeys(key, context, String.format(Locale.ROOT, "%06d", raw % 1_000_000))
    }
}

private fun pairKey(): KeyPair = KeyPairGenerator.getInstance("EC").run {
    initialize(ECGenParameterSpec("secp256r1"))
    generateKeyPair()
}

private fun encodePublic(key: ECPublicKey): String {
    fun coordinate(value: BigInteger): ByteArray {
        val raw = value.toByteArray().takeLast(32).toByteArray()
        return ByteArray(32 - raw.size) + raw
    }
    return LedgerCrypto.encode(byteArrayOf(4) + coordinate(key.w.affineX) + coordinate(key.w.affineY))
}

private fun decodePublic(text: String): ECPublicKey {
    val raw = LedgerCrypto.decode(text, 65)
    require(raw[0] == 4.toByte()) { "邀请无法验证" }
    val params = AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }
    val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
    return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params)) as ECPublicKey
}

private fun validID(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

internal data class PairKeys(val key: ByteArray, val context: String, val code: String)

@Serializable
internal data class LedgerPairStatus(
    val owner: String, val ownerPublic: String, val ownerName: String, val guest: String? = null,
    val guestPublic: String? = null, val guestName: String? = null,
    val ownerOK: Boolean, val guestOK: Boolean, val expires: Long, val envelope: String? = null,
) {
    val complete: Boolean get() = ownerOK && guestOK
}

@Serializable
internal data class LedgerEvent(val seq: Long, val operation: String, val id: String, val device: String, val base: Int, val sealed: String) {
    fun version(session: LedgerSession): LedgerVersion {
        require(listOf(operation, id, device).all(::validID) && base in 0 until Int.MAX_VALUE && seq > 0) { "收到的数据无法验证" }
        val bytes = LedgerCrypto.open(LedgerCrypto.decode(sealed), LedgerCrypto.decode(session.key, 32),
            eventContext(session.book, operation, id, device, base))
        val item = ledgerJson.decodeFromString<LedgerItem>(bytes.decodeToString())
        require(item.valid && item.id == id) { "收到的数据无法验证" }
        return LedgerVersion(base + 1, item)
    }
}

internal fun eventContext(book: String, operation: String, id: String, device: String, base: Int) =
    listOf("time-ledger/1/item", book, operation, id, device, base.toString()).joinToString("|")

@Serializable
internal data class LedgerPull(val changes: List<LedgerEvent>, val latest: Long, val peerAck: Long? = null)

internal sealed interface LedgerPush {
    data class Accepted(val event: LedgerEvent) : LedgerPush
    data class Conflict(val event: LedgerEvent) : LedgerPush
}

internal fun relayURI(value: String, allowLocal: Boolean = BuildConfig.DEBUG): URI {
    val message = "请填写 HTTPS 中继地址"
    val uri = runCatching { URI(value.trim()) }.getOrElse { throw IllegalArgumentException(message) }
    val host = uri.host?.lowercase(Locale.ROOT)
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    require(host != null && uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path in listOf("", "/") &&
        (scheme == "https" || (allowLocal && scheme == "http" && host in listOf("localhost", "127.0.0.1", "10.0.2.2")))) { message }
    return URI(scheme, null, host, uri.port, null, null, null)
}

internal class LedgerRelay(endpoint: String, private val book: String, private val device: String, private val token: String) {
    private val endpoint = relayURI(endpoint)

    @Serializable private data class Failure(val error: String, val current: LedgerEvent? = null)
    @Serializable private data class Ok(val ok: Boolean)
    @Serializable private data class Expiry(val expires: Long)

    private fun request(path: String, payload: JsonObjectBuilder.() -> Unit): Pair<Int, String> {
        val body = buildJsonObject { put("book", book); put("device", device); payload() }
        val connection = endpoint.resolve("/v1/$path").toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val response = connection.responseCode
            val stream = if (response in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use {
                val buffer = ByteArray(8192)
                val body = ByteArrayOutputStream()
                while (true) {
                    val size = it.read(buffer)
                    if (size < 0) break
                    require(body.size() + size <= 16 * 1024 * 1024) { "收到的数据无法验证" }
                    body.write(buffer, 0, size)
                }
                body.toByteArray()
            } ?: byteArrayOf()
            return response to bytes.decodeToString()
        } catch (error: IOException) {
            throw IOException("暂时连不上中继，改动已存本机", error)
        } finally {
            connection.disconnect()
        }
    }

    private inline fun <reified T> post(path: String, noinline payload: JsonObjectBuilder.() -> Unit = {}): T {
        val (status, data) = request(path, payload)
        if (status != 200) throw LedgerFailure(status, runCatching { ledgerJson.decodeFromString<Failure>(data).error }.getOrDefault(""))
        return ledgerJson.decodeFromString(data)
    }

    fun create(name: String) { post<Ok>("books") { put("name", name) } }
    fun start(pair: LedgerPairing): Long = post<Expiry>("invites") {
        put("invite", pair.invite.invite); put("proof", pair.invite.proof()); put("publicKey", pair.publicKey)
    }.expires
    fun claim(pair: LedgerPairing, name: String): LedgerPairStatus = post("claim") {
        put("invite", pair.invite.invite); put("proof", pair.invite.proof()); put("publicKey", pair.publicKey); put("name", name)
    }
    fun status(invite: String): LedgerPairStatus = post("pair/status") { put("invite", invite) }
    fun approve(invite: String, envelope: String?): LedgerPairStatus = post("pair/approve") {
        put("invite", invite); if (envelope != null) put("envelope", envelope)
    }
    fun cancel(invite: String) { post<Ok>("pair/cancel") { put("invite", invite) } }
    fun pull(cursor: Long): LedgerPull = post("pull") { put("cursor", cursor) }

    fun push(mutation: LedgerMutation, session: LedgerSession): LedgerPush {
        val context = eventContext(book, mutation.operation, mutation.item.id, device, mutation.base)
        val sealed = LedgerCrypto.encode(LedgerCrypto.seal(ledgerJson.encodeToString(mutation.item).toByteArray(),
            LedgerCrypto.decode(session.key, 32), context))
        val (status, data) = request("push") {
            put("operation", mutation.operation); put("id", mutation.item.id); put("base", mutation.base); put("sealed", sealed)
        }
        if (status == 200) return LedgerPush.Accepted(ledgerJson.decodeFromString(data))
        val error = runCatching { ledgerJson.decodeFromString<Failure>(data) }.getOrNull()
        if (status == 409 && error?.error == "version_conflict" && error.current != null) return LedgerPush.Conflict(error.current)
        throw LedgerFailure(status, error?.error.orEmpty())
    }
}
