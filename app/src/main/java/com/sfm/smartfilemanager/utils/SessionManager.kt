package com.sfm.smartfilemanager.utils

import android.content.Context
import android.content.SharedPreferences

class SessionManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        "upload_sessions",
        Context.MODE_PRIVATE
    )

    fun saveSession(fileId: String, uploadId: String, offset: Long) {
        prefs.edit().apply {
            putString("${fileId}_uploadId", uploadId)
            putLong("${fileId}_offset", offset)
            apply()
        }
    }

    fun getSession(fileId: String): Pair<String?, Long> {
        val uploadId = prefs.getString("${fileId}_uploadId", null)
        val offset = prefs.getLong("${fileId}_offset", 0L)
        return Pair(uploadId, offset)
    }

    fun clearSession(fileId: String) {
        prefs.edit().apply {
            remove("${fileId}_uploadId")
            remove("${fileId}_offset")
            apply()
        }
    }
}