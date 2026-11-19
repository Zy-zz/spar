package app.timeledger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class LedgerVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "ledger.vault"))
    private val label = "time-ledger/1/local".toByteArray()
    private val key: SecretKey

    init {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        key = store.getKey("time-ledger-vault", null) as? SecretKey ?: run {
            check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) { "无法读取设备上的加密账本" }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(KeyGenParameterSpec.Builder("time-ledger-vault", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generator.generateKey()
        }
    }

    fun read(): LedgerState? {
        val sealed = try { file.readFully() } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return null
        }
        require(sealed.size >= 28) { "无法读取设备上的加密账本" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(label)
        return ledgerJson.decodeFromString<LedgerState>(cipher.doFinal(sealed, 12, sealed.size - 12).decodeToString())
    }

    fun write(state: LedgerState) {
        // shortcut: the whole vault is written atomically, switch to encrypted rows when archive size affects writes.
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(label)
        val bytes = cipher.iv + cipher.doFinal(ledgerJson.encodeToString(state).toByteArray())
        val transaction = file.startWrite()
        try {
            transaction.write(bytes)
            file.finishWrite(transaction)
        } catch (error: Exception) {
            file.failWrite(transaction)
            throw error
        }
    }
}
