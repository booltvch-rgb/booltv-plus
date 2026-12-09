package com.bool.iptv

internal object ChannelGroups {
    private val quality = Regex(
        """(?<![\p{L}\p{N}])(?:(?:f?hd|uhd|qhd|sd)[+]?|hq|lq|[248]k|[0-9]{3,4}(?:p[0-9]{0,2}|i)|[0-9]{2}fps|hevc|h\.?26[45]|av1|hdr10[+]?|hdr|dolby vision|backup|bkp)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val separators = Regex("""[^\p{L}\p{N}+]+""")
    private val qualifiers = Regex("""[\[(]([\p{L}\p{N}+ ]+)[\])]""")

    fun key(name: String): String {
        val raw = Names.splitPrefix(name).second.lowercase(java.util.Locale.ROOT)
        val withoutDecoratedQuality = qualifiers.replace(raw) { token ->
            if (token.groupValues[1].replace(quality, "").isBlank()) " " else token.value
        }
        return separators.replace(withoutDecoratedQuality.replace(quality, " "), " ").trim()
    }

    fun build(channels: List<Channel>, enabled: Boolean): List<List<Channel>> {
        if (!enabled) return channels.map(::listOf)
        // Explicit countries keep two identically named but different national feeds distinct.
        val countries = channels.groupBy { key(it.name) }.mapValues { (_, list) ->
            list.mapNotNull { Names.splitPrefix(it.name).first }.distinct()
        }
        return channels.groupBy { channel ->
            val key = key(channel.name)
            val country = Names.splitPrefix(channel.name).first ?: countries[key]?.singleOrNull().orEmpty()
            if (key.isBlank() || channel.radio || channel.kids) "id:${channel.id}" else "$country:$key"
        }.values.toList()
    }
}
