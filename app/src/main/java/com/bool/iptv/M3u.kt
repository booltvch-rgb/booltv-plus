package com.bool.iptv

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.InputStream

/**
 * Reads an M3U / M3U Plus playlist as a stream (lists of providers can have hundreds of thousands of lines).
 * Live channels become categories by group-title; movies and series episodes (/movie/, /series/ or video files)
 * become movie categories.
 */
object M3u {
    data class Result(
        val liveCats: List<Category>, val live: Map<String, MutableList<Channel>>,
        val vodCats: List<Category>, val vod: Map<String, MutableList<VodItem>>, val epg: String?,
    )

    private val attrRe = Regex("""([\w-]+)="([^"]*)"""")
    private val videoFile = Regex("""\.(mp4|mkv|avi|mov|m4v|wmv|flv)(\?|$)""", RegexOption.IGNORE_CASE)

    internal fun entryTitle(line: String): String {
        var quoted = false
        for ((index, char) in line.withIndex()) {
            if (char == '"') quoted = !quoted
            else if (char == ',' && !quoted) return line.substring(index + 1).trim()
        }
        return ""
    }

    fun load(idx: Int, p: Playlist): Result = Net.stream(p.m3uUrl(), mapOf("User-Agent" to Net.PLAYER_UA)) { ins ->
        parse(idx, p.name, ins)
    }

    internal fun parse(idx: Int, name: String, ins: InputStream): Result {
        val prefix = "pl$idx"
        val liveCats = LinkedHashMap<String, Category>()
        val vodCats = LinkedHashMap<String, Category>()
        val live = HashMap<String, MutableList<Channel>>()
        val vod = HashMap<String, MutableList<VodItem>>()
        var epg: String? = null
        var attrs: Map<String, String>? = null
        var title = ""
        var headers = HashMap<String, String>()
        var n = 0
        val label = name.ifBlank { tr("רשימה {0}", "Playlist {0}", idx + 1) }
        BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 64 * 1024).forEachLine { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXTM3U") -> epg = attrRe.findAll(line).firstOrNull { it.groupValues[1] == "x-tvg-url" || it.groupValues[1] == "url-tvg" }
                    ?.groupValues?.get(2)?.split(',')?.firstOrNull()?.trim()
                line.startsWith("#EXTINF") -> {
                    attrs = attrRe.findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
                    title = entryTitle(line)
                    headers = HashMap()
                }
                line.startsWith("#EXTVLCOPT:http-referrer=") -> headers["Referer"] = line.substringAfter("=")
                line.startsWith("#EXTVLCOPT:http-user-agent=") -> headers["User-Agent"] = line.substringAfter("=")
                line.isNotEmpty() && !line.startsWith("#") && attrs != null -> {
                    val a = attrs!!
                    attrs = null
                    n++
                    val group = a["group-title"].orEmpty().ifBlank { tr("כללי", "General") }
                    val name = a["tvg-name"]?.ifBlank { null } ?: title
                    val isVod = line.contains("/movie/") || line.contains("/series/") || videoFile.containsMatchIn(line)
                    if (isVod) {
                        val id = "$prefix:v:${group.hashCode()}"
                        vodCats.getOrPut(id) { Category(id, "$label · $group") }
                        vod.getOrPut(id) { mutableListOf() }.add(VodItem("$prefix:$n", name, a["tvg-logo"].orEmpty(), "", "", a["year"].orEmpty(),
                            line.contains("/series/") || isEpisodeTitle(name), src = "m3u", url = line,
                            desc = a["tvg-description"] ?: a["description"].orEmpty(),
                            tmdb = a["tmdb-id"].orEmpty(), imdb = a["imdb-id"].orEmpty()))
                    } else {
                        val id = "$prefix:l:${group.hashCode()}"
                        liveCats.getOrPut(id) { Category(id, "$label · $group") }
                        live.getOrPut(id) { mutableListOf() }.add(Channel("$prefix:${line.hashCode()}", name, a["tvg-logo"].orEmpty(),
                            a["tvg-id"].orEmpty(), listOf(id), a["tvg-chno"]?.toIntOrNull() ?: n, urls = listOf(line), headers = headers,
                            radio = a["radio"] == "true", group = group))
                    }
                }
            }
        }
        return Result(liveCats.values.toList(), live, vodCats.values.toList(), vod, epg)
    }
}
