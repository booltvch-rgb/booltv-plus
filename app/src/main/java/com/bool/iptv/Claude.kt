package com.bool.iptv

import org.json.JSONArray
import org.json.JSONObject

object Claude {
    fun json(cfg: Config, prompt: String, maxTokens: Int = 4000): JSONObject {
        val body = JSONObject()
            .put("model", cfg.anthropicModel.ifBlank { "claude-haiku-5-5" })
            .put("max_tokens", maxTokens)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val res = JSONObject(Net.post("https://api.anthropic.com/v1/messages", body.toString(),
            mapOf("x-api-key" to cfg.anthropicKey, "anthropic-version" to "2023-06-01")))
        val content = res.optJSONArray("content") ?: JSONArray()
        val text = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            .filter { it.str("type") == "text" }.joinToString("") { it.str("text") }
            .replace(Regex("```(?:json)?"), "")
        val s = text.indexOf('{')
        val e = text.lastIndexOf('}')
        require(s >= 0 && e > s) { "Claude לא החזיר JSON" }
        return JSONObject(text.substring(s, e + 1))
    }
}

object Prompts {
    const val IDENT = """You match IPTV playlist channel names to real TV channels.
For each input string return: the channel's official name as listed in the iptv-org channel database
(e.g. "Kan 11", "Channel 13", "beIN Sports 1", "BBC One"), its ISO 3166-1 alpha-2 country code,
up to 3 alternative official names, and kind: "channel", "separator" (header lines like "##### SPORTS #####") or "unknown".
Ignore quality tags (HD, FHD, 4K), timeshift markers and provider prefixes such as "IL:" or "|AR|".
Keep channel numbers exactly as in the input. If you are not sure which real channel it is, return "name": null.
Reply with JSON only:
{"results":[{"input":"...","name":"...","country":"IL","alt":["..."],"kind":"channel"}]}
Input:
"""

    fun catArt(kind: String, genres: String) = """You classify IPTV $kind category names (Hebrew, Arabic or English, often with prefixes like "VOD |" or "IL:").
For each name return:
- genre: exactly one of [$genres], the one that best describes what the category contains
  (use GENERAL for country or broadcaster bundles with mixed content, ADULT for adult content)
- country: ISO 3166-1 alpha-2 code of the country the category belongs to, or null if none or only a language (e.g. "Arabic" -> null)
- brand: if the category is named after a broadcaster, network or streaming service (e.g. "beIN SPORTS", "OSN", "Netflix", "Disney+"),
  its official English name as on Wikipedia; otherwise null
Reply with JSON only:
{"results":[{"input":"...","genre":"FOOTBALL","country":"IL","brand":null}]}
Categories:
"""

    fun cat(kind: String) = """You choose illustrative images for IPTV $kind categories.
For each category name (may be Hebrew, Arabic or English, with provider prefixes like "VOD |" or "IL:"),
give a short English Wikipedia search query (2-5 words) whose article lead image would illustrate the category:
a genre ("Action film"), a sport ("Association football"), a national cinema ("Cinema of Israel"), a broadcaster, etc.
Use null for adult content. Reply with JSON only:
{"results":[{"input":"...","q":"..."}]}
Categories:
"""
}
