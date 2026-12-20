package top.nyqking.kb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object RelayProfile {
    private const val ALIAS = "usst_private_endpoint_v1"
    private const val STORE = "AndroidKeyStore"

    fun digest(endpoint: DormEndpoint): String = MessageDigest.getInstance("SHA-256")
        .digest("${endpoint.host}|${endpoint.ipv4}".toByteArray()).toHexString()

    fun parse(text: String, expected: String): DormEndpoint? {
        if (text.length > 512 || expected.length != 64) return null
        val fields = text.trim().split('|')
        if (fields.size != 2 || fields[1].isBlank()) return null
        return DormEndpoint.parse(fields[0], "9443", fields[1])?.takeIf { digest(it) == expected }
    }

    private fun secret(create: Boolean): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        require(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun save(context: Context, endpoint: DormEndpoint) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret(true))
        check(cipher.iv.size == 12)
        val blob = cipher.iv + cipher.doFinal("${endpoint.host}|${endpoint.ipv4}".toByteArray())
        check(context.getSharedPreferences(ALIAS, Context.MODE_PRIVATE).edit()
            .putString("profile", Base64.getEncoder().encodeToString(blob)).commit())
    }

    fun load(context: Context, expected: String): DormEndpoint? = runCatching {
        val text = context.getSharedPreferences(ALIAS, Context.MODE_PRIVATE).getString("profile", null) ?: return null
        val blob = Base64.getDecoder().decode(text)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(false), GCMParameterSpec(128, blob, 0, 12))
        parse(cipher.doFinal(blob, 12, blob.size - 12).toString(Charsets.UTF_8), expected)
    }.getOrNull()
}
