package com.inkleaf.reader.data.local

import android.content.Context
import android.content.SharedPreferences
import com.inkleaf.reader.model.UpdateSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists in-app update settings, optional GitHub mirror prefix, auto-check cooldown,
 * and ignored release versions.
 */
class UpdatePreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<UpdateSettings> = _settings.asStateFlow()

    fun updateAutoCheckOnLaunch(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK_ON_LAUNCH, enabled).apply()
        _settings.value = _settings.value.copy(autoCheckOnLaunch = enabled)
    }

    fun updateMirrorPrefix(prefix: String) {
        val cleaned = prefix.trim()
        prefs.edit().putString(KEY_MIRROR_PREFIX, cleaned).apply()
        _settings.value = _settings.value.copy(mirrorPrefix = cleaned)
    }

    fun getLastAutoCheckAt(): Long = prefs.getLong(KEY_LAST_AUTO_CHECK_AT, 0L)

    fun markAutoChecked(timestampMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_AUTO_CHECK_AT, timestampMs).apply()
    }

    fun getIgnoredVersion(): String? = prefs.getString(KEY_IGNORED_VERSION, null)

    fun setIgnoredVersion(versionName: String?) {
        prefs.edit().apply {
            if (versionName.isNullOrBlank()) {
                remove(KEY_IGNORED_VERSION)
            } else {
                putString(KEY_IGNORED_VERSION, versionName.trim())
            }
        }.apply()
    }

    private fun loadSettings(): UpdateSettings {
        return UpdateSettings(
            autoCheckOnLaunch = prefs.getBoolean(KEY_AUTO_CHECK_ON_LAUNCH, true),
            mirrorPrefix = prefs.getString(KEY_MIRROR_PREFIX, "").orEmpty().trim()
        )
    }

    companion object {
        private const val PREFS_NAME = "app_update_preferences"
        private const val KEY_AUTO_CHECK_ON_LAUNCH = "auto_check_on_launch"
        private const val KEY_MIRROR_PREFIX = "mirror_prefix"
        private const val KEY_LAST_AUTO_CHECK_AT = "last_auto_check_at"
        private const val KEY_IGNORED_VERSION = "ignored_version"
    }
}
