package com.vylexai.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Encrypted on-device JWT store. Backed by `EncryptedSharedPreferences` so the
 * token is wrapped with a key held in the Android Keystore — not world-readable.
 *
 * [signedIn] is observable so the dashboard, wallet, settings and the worker all
 * react the moment the coordinator rejects the token (VYLEX-23).
 */
@Singleton
class AuthTokenStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREF_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val signedInState: MutableStateFlow<Boolean> by lazy {
        MutableStateFlow(!get().isNullOrBlank())
    }

    /** `true` while a token is on file. Flips to `false` on sign-out or a rejected token. */
    val signedIn: StateFlow<Boolean> get() = signedInState.asStateFlow()

    @Synchronized
    fun save(token: String) {
        prefs.edit().putString(KEY_TOKEN, token).apply()
        signedInState.value = true
    }

    fun get(): String? = prefs.getString(KEY_TOKEN, null)

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_TOKEN).apply()
        signedInState.value = false
    }

    /**
     * The coordinator answered 401 to a request that carried [rejectedToken]. Drops the
     * token only if it is still the one on file, so a late 401 for an old token can't sign
     * out a fresh login. Returns `true` if this signed the user out.
     */
    @Synchronized
    fun expire(rejectedToken: String): Boolean {
        if (get() != rejectedToken) return false
        clear()
        return true
    }

    fun isAuthenticated(): Boolean = !get().isNullOrBlank()

    /** The account (`sub` claim) of the stored token, or `null` when signed out. */
    fun subject(): String? = JwtClaims.subject(get())

    private companion object {
        const val PREF_FILE = "vylex_auth"
        const val KEY_TOKEN = "jwt"
    }
}
