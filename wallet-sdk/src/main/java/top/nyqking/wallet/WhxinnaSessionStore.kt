package top.nyqking.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.network.WhxinnaApi
import java.security.MessageDigest
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Whxinna login sessions are independent from the school account. Only an opaque school profile
 * selects a record; no school cookie, password or profile value is sent to Whxinna.
 */
interface WhxinnaSessionPersistence {
    fun read(): WhxinnaSession?
    fun write(session: WhxinnaSession)
    fun clear()
    fun readDevice(owner: WalletId): String? = null
    fun writeDevice(owner: WalletId, id: String?) { error("设备存储不可用") }
    fun readWater(owner: WalletId): String? = error("用水记录不可用")
    fun replaceWater(owner: WalletId, expected: String?, next: String?): Boolean = false
}

class WhxinnaSessionStore(context: Context, private val profile: String) : WhxinnaSessionPersistence {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    // Logout removes credentials, not an unsettled debit. This separate, encrypted checkpoint
    // is readable only after restoring the same school profile, wallet, project and merchant.
    private val water = context.applicationContext.getSharedPreferences("zhuli_water_pending", Context.MODE_PRIVATE)
    private val key = "session_" + MessageDigest.getInstance("SHA-256")
        .digest(profile.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    override fun read(): WhxinnaSession? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching {
            val packed = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: return null, GCMParameterSpec(128, packed.copyOfRange(0, IV)))
            val plain = cipher.doFinal(packed, IV, packed.size - IV)
            WhxinnaApi.sharedJson.decodeFromString(WhxinnaSession.serializer(), plain.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    override fun write(session: WhxinnaSession) {
        val plain = WhxinnaApi.sharedJson.encodeToString(WhxinnaSession.serializer(), session).toByteArray()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, createOrLoadKey())
        val sealed = cipher.iv + cipher.doFinal(plain)
        prefs.edit().putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    private val deviceKey get() = "device_" + key

    private fun deviceOwner(owner: WalletId) =
        listOf(profile, owner.account, owner.project, owner.wallet, owner.merchant)
            .joinToString("") { "${it.length}:$it" }.toByteArray()

    override fun readDevice(owner: WalletId): String? = runCatching {
        val encoded = prefs.getString(deviceKey, null) ?: return null
        val body = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: return null, GCMParameterSpec(128, body.copyOfRange(0, IV)))
        cipher.updateAAD(deviceOwner(owner))
        cipher.doFinal(body, IV, body.size - IV).toString(Charsets.UTF_8)
    }.getOrNull()

    override fun writeDevice(owner: WalletId, id: String?) {
        if (id == null) {
            prefs.edit().remove(deviceKey).apply()
            return
        }
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, createOrLoadKey())
        cipher.updateAAD(deviceOwner(owner))
        val bytes = cipher.iv + cipher.doFinal(id.toByteArray())
        prefs.edit().putString(deviceKey, Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }

    override fun clear() {
        prefs.edit().remove(key).remove(deviceKey).apply()
    }

    private fun waterKey(owner: WalletId) = "water_" + MessageDigest.getInstance("SHA-256")
        .digest(deviceOwner(owner)).joinToString("") { "%02x".format(it) }

    override fun readWater(owner: WalletId): String? = synchronized(waterLock) {
        val name = waterKey(owner)
        val encoded = water.getString(name, null) ?: return null
        // Decryption and I/O failures are deliberately not interpreted as an empty journal.
        val body = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(existingKey()), GCMParameterSpec(128, body.copyOfRange(0, IV)))
        cipher.updateAAD(name.toByteArray())
        cipher.doFinal(body, IV, body.size - IV).toString(Charsets.UTF_8)
    }

    override fun replaceWater(owner: WalletId, expected: String?, next: String?): Boolean = synchronized(waterLock) {
        if (readWater(owner) != expected) return false
        val name = waterKey(owner)
        val edit = water.edit()
        if (next == null) {
            edit.remove(name)
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, createOrLoadKey())
            cipher.updateAAD(name.toByteArray())
            val body = cipher.iv + cipher.doFinal(next.toByteArray())
            edit.putString(name, Base64.encodeToString(body, Base64.NO_WRAP))
        }
        // No state-changing HTTP call is allowed until the marker is durable.
        edit.commit()
    }

    companion object {
        private const val PREFS = "zhuli_wallet_sessions"
        private const val ALIAS = "tronclass_lite.whxinna.session.v1"
        private const val STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV = 12
        private val waterLock = Any()

        private fun existingKey(): SecretKey? = runCatching {
            KeyStore.getInstance(STORE).apply { load(null) }.getKey(ALIAS, null) as? SecretKey
        }.getOrNull()

        private fun createOrLoadKey(): SecretKey {
            existingKey()?.let { return it }
            synchronized(this) {
                existingKey()?.let { return it }
                return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
                    init(
                        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build(),
                    )
                }.generateKey()
            }
        }

        fun clearAll(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
