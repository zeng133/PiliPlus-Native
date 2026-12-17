package com.zeng133.piliplus.nativeapp.account

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Persistent account slots; each account owns an independent cookie set. */
class AccountSessionStore(context: Context) {
    data class Session(
        val id: String,
        val cookies: Map<String, String>,
        val accessKey: String?,
        val csrf: String?,
        val buvid: String?,
        val loggedIn: Boolean,
        val refresh: String? = null,
        val accountTypes: List<Int> = emptyList(),
    )

    private val prefs = context.applicationContext.getSharedPreferences("native_account_sessions", Context.MODE_PRIVATE)
    private val lock = Any()

    fun accountIds(): List<String> = synchronized(lock) {
        val raw = prefs.getString(KEY_IDS, null) ?: return@synchronized emptyList()
        runCatching {
            val json = JSONArray(raw)
            (0 until json.length()).map { json.getString(it) }.filterNot { it == ANONYMOUS_ID }
        }.getOrDefault(emptyList())
    }

    fun activeAccountId(): String? = prefs.getString(KEY_ACTIVE, null)
    fun setActiveAccount(id: String?) { prefs.edit().putString(KEY_ACTIVE, id).apply() }

    fun get(id: String? = activeAccountId()): Session {
        if (id.isNullOrBlank()) return anonymous()
        val raw = prefs.getString(ACCOUNT_PREFIX + id, null) ?: return Session(id, emptyMap(), null, null, null, false)
        return runCatching {
            val json = JSONObject(raw)
            val cookieJson = json.optJSONObject("cookies") ?: JSONObject()
            val cookies = buildMap {
                val keys = cookieJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, cookieJson.optString(key))
                }
            }
            Session(
                id = id,
                cookies = cookies,
                accessKey = json.optString("accessKey").takeIf(String::isNotBlank),
                csrf = json.optString("csrf").takeIf(String::isNotBlank),
                buvid = json.optString("buvid").takeIf(String::isNotBlank),
                loggedIn = json.optBoolean("loggedIn", !cookies["SESSDATA"].isNullOrBlank()),
                refresh = json.optString("refresh").takeIf { it.isNotBlank() && it != "null" },
                accountTypes = json.optJSONArray("type")?.let { types ->
                    (0 until types.length()).map { types.optInt(it) }
                }.orEmpty(),
            )
        }.getOrElse { anonymous() }
    }

    fun saveCookieValues(id: String, values: Map<String, String>) {
        synchronized(lock) {
            val old = get(id)
            save(old.copy(cookies = values, loggedIn = !values["SESSDATA"].isNullOrBlank()))
        }
    }

    fun save(session: Session) {
        synchronized(lock) {
            val cookies = JSONObject()
            session.cookies.forEach { (key, value) -> cookies.put(key, value) }
            val json = JSONObject()
                .put("cookies", cookies)
                .put("accessKey", session.accessKey ?: "")
                .put("csrf", session.csrf ?: "")
                .put("buvid", session.buvid ?: "")
                .put("loggedIn", session.loggedIn)
                .put("refresh", session.refresh ?: JSONObject.NULL)
                .put("type", JSONArray(session.accountTypes))
            val ids = accountIds().toMutableSet()
            if (session.id != ANONYMOUS_ID) ids.add(session.id)
            prefs.edit()
                .putString(ACCOUNT_PREFIX + session.id, json.toString())
                .putString(KEY_IDS, JSONArray(ids.toList()).toString())
                .apply()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            val ids = accountIds().filterNot { it == id }
            val editor = prefs.edit().remove(ACCOUNT_PREFIX + id).putString(KEY_IDS, JSONArray(ids).toString())
            if (activeAccountId() == id) editor.remove(KEY_ACTIVE)
            editor.apply()
        }
    }

    private fun anonymous() = Session(ANONYMOUS_ID, emptyMap(), null, null, null, false)

    companion object {
        const val ANONYMOUS_ID = "anonymous"
        private const val KEY_IDS = "account_ids"
        private const val KEY_ACTIVE = "active_account"
        private const val ACCOUNT_PREFIX = "account_"
    }
}
