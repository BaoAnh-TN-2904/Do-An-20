package com.example.doan20.network

import android.content.Context
import com.example.doan20.BuildConfig
import com.example.doan20.model.UserModel
import org.json.JSONObject

object SessionManager {
    private const val PREF_NAME = "doan20_session"
    private const val KEY_TOKEN = "jwt_token"
    private const val KEY_USER = "user_json"
    private const val KEY_SERVER_URL = "server_base_url"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun saveSession(context: Context, token: String, user: UserModel) {
        prefs(context).edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER, user.toJson().toString())
            .apply()
    }

    fun updateCachedUser(context: Context, user: UserModel) {
        prefs(context).edit()
            .putString(KEY_USER, user.toJson().toString())
            .apply()
    }

    fun getToken(context: Context): String {
        return prefs(context).getString(KEY_TOKEN, "").orEmpty()
    }

    fun getCurrentUser(context: Context): UserModel? {
        val raw = prefs(context).getString(KEY_USER, null) ?: return null
        return try {
            UserModel.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    fun isLoggedIn(context: Context): Boolean {
        return getToken(context).isNotBlank() && getCurrentUser(context) != null
    }

    fun clear(context: Context) {
        prefs(context).edit()
            .remove(KEY_TOKEN)
            .remove(KEY_USER)
            .apply()
    }

    fun getServerBaseUrl(context: Context): String {
        val saved = prefs(context).getString(KEY_SERVER_URL, "")?.trim()?.trimEnd('/')
        return if (!saved.isNullOrBlank()) saved else BuildConfig.SERVER_BASE_URL.trimEnd('/')
    }

    fun setServerBaseUrl(context: Context, url: String) {
        val clean = url.trim().trimEnd('/')
        val editor = prefs(context).edit()
        if (clean.isBlank()) {
            editor.remove(KEY_SERVER_URL)
        } else {
            editor.putString(KEY_SERVER_URL, clean)
        }
        editor.apply()
    }
}
