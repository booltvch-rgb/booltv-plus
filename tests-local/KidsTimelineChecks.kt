package com.bool.iptv
fun main() {
    val first=KidsCycle(41,1000,listOf(KidsItem("aaaaaaaaaaa",422),KidsItem("bbbbbbbbbbb",61)))
    val second=KidsCycle(42,1483,listOf(KidsItem("ccccccccccc",300),KidsItem("ddddddddddd",600)))
    val timeline=KidsTimeline(listOf(first,second))
    check(timeline.at(999)==null)
    check(timeline.at(1000)?.item?.v=="aaaaaaaaaaa")
    check(timeline.at(1421)?.offset==421)
    check(timeline.at(1422)?.offset==0)
    check(timeline.at(1482)?.offset==60)
    check(timeline.at(1483)?.item?.v=="ccccccccccc")
    check(timeline.after(timeline.at(1482)!!)?.item?.v=="ccccccccccc")
    check(timeline.at(2383)==null)
    println("KidsTimeline: 8 boundary / lookup / transition checks passed")
}
