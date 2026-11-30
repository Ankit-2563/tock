package com.tock

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

private const val PREFS = "tock_bridge_prefs"
private const val KEY_SESSION_HEX = "session_key_hex"
private const val KEY_IP = "bridge_ip"
private const val KEY_PORT = "bridge_port"
private const val KEY_DEVICE = "bridge_device"
private const val KEY_FINGERPRINT = "bridge_fingerprint"

/** AES-256-GCM & HMAC-SHA256 helpers matching the desktop bridge server. */
object BridgeCrypto {

    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = Random.nextBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ct = cipher.doFinal(plaintext)
        return nonce + ct
    }

    fun decrypt(key: ByteArray, data: ByteArray): ByteArray {
        require(data.size >= 29) { "Payload too short" }
        val nonce = data.copyOfRange(0, 12)
        val ct = data.copyOfRange(12, data.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(ct)
    }

    fun encryptBase64(key: ByteArray, plaintext: String): String =
        Base64.encodeToString(encrypt(key, plaintext.toByteArray()), Base64.NO_WRAP)

    fun decryptBase64(key: ByteArray, b64: String): String =
        decrypt(key, Base64.decode(b64, Base64.NO_WRAP)).toString(Charsets.UTF_8)

    fun hmacSign(key: ByteArray, body: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(body).joinToString("") { "%02x".format(it) }
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveSession(
        ctx: Context,
        sessionKeyHex: String,
        ip: String,
        port: Int,
        device: String,
        fingerprint: String = ""
    ) {
        prefs(ctx).edit()
            .putString(KEY_SESSION_HEX, sessionKeyHex)
            .putString(KEY_IP, ip)
            .putInt(KEY_PORT, port)
            .putString(KEY_DEVICE, device)
            .putString(KEY_FINGERPRINT, fingerprint)
            .apply()
    }

    fun updateEndpoint(ctx: Context, ip: String, port: Int, device: String) {
        prefs(ctx).edit()
            .putString(KEY_IP, ip)
            .putInt(KEY_PORT, port)
            .putString(KEY_DEVICE, device)
            .apply()
    }

    fun loadSessionKey(ctx: Context): ByteArray? {
        val hex = prefs(ctx).getString(KEY_SESSION_HEX, null) ?: return null
        return try {
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    fun loadBridgeIp(ctx: Context): String? = prefs(ctx).getString(KEY_IP, null)
    fun loadBridgePort(ctx: Context): Int = prefs(ctx).getInt(KEY_PORT, 7439)
    fun loadDeviceName(ctx: Context): String = prefs(ctx).getString(KEY_DEVICE, "") ?: ""
    fun loadFingerprint(ctx: Context): String = prefs(ctx).getString(KEY_FINGERPRINT, "") ?: ""

    fun clearSession(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        BridgeCache.clear(ctx)
    }

    fun isPaired(ctx: Context) = loadSessionKey(ctx) != null
}
