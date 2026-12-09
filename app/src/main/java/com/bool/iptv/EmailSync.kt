package com.bool.iptv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Firebase verifies the account. Settings are encrypted on the device before they are uploaded. */
internal class EmailSync(context: Context) {
    private val store = context.getSharedPreferences("bool_email_sync", Context.MODE_PRIVATE)

    data class Session(val uid: String, val email: String, val refresh: String, val key: ByteArray, val revision: String?)
    data class Remote(val revision: String, val settings: JSONObject)
    data class Access(val session: Session, val token: String)
    class Failure(val code: String) : IOException(code)

    companion object {
        private const val KEY_ALIAS = "bool_email_sync_v1"
        private const val NONCE_SIZE = 12
        private val jsonType = "application/json".toMediaType()
        val configured get() = BuildConfig.FIREBASE_PROJECT.isNotBlank() && BuildConfig.FIREBASE_WEB_API_KEY.isNotBlank()
    }

    private val apiKey get() = BuildConfig.FIREBASE_WEB_API_KEY
    private val project get() = BuildConfig.FIREBASE_PROJECT

    fun signIn(email: String, password: String, register: Boolean): Access {
        check(configured)
        val method = if (register) "signUp" else "signInWithPassword"
        val payload = JSONObject().put("email", email).put("password", password).put("returnSecureToken", true)
        val result = request("https://identitytoolkit.googleapis.com/v1/accounts:$method?key=$apiKey", "POST", payload.json())!!
        val uid = result.getString("localId")
        val salt = MessageDigest.getInstance("SHA-256").digest("Bool IPTV settings v1:$project:$uid".toByteArray())
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return Access(Session(uid, result.getString("email"), result.getString("refreshToken"), key, null), result.getString("idToken"))
    }

    fun refresh(session: Session): Access {
        val body = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", session.refresh).build()
        val result = request("https://securetoken.googleapis.com/v1/token?key=$apiKey", "POST", body)!!
        if (result.getString("user_id") != session.uid) throw Failure("ACCOUNT_MISMATCH")
        return Access(session.copy(refresh = result.getString("refresh_token")), result.getString("id_token"))
    }

    fun read(access: Access): Remote? {
        val result = request(document(access.session), "GET", token = access.token, missingOk = true) ?: return null
        val payload = result.getJSONObject("fields").getJSONObject("payload").getString("stringValue")
        try {
            val key = SecretKeySpec(access.session.key, "AES")
            return Remote(result.getString("updateTime"), JSONObject(String(decrypt(key, payload, access.session.uid), Charsets.UTF_8)))
        } catch (_: Exception) { throw Failure("UNREADABLE_BACKUP") }
    }

    fun write(access: Access, settings: JSONObject): String {
        val session = access.session
        val payload = encrypt(SecretKeySpec(session.key, "AES"), settings.toString().toByteArray(), session.uid)
        val body = JSONObject().put("fields", JSONObject().put("payload", JSONObject().put("stringValue", payload)))
        val condition = session.revision?.let { "currentDocument.updateTime=${android.net.Uri.encode(it)}" }
            ?: "currentDocument.exists=false"
        val result = request("${document(session)}?$condition", "PATCH", body.json(), access.token)!!
        return result.getString("updateTime")
    }

    private fun document(session: Session) =
        "https://firestore.googleapis.com/v1/projects/$project/databases/(default)/documents/boolSettings/${android.net.Uri.encode(session.uid)}"

    fun hasSession(): Boolean = store.contains("session")

    fun restoreSession(): Session? {
        val saved = store.getString("session", null) ?: return null
        return runCatching {
            val data = JSONObject(String(decrypt(deviceKey(), saved, project), Charsets.UTF_8))
            Session(data.getString("uid"), data.getString("email"), data.getString("refresh"),
                Base64.decode(data.getString("key"), Base64.NO_WRAP), data.optString("revision").ifBlank { null })
        }.getOrNull()
    }

    fun remember(session: Session) {
        val data = JSONObject().put("uid", session.uid).put("email", session.email).put("refresh", session.refresh)
            .put("key", Base64.encodeToString(session.key, Base64.NO_WRAP)).put("revision", session.revision.orEmpty())
        store.edit().putString("session", encrypt(deviceKey(), data.toString().toByteArray(), project)).apply()
    }

    fun forget() { store.edit().remove("session").apply() }

    @Synchronized
    private fun deviceKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun encrypt(key: SecretKey, plain: ByteArray, binding: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(binding.toByteArray())
        }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain), Base64.NO_WRAP)
    }

    private fun decrypt(key: SecretKey, encoded: String, binding: String): ByteArray {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size > NONCE_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, NONCE_SIZE))
            updateAAD(binding.toByteArray())
        }
        return cipher.doFinal(bytes, NONCE_SIZE, bytes.size - NONCE_SIZE)
    }

    private fun JSONObject.json() = toString().toRequestBody(jsonType)

    private fun request(url: String, method: String, body: RequestBody? = null, token: String? = null, missingOk: Boolean = false): JSONObject? {
        val request = Request.Builder().url(url).method(method, body).apply {
            if (token != null) header("Authorization", "Bearer $token")
        }.build()
        Net.client.newCall(request).execute().use { response ->
            if (missingOk && response.code == 404) return null
            val data = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
            if (response.isSuccessful && data != null) return data
            val error = data?.optJSONObject("error")
            val status = error?.optString("status").orEmpty()
            val reason = error?.optString("message").orEmpty().substringBefore(" : ")
            if (method == "PATCH" && (response.code in listOf(409, 412) || status == "FAILED_PRECONDITION")) throw Failure("SYNC_CONFLICT")
            val code = reason.takeIf { it.matches(Regex("[A-Z_0-9]{2,75}")) } ?: status.ifBlank { "HTTP_${response.code}" }
            throw Failure(code)
        }
    }
}
