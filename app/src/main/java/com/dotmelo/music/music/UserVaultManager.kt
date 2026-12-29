package com.dotmelo.music.music

import android.content.Context
import com.dotmelo.music.utils.NetClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class UserProfileState(
    val initialized: Boolean = false,
    val isGuest: Boolean = true,
    val isUnlocked: Boolean = true,
    val guestSessionId: String = "",
    val handle: String = "",
    val displayName: String = "Listener",
    val avatarColorHex: String = "#D71921",
    val gistId: String = "",
    val hasCloudToken: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val localVaultPath: String = ""
) {
    val avatarInitial: String
        get() = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "D"
}

/**
 * Dynamic Encrypted User Account & Guest Profile Engine:
 * - Supports instant Guest Mode with custom Display Name + Avatar Accent
 * - Supports Zero-Knowledge AES-256-GCM Encrypted Accounts (PBKDF2WithHmacSHA256, 120k iter)
 *   compatible bit-for-bit with the DotMelo Web SPA (`crypto.subtle`)
 * - Stores encrypted `.dotvault` blobs safely in app vault storage + optional Private GitHub Gist sync
 */
object UserVaultManager {

    private const val PREFS_VAULT = "dotmelo_user_vault_prefs"
    private const val PREFS_MUSIC = "nexplay_music_prefs"
    private const val KEY_MODE = "vault_mode"              // guest | account
    private const val KEY_HANDLE = "vault_handle"
    private const val KEY_DISPLAY_NAME = "vault_display_name"
    private const val KEY_AVATAR_COLOR = "vault_avatar_color"
    private const val KEY_GUEST_SESSION_ID = "vault_guest_session_id"
    private const val KEY_GIST_ID = "vault_gist_id"
    private const val KEY_CLOUD_TOKEN_ENC = "vault_cloud_tok_enc"
    private const val KEY_LAST_SYNC = "vault_last_sync_ms"
    private const val KEY_ONBOARDED = "vault_profile_onboarded"
    private const val KEY_VAULT_ENVELOPE_PREFIX = "vault_env_"

    private const val KDF_ITERATIONS = 120_000
    private const val GCM_TAG_BITS = 128

    val avatarColors = listOf(
        "#D71921" to "Nothing Red",
        "#3B82F6" to "Cobalt Blue",
        "#10B981" to "Emerald",
        "#8B5CF6" to "Royal Violet",
        "#F59E0B" to "Amber Gold",
        "#EC4899" to "Neon Rose"
    )

    private val _profile = MutableStateFlow(UserProfileState())
    val profile: StateFlow<UserProfileState> = _profile.asStateFlow()

    @Volatile
    private var unlockedSessionKey: ByteArray? = null

    fun ensureInitialized(context: Context): UserProfileState {
        val app = context.applicationContext
        val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
        val mp = app.getSharedPreferences(PREFS_MUSIC, Context.MODE_PRIVATE)
        val mode = vp.getString(KEY_MODE, "guest") ?: "guest"
        val handle = vp.getString(KEY_HANDLE, "").orEmpty()
        val fallbackPartyName = mp.getString("party_nickname", "Listener").orEmpty().ifBlank { "Listener" }
        val display = vp.getString(KEY_DISPLAY_NAME, fallbackPartyName).orEmpty().ifBlank { fallbackPartyName }
        val avatar = vp.getString(KEY_AVATAR_COLOR, "#D71921").orEmpty().ifBlank { "#D71921" }
        val gistId = vp.getString(KEY_GIST_ID, "").orEmpty()
        val hasToken = !vp.getString(KEY_CLOUD_TOKEN_ENC, "").isNullOrBlank()
        val lastSync = vp.getLong(KEY_LAST_SYNC, 0L)
        val isGuest = mode != "account" || handle.isBlank()
        var sessionId = vp.getString(KEY_GUEST_SESSION_ID, "").orEmpty()
        if (sessionId.isBlank()) {
            sessionId = "g_${java.util.UUID.randomUUID().toString().replace("-", "").take(10)}"
            vp.edit().putString(KEY_GUEST_SESSION_ID, sessionId).apply()
        }
        val localFile = vaultFileForHandle(app, if (isGuest) "guest" else handle)
        val state = UserProfileState(
            initialized = true,
            isGuest = isGuest,
            isUnlocked = isGuest || unlockedSessionKey != null,
            guestSessionId = sessionId,
            handle = handle,
            displayName = display,
            avatarColorHex = avatar,
            gistId = gistId,
            hasCloudToken = hasToken,
            lastSyncedAtMs = lastSync,
            localVaultPath = localFile.absolutePath
        )
        _profile.value = state
        return state
    }

