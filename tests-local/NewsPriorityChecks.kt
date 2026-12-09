package com.bool.iptv
fun main() {
    val body = "המשטרה הודיעה שהכביש נפתח מחדש לתנועה לאחר סיום הטיפול בתאונה."
    check(NewsText.compose("לחצו כאן לכל הפרטים",body)==body)
    check(NewsText.compose("מה קרה? לחצו כאן","קראו עוד באתר").isEmpty())
    check(NewsText.compose(body,body)==body)
    val title="העירייה הודיעה על פתיחת כביש מרכזי לתנועה"
    check(NewsText.compose(title,"$title לאחר השיפוץ שנמשך מספר חודשים.").startsWith(title))
    val candidates=listOf("1080p bad","720p good","2160p new","SD new")
    check(PlaybackPriority.order(candidates,{if("bad" in it)-1 else if("good" in it)1 else 0},{it})==listOf("720p good","2160p new","SD new","1080p bad"))
    check(PlaybackPriority.quality("FHD")==3)
    println("PASS: 6 news-text and playback-order assertions")
}
