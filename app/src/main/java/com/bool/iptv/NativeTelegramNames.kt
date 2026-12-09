package com.bool.iptv

internal object NativeTelegramNames {
    private val episodePattern = Regex("(?i)\\bS(\\d{1,2})[ ._-]*E(\\d{1,3})\\b|\\b(\\d{1,2})x(\\d{1,3})\\b|עונה\\s*(\\d{1,2})\\s*פרק\\s*(\\d{1,3})")
    internal fun classify(raw: String): Triple<String, Int, Int> {
        val s = raw.replace(Regex("(?i)\\.(mp4|mkv|avi|mov|webm|m4v|ts)$"), "").replace('_', ' ').trim().take(240)
        val m = episodePattern.find(s) ?: return Triple("", 0, 0)
        val season = (m.groupValues[1].ifBlank { m.groupValues[3] }.ifBlank { m.groupValues[5] }).toIntOrNull() ?: 0
        val episode = (m.groupValues[2].ifBlank { m.groupValues[4] }.ifBlank { m.groupValues[6] }).toIntOrNull() ?: 0
        val name = s.substring(0, m.range.first).replace('.', ' ').trim(' ', '-', '_', '.')
        return if (name.isBlank() || episode <= 0) Triple("", 0, 0) else Triple(name, season, episode)
    }
}
