package com.floatingsnap.app

import android.content.Context

object AppPrefs {
    private const val PREF_NAME = "floating_snap_prefs"
    private const val KEY_RECORD_AUDIO = "record_audio"

    fun isRecordAudioEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RECORD_AUDIO, true)
    }

    fun setRecordAudioEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RECORD_AUDIO, enabled)
            .apply()
    }
}