    fun hasCompletedProfileOnboarding(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDED, false)

    fun validateGuestName(raw: String): Result<String> {
        val collapsed = raw.trim().replace(Regex("\\s+"), " ")
            .replace(Regex("[<>\"'`\\p{Cntrl}]"), "")
        if (collapsed.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter your display name"))
        }
        if (collapsed.length < 2) {
            return Result.failure(IllegalArgumentException("Name must be at least 2 characters"))
        }
        val safe = collapsed.take(22).trim()
        val lower = safe.lowercase()
        if (lower in setOf("system", "admin", "null", "undefined")) {
            return Result.failure(IllegalArgumentException("Please choose a personal display name"))
        }
        return Result.success(safe)
    }

    fun markProfileOnboarded(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ONBOARDED, true).apply()
    }

    fun setGuestProfile(context: Context, displayName: String, avatarColorHex: String? = null): UserProfileState {
        val app = context.applicationContext
        val cleanName = displayName.trim().ifBlank { "Listener" }.take(24)
        val cur = ensureInitialized(app)
        val color = avatarColorHex ?: cur.avatarColorHex
        unlockedSessionKey = null
        app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, "guest")
            .putString(KEY_DISPLAY_NAME, cleanName)
            .putString(KEY_AVATAR_COLOR, color)
            .putBoolean(KEY_ONBOARDED, true)
            .apply()
        app.getSharedPreferences(PREFS_MUSIC, Context.MODE_PRIVATE).edit()
            .putString("party_nickname", cleanName.take(18))
            .apply()
        return ensureInitialized(app)
    }

    fun createOrUpdateEncryptedAccount(
        context: Context,
        rawHandle: String,
        displayName: String,
        passphrase: String,
        avatarColorHex: String = "#D71921"
    ): Result<UserProfileState> {
        val handle = normalizeHandle(rawHandle)
        if (handle.length < 3) {
            return Result.failure(IllegalArgumentException("Username handle must be at least 3 characters"))
        }
        if (passphrase.length < 4) {
            return Result.failure(IllegalArgumentException("Password must be at least 4 characters"))
        }
        val cleanDisplay = displayName.trim().ifBlank { handle }.take(24)
        val app = context.applicationContext
        return runCatching {
            val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            vp.edit()
                .putString(KEY_MODE, "account")
                .putString(KEY_HANDLE, handle)
                .putString(KEY_DISPLAY_NAME, cleanDisplay)
                .putString(KEY_AVATAR_COLOR, avatarColorHex)
                .putBoolean(KEY_ONBOARDED, true)
                .apply()
            app.getSharedPreferences(PREFS_MUSIC, Context.MODE_PRIVATE).edit()
                .putString("party_nickname", cleanDisplay.take(18))
                .apply()

            val payload = collectAppVaultSnapshot(app, handle, cleanDisplay, avatarColorHex)
            val salt = randomBytes(16)
            val key = deriveAesKey(passphrase, salt)
            unlockedSessionKey = key
            val envelope = encryptEnvelopeWithKey(payload.toString(), handle, salt, key)

            val envKey = KEY_VAULT_ENVELOPE_PREFIX + sha256Hex(handle).take(20)
            vp.edit()
                .putString(envKey, envelope)
                .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                .apply()
            runCatching { vaultFileForHandle(app, handle).writeText(envelope) }
            ensureInitialized(app)
        }
    }

    fun loginEncryptedAccount(
        context: Context,
        rawHandle: String,
        passphrase: String
    ): Result<UserProfileState> {
        val handle = normalizeHandle(rawHandle)
        if (handle.length < 3 || passphrase.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter username and password"))
        }
        val app = context.applicationContext
        return runCatching {
            val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            val envKey = KEY_VAULT_ENVELOPE_PREFIX + sha256Hex(handle).take(20)
            val rawEnvelope = vp.getString(envKey, null)
                ?: vaultFileForHandle(app, handle).takeIf { it.exists() }?.readText()
                ?: error("No encrypted vault found on this device for @$handle. Sign up or import a .dotvault / Private Gist.")

            val envObj = JSONObject(rawEnvelope)
            val salt = b64Decode(envObj.getString("salt"))
            val key = deriveAesKey(passphrase, salt)
            val plain = decryptEnvelopeWithKey(envObj, key)
            val snap = JSONObject(plain)
            applyRestoredVaultSnapshot(app, snap, handle)
            unlockedSessionKey = key
            ensureInitialized(app)
        }
    }

    fun saveUnlockedAccountVaultNow(context: Context): Boolean {
        val app = context.applicationContext
        val cur = ensureInitialized(app)
        if (cur.isGuest || cur.handle.isBlank()) return false
        val key = unlockedSessionKey ?: return false
        return runCatching {
            val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            val envKey = KEY_VAULT_ENVELOPE_PREFIX + sha256Hex(cur.handle).take(20)
            val existingSalt = runCatching {
                val raw = vp.getString(envKey, null)
                if (!raw.isNullOrBlank()) b64Decode(JSONObject(raw).getString("salt")) else null
            }.getOrNull() ?: randomBytes(16)
            val payload = collectAppVaultSnapshot(app, cur.handle, cur.displayName, cur.avatarColorHex)
            val envelope = encryptEnvelopeWithKey(payload.toString(), cur.handle, existingSalt, key)
            vp.edit()
                .putString(envKey, envelope)
                .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                .apply()
            runCatching { vaultFileForHandle(app, cur.handle).writeText(envelope) }
            ensureInitialized(app)
            true
        }.getOrDefault(false)
    }

    fun exportEncryptedVaultJson(context: Context, passphrase: String? = null): Result<String> {
        val app = context.applicationContext
        val cur = ensureInitialized(app)
        val handle = cur.handle.ifBlank { normalizeHandle(cur.displayName).ifBlank { "guest" } }
        return runCatching {
            val snap = collectAppVaultSnapshot(app, handle, cur.displayName, cur.avatarColorHex).toString()
            if (!passphrase.isNullOrBlank()) {
                val salt = randomBytes(16)
                val key = deriveAesKey(passphrase, salt)
                encryptEnvelopeWithKey(snap, handle, salt, key)
            } else {
                val key = unlockedSessionKey
                val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
                val envKey = KEY_VAULT_ENVELOPE_PREFIX + sha256Hex(handle).take(20)
                val existing = vp.getString(envKey, null)
                if (key != null && !existing.isNullOrBlank()) {
                    val salt = b64Decode(JSONObject(existing).getString("salt"))
                    encryptEnvelopeWithKey(snap, handle, salt, key)
                } else {
                    error("Enter your encryption password to export a portable .dotvault backup")
                }
            }
        }
    }

    fun importEncryptedVaultJson(
        context: Context,
        envelopeJson: String,
        passphrase: String
    ): Result<UserProfileState> {
        val app = context.applicationContext
        return runCatching {
            val envObj = JSONObject(envelopeJson.trim())
            val handle = normalizeHandle(envObj.optString("handle", "user"))
            val salt = b64Decode(envObj.getString("salt"))
            val key = deriveAesKey(passphrase, salt)
            val plain = decryptEnvelopeWithKey(envObj, key)
            val snap = JSONObject(plain)
            val finalHandle = normalizeHandle(snap.optString("handle", handle)).ifBlank { "user" }
            val envKey = KEY_VAULT_ENVELOPE_PREFIX + sha256Hex(finalHandle).take(20)
            app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODE, "account")
                .putString(KEY_HANDLE, finalHandle)
                .putString(envKey, envelopeJson.trim())
                .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                .putBoolean(KEY_ONBOARDED, true)
                .apply()
            applyRestoredVaultSnapshot(app, snap, finalHandle)
            runCatching { vaultFileForHandle(app, finalHandle).writeText(envelopeJson.trim()) }
            unlockedSessionKey = key
            ensureInitialized(app)
        }
    }

    fun lockOrSwitchToGuest(context: Context): UserProfileState {
        val app = context.applicationContext
        val cur = ensureInitialized(app)
        unlockedSessionKey = null
        app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, "guest")
            .apply()
        return setGuestProfile(app, cur.displayName, cur.avatarColorHex)
    }

    suspend fun syncEncryptedVaultToPrivateGist(
        context: Context,
        githubTokenRaw: String,
        passphrase: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val token = githubTokenRaw.trim()
        if (token.length < 12) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid GitHub Personal Access Token (gist scope)"))
        }
        val exported = exportEncryptedVaultJson(app, passphrase)
        if (exported.isFailure) return@withContext Result.failure(exported.exceptionOrNull()!!)
        val envelope = exported.getOrThrow()

        runCatching {
            val vp = app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE)
            val existingGistId = vp.getString(KEY_GIST_ID, "").orEmpty()
            val bodyJson = JSONObject().apply {
                put("description", "DotMelo Zero-Knowledge Encrypted Account Vault")
                put("public", false)
                put("files", JSONObject().apply {
                    put("dotmelo-vault.dotvault", JSONObject().apply {
                        put("content", envelope)
                    })
                })
            }.toString()

            val targetUrl = if (existingGistId.isNotBlank()) {
                "https://api.github.com/gists/$existingGistId"
            } else {
                "https://api.github.com/gists"
            }
            val rb = Request.Builder()
                .url(targetUrl)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DotMelo-Android")
            if (existingGistId.isNotBlank()) {
                rb.patch(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            } else {
                rb.post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            }
            NetClient.httpClient.newCall(rb.build()).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("GitHub Gist sync failed (${resp.code})")
                }
                val id = JSONObject(respStr).optString("id", existingGistId)
                val encTok = encryptDeviceLocalSecret(passphrase, token)
                vp.edit()
                    .putString(KEY_GIST_ID, id)
                    .putString(KEY_CLOUD_TOKEN_ENC, encTok)
                    .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                    .apply()
                ensureInitialized(app)
                id
            }
        }
    }

    suspend fun restoreEncryptedVaultFromPrivateGist(
        context: Context,
        gistIdRaw: String,
        passphrase: String,
        githubTokenRaw: String = ""
    ): Result<UserProfileState> = withContext(Dispatchers.IO) {
        val gistId = gistIdRaw.trim().substringAfterLast("/").trim()
        if (gistId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a valid Gist ID or Gist URL"))
        runCatching {
            val rb = Request.Builder()
                .url("https://api.github.com/gists/$gistId")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DotMelo-Android")
            if (githubTokenRaw.isNotBlank()) {
                rb.header("Authorization", "Bearer ${githubTokenRaw.trim()}")
            }
            val envelope = NetClient.httpClient.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) error("Could not read Gist (${resp.code})")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val files = obj.getJSONObject("files")
                files.optJSONObject("dotmelo-vault.dotvault")?.optString("content").orEmpty()
            }
            if (envelope.isBlank()) error("No dotmelo-vault.dotvault file found inside Gist")
            val imported = importEncryptedVaultJson(context, envelope, passphrase).getOrThrow()
            context.applicationContext.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE).edit()
                .putString(KEY_GIST_ID, gistId)
                .apply()
            ensureInitialized(context)
            imported
        }
    }

    // ====================== PURE CRYPTO (ANDROID + JVM TESTABLE) ======================

    fun normalizeHandle(raw: String): String =
        raw.trim().lowercase().removePrefix("@").replace(Regex("[^a-z0-9_.-]"), "")

    fun encryptTextForPassword(plainText: String, handle: String, password: String): String {
        val cleanHandle = normalizeHandle(handle).ifBlank { "user" }
        val salt = randomBytes(16)
        val key = deriveAesKey(password, salt)
        return encryptEnvelopeWithKey(plainText, cleanHandle, salt, key)
    }

    fun decryptTextWithPassword(envelopeJson: String, password: String): String {
        val envObj = JSONObject(envelopeJson)
        val salt = b64Decode(envObj.getString("salt"))
        val key = deriveAesKey(password, salt)
        return decryptEnvelopeWithKey(envObj, key)
    }

    private fun deriveAesKey(password: String, salt: ByteArray): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, KDF_ITERATIONS, 256)
        return factory.generateSecret(spec).encoded
    }

    private fun encryptEnvelopeWithKey(
        plainText: String,
        handle: String,
        salt: ByteArray,
        keyBytes: ByteArray
    ): String {
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("v", 1)
            put("alg", "PBKDF2-SHA256-AES256-GCM")
            put("iter", KDF_ITERATIONS)
            put("handle", handle)
            put("salt", b64Encode(salt))
            put("iv", b64Encode(iv))
            put("cipher", b64Encode(ciphertext))
            put("updatedAt", System.currentTimeMillis())
        }.toString()
    }

    private fun decryptEnvelopeWithKey(envObj: JSONObject, keyBytes: ByteArray): String {
        val iv = b64Decode(envObj.getString("iv"))
        val ciphertext = b64Decode(envObj.getString("cipher"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun encryptDeviceLocalSecret(passphrase: String, secret: String): String {
        val salt = randomBytes(16)
        val key = deriveAesKey(passphrase, salt)
        return encryptEnvelopeWithKey(secret, "token", salt, key)
    }

    private fun vaultFileForHandle(app: Context, handle: String): File {
        val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, "dotmelo_vault").apply { mkdirs() }
        val safeName = handle.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "user" }
        return File(dir, "$safeName.dotvault")
    }

    private fun collectAppVaultSnapshot(
        app: Context,
        handle: String,
        displayName: String,
        avatarColorHex: String
    ): JSONObject {
        val mp = app.getSharedPreferences(PREFS_MUSIC, Context.MODE_PRIVATE)
        return JSONObject().apply {
            put("schema", 1)
            put("handle", handle)
            put("displayName", displayName)
            put("avatarColor", avatarColorHex)
            put("appearanceMode", MusicThemeManager.getAppearanceMode(app))
            put("homeLayout", MusicThemeManager.getHomeLayout(app))
            put("seekbarStyle", MusicThemeManager.getSeekBarStyle(app))
            put("bottomStyle", MusicThemeManager.getMusicBottomStyle(app))
            put("languages", JSONArray(MusicThemeManager.getMusicLanguages(app).toList()))
            put("likedJson", mp.getString("liked_songs_json", "[]") ?: "[]")
            put("recentJson", mp.getString("recent_songs_json", "[]") ?: "[]")
            put("playlistsJson", mp.getString("user_playlists_json_v1", "[]") ?: "[]")
            put("artistsJson", mp.getString("followed_artists_json_v1", "[]") ?: "[]")
            put("searchHistoryJson", mp.getString("search_history_json_v1", "[]") ?: "[]")
            put("updatedAt", System.currentTimeMillis())
        }
    }

    private fun applyRestoredVaultSnapshot(app: Context, snap: JSONObject, handle: String) {
        val display = snap.optString("displayName", handle).ifBlank { handle }.take(24)
        val avatar = snap.optString("avatarColor", "#D71921").ifBlank { "#D71921" }
        app.getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, "account")
            .putString(KEY_HANDLE, handle)
            .putString(KEY_DISPLAY_NAME, display)
            .putString(KEY_AVATAR_COLOR, avatar)
            .putBoolean(KEY_ONBOARDED, true)
            .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
            .apply()

        val mpEdit = app.getSharedPreferences(PREFS_MUSIC, Context.MODE_PRIVATE).edit()
            .putString("party_nickname", display.take(18))
        snap.optString("likedJson").takeIf { it.startsWith("[") }?.let { mpEdit.putString("liked_songs_json", it) }
        snap.optString("recentJson").takeIf { it.startsWith("[") }?.let { mpEdit.putString("recent_songs_json", it) }
        snap.optString("playlistsJson").takeIf { it.startsWith("[") }?.let { mpEdit.putString("user_playlists_json_v1", it) }
        snap.optString("artistsJson").takeIf { it.startsWith("[") }?.let { mpEdit.putString("followed_artists_json_v1", it) }
        snap.optString("searchHistoryJson").takeIf { it.startsWith("[") }?.let { mpEdit.putString("search_history_json_v1", it) }
        mpEdit.apply()

        snap.optString("appearanceMode").takeIf { it.isNotBlank() }?.let { MusicThemeManager.setAppearanceMode(app, it) }
        snap.optString("homeLayout").takeIf { it.isNotBlank() }?.let { MusicThemeManager.setHomeLayout(app, it) }
        snap.optString("seekbarStyle").takeIf { it.isNotBlank() }?.let { MusicThemeManager.setSeekBarStyle(app, it) }
        snap.optString("bottomStyle").takeIf { it.isNotBlank() }?.let { MusicThemeManager.setMusicBottomStyle(app, it) }
        snap.optJSONArray("languages")?.let { arr ->
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { set.add(it) }
            if (set.isNotEmpty()) MusicThemeManager.setMusicLanguages(app, set)
        }

        MusicPlayerController.reloadFromPrefs(app)
        MusicLibraryStore.reloadFromPrefs(app)
    }

    private fun randomBytes(len: Int): ByteArray = ByteArray(len).also { SecureRandom().nextBytes(it) }

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun b64Encode(bytes: ByteArray): String {
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i++].toInt() and 0xFF
            val has1 = i < bytes.size
            val b1 = if (has1) bytes[i++].toInt() and 0xFF else 0
            val has2 = i < bytes.size
            val b2 = if (has2) bytes[i++].toInt() and 0xFF else 0
            val triplet = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(B64_ALPHABET[(triplet shr 18) and 0x3F])
            sb.append(B64_ALPHABET[(triplet shr 12) and 0x3F])
            sb.append(if (has1) B64_ALPHABET[(triplet shr 6) and 0x3F] else '=')
            sb.append(if (has2) B64_ALPHABET[triplet and 0x3F] else '=')
        }
        return sb.toString()
    }

    private fun b64Decode(str: String): ByteArray {
        val clean = str.filter { it == '=' || B64_ALPHABET.indexOf(it) >= 0 }
        if (clean.isEmpty()) return ByteArray(0)
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var i = 0
        while (i + 3 < clean.length) {
            val c0 = B64_ALPHABET.indexOf(clean[i++]).coerceAtLeast(0)
            val c1 = B64_ALPHABET.indexOf(clean[i++]).coerceAtLeast(0)
            val ch2 = clean[i++]
            val ch3 = clean[i++]
            val c2 = if (ch2 == '=') 0 else B64_ALPHABET.indexOf(ch2).coerceAtLeast(0)
            val c3 = if (ch3 == '=') 0 else B64_ALPHABET.indexOf(ch3).coerceAtLeast(0)
            val t = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out.add(((t shr 16) and 0xFF).toByte())
            if (ch2 != '=') out.add(((t shr 8) and 0xFF).toByte())
            if (ch3 != '=') out.add((t and 0xFF).toByte())
        }
        return out.toByteArray()
    }
}
