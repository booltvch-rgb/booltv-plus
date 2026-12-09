package com.bool.iptv

/** Display only the publisher's own factual headline / supplied summary, not an invented rewrite. */
internal object NewsText {
    private val whitespace = Regex("\\s+")
    private val teaser = Regex("(?i)(לחצו|לחץ|הקליקו|לכתבה המלאה|לידיעה המלאה|לפרטים נוספים|קראו עוד|כל הפרטים|צפו[:!]|לצפייה|הסיפור המלא|היכנסו|מה קרה|לא תאמינו|כך זה נראה)")
    private fun clean(s: String) = whitespace.replace(s, " ").trim()
    private fun key(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
    private fun useful(s: String) = s.length >= 24 && s.any { it in '\u05d0'..'\u05ea' } && !teaser.containsMatchIn(s) && !s.endsWith("?")
    fun compose(title: String, description: String): String {
        val h = clean(title)
        val d = clean(description)
        val hk = key(h); val dk = key(d)
        val summary = d.takeIf { useful(it) && dk != hk }
        if (!useful(h)) return summary.orEmpty()
        if (summary == null) return h
        if (dk.startsWith(hk)) return summary
        if (hk.startsWith(dk)) return h
        return "$h — $summary"
    }
}
