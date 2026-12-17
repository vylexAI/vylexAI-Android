package com.vylexai.app.data.app

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.appDataStore by preferencesDataStore("vylex_app")
private val ONBOARDED_KEY = booleanPreferencesKey("onboarded")

/** Remembers that splash / onboarding / device scan were shown once (VYLEX-29). */
@Singleton
class FirstRunStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    suspend fun isOnboarded(): Boolean = context.appDataStore.data.first()[ONBOARDED_KEY] ?: false

    suspend fun markOnboarded() {
        context.appDataStore.edit { it[ONBOARDED_KEY] = true }
    }
}
