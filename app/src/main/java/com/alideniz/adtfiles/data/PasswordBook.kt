package com.alideniz.adtfiles.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.alideniz.adtfiles.ops.CopyEngine
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Arşiv şifreleri. İki ayrı şey tutar:
 *  - Bu oturumda bir arşivi açan şifre: yalnızca bellekte, uygulama kapanınca unutulur.
 *  - Kullanıcının kendi eliyle eklediği şifreler: telefonun güvenli anahtar deposundaki bir anahtarla
 *    şifrelenmiş dosyada. Anahtar telefondan çıkmaz, dosya yedeklere girmez.
 */
object PasswordBook {
    private const val ALIAS = "adt_files_sifreler"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV = 12
    const val MAX = 50

    private var file: File? = null
    private val session = ConcurrentHashMap<String, String>()
    val saved = MutableStateFlow<List<String>>(emptyList())

    /** Arka planda çağrılır: anahtar deposu ilk erişimde yavaş olabilir. */
    fun init(context: Context) {
        val f = File(context.noBackupFilesDir, "sifreler.bin")
        file = f
        saved.value = runCatching { if (f.exists()) decode(f.readBytes()) else emptyList() }.getOrDefault(emptyList())
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun decode(b: ByteArray): List<String> {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, IV)) }
        val a = JSONArray(c.doFinal(b, IV, b.size - IV).toString(Charsets.UTF_8))
        return (0 until a.length()).map { a.getString(it) }
    }

    /** Diske yazılamadıysa false: liste bu oturumda kalır, kalıcı olmaz. */
    private fun store(list: List<String>): Boolean {
        saved.value = list
        val f = file ?: return false
        return runCatching {
            if (list.isEmpty()) { f.delete(); return@runCatching }
            val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
            val body = c.doFinal(JSONArray(list).toString().toByteArray(Charsets.UTF_8))
            CopyEngine.writeAtomically(f) { it.write(c.iv); it.write(body) }
        }.isSuccess
    }

    fun add(password: String): Boolean = store((listOf(password) + saved.value.filterNot { it == password }).take(MAX))

    fun remove(password: String): Boolean = store(saved.value.filterNot { it == password })

    fun remember(archivePath: String, password: String) { session[archivePath] = password }

    fun known(archivePath: String): String? = session[archivePath]

    /** Sormadan önce denenecekler: önce bu arşivi açmış olan, sonra kayıtlılar. */
    fun candidates(archivePath: String): List<String> = (listOfNotNull(session[archivePath]) + saved.value).distinct()
}
