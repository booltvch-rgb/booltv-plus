package com.bool.iptv

import org.json.JSONArray
import org.json.JSONObject

internal object SettingsSnapshot {
    fun snapshot(c: Config, favorites: List<String>, hidden: Set<String>, hiddenChannels: Set<String>, group: Boolean) = JSONObject()
        .put("v", 2)
        .put("server", c.server).put("username", c.username).put("password", c.password)
        .put("backups", JSONArray(c.backupServers)).put("lang", c.lang)
        .put("place", c.place?.let { Prefs.placeJson(it) } ?: JSONObject.NULL)
        .put("osKey", c.osKey).put("osUser", c.osUser).put("osPass", c.osPass).put("subLangs", c.subLangs)
        .put("playlists", Playlist.listJson(c.playlists)).put("xmltv", JSONArray(c.xmltvUrls)).put("provXmltv", c.useProviderXmltv).put("news", c.newsOn)
        .put("favorites", JSONArray(favorites)).put("hidden", JSONArray(hidden.sorted())).put("hiddenChannels", JSONArray(hiddenChannels.sorted())).put("group", group)

    fun hiddenChannels(o: JSONObject): Set<String> =
        o.optJSONArray("hiddenChannels")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()

    fun apply(o: JSONObject, base: Config): Triple<Config, List<String>, Set<String>> {
        fun arr(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val c = base.copy(
            server = o.str("server"), username = o.str("username"),
            password = o.str("password"), backupServers = arr("backups"),
            lang = o.str("lang"), place = o.optJSONObject("place")?.let { Prefs.placeFrom(it.toString()) },
            osKey = o.str("osKey"), osUser = o.str("osUser"), osPass = o.str("osPass"), subLangs = o.str("subLangs"),
            xmltvUrls = arr("xmltv"), playlists = o.optJSONArray("playlists")?.let { Playlist.listFrom(it.toString()) } ?: base.playlists, useProviderXmltv = o.optBoolean("provXmltv"), newsOn = o.optBoolean("news", true),
        )
        return Triple(c, arr("favorites"), arr("hidden").toSet())
    }
}
