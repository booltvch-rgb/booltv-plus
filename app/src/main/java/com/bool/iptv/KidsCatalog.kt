package com.bool.iptv

import android.content.Context
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.net.URI
import java.util.concurrent.TimeUnit

/** Only public video identifiers and metadata; never requests a YouTube video file. */
internal class KidsCatalog(context: Context) {
    companion object {
        const val CAT = "plus:kids"
        const val HEBREW_CAT = "plus:kids:hebrew"
        const val MIXED_CAT = "plus:kids:mixed"
        val categoryIds = setOf(CAT, HEBREW_CAT, MIXED_CAT)
        fun categoryFor(group: String) = when(group) { "hebrew" -> HEBREW_CAT; "mixed" -> MIXED_CAT; else -> CAT }
        const val PREFIX = "kids:"
        val URL = BuildConfig.KIDS_CATALOG_URL
        private val idPattern = Regex("[A-Za-z0-9_-]{11}")
        private val keyPattern = Regex("[a-z0-9-]{1,100}")
    }
    private val cache = File(context.filesDir, "kids-catalog.json")
    private val prefs = context.getSharedPreferences("kids_playback_errors", Context.MODE_PRIVATE)
    private val net = Net.client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(18, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    data class Meta(val title: String, val image: String, val source: String)
    data class LiveSource(val kind: String, val url: String, val videoId: String, val provider: String, val title: String, val verifiedAt: Long)
    data class Feed(val key: String, val name: String, val english: String, val logo: String, val age: String, val languageGroup: String, val timeline: KidsTimeline, val liveSources: List<LiveSource>)
    private data class Snapshot(val generated: Long, val feeds: Map<String, Feed>, val videos: Map<String, Meta>)
    @Volatile private var snapshot = Snapshot(0, emptyMap(), emptyMap())
    @Volatile var status: String = ""; private set
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun parse(text: String): Snapshot {
        val obj = JSONObject(text)
        require(obj.getInt("version") == 2)
        val generated = Instant.parse(obj.getString("generated_at")).epochSecond
        val now = System.currentTimeMillis()/1000
        require(generated in (now-30L*86400)..(now+600)) { "Stale or future catalog" }
        val videos = obj.getJSONObject("videos").let { all ->
            all.keys().asSequence().filter { idPattern.matches(it) }.mapNotNull { v -> all.optJSONObject(v)?.let {
                v to Meta(it.optString("title"), it.optString("image"), it.optString("source"))
            } }.toMap()
        }
        val feeds = obj.getJSONArray("channels").objects().mapNotNull { c -> runCatching {
            val key = c.getString("key"); require(keyPattern.matches(key)); val cycles = (c.optJSONArray("cycles") ?: JSONArray()).objects().map { cy ->
                val rows = cy.getJSONArray("items").objects().map { item ->
                    val v = item.getString("v"); val d = item.getInt("d"); require(idPattern.matches(v) && d in 61..604800)
                    KidsItem(v,d,item.optString("b"),item.optBoolean("c"))
                }
                require(rows.isNotEmpty() && rows.map { it.v }.distinct().size == rows.size)
                KidsCycle(cy.getLong("index"),cy.getLong("start_sec"),rows).also { require(it.end-it.start == cy.getLong("length_sec")) }
            }.sortedBy { it.start }
            require(cycles.zipWithNext().all { (a,b)->a.end==b.start && b.index==a.index+1 })
            val timeline = if (cycles.any { now in it.start until it.end }) KidsTimeline(cycles) else KidsTimeline(emptyList())
            val liveSources = (c.optJSONArray("live_sources") ?: JSONArray()).objects().mapNotNull { o -> runCatching {
                val kind=o.getString("kind"); val url=o.optString("url"); val video=o.optString("video_id"); val verified=o.optLong("verified_at",0)
                when(kind) {
                    "hls" -> { val uri=URI(url); require(uri.scheme=="https" && !uri.host.isNullOrBlank() && uri.userInfo==null && uri.fragment==null && uri.path.endsWith(".m3u8",true)) }
                    "youtube_live" -> { require(idPattern.matches(video) && verified in (now-30*3600)..(now+600)) }
                    else -> error("Unsupported live source")
                }
                LiveSource(kind,url,video,o.optString("provider"),o.optString("title"),verified)
            }.getOrNull() }.distinctBy { it.kind+it.url+it.videoId }.sortedBy { if(it.kind=="hls") 0 else 1 }
            require(liveSources.isNotEmpty() || timeline.cycles.isNotEmpty())
            val he=c.optString("name_he"); val en=c.optString("name_en")
            val name=if (I18n.code == "he") he.ifBlank { en } else en.ifBlank { he }
            require(name.isNotBlank() && (liveSources.isNotEmpty() || timeline.cycles.any { cy -> cy.items.any { it.v in videos } }))
            Feed(key,name,en,c.optString("logo"),c.optString("age"),c.optString("language_group", "silent"),timeline,liveSources)
        }.getOrNull() }.associateBy { PREFIX+it.key }
        require(feeds.isNotEmpty()) { "No valid channels for the current time" }
        return Snapshot(generated,feeds,videos)
    }
    /** Never block unrelated IPTV sources indefinitely; validate before replacing the cache. */
    @Synchronized fun refresh(): M3u.Result {
        val old = runCatching { if (cache.isFile) parse(cache.readText()) else null }.getOrNull()
        val fresh = runCatching {
            val url = BuildConfig.KIDS_CATALOG_URL
            val req = Request.Builder().url(url).header("Cache-Control","no-cache").build()
            net.newCall(req).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                val body = checkNotNull(response.body)
                require(body.contentLength() <= 64L*1024*1024)
                val source=body.source()
                val buffer=okio.Buffer()
                while (true) {
                    val n=source.read(buffer,8192)
                    if(n<0) break
                    require(buffer.size<=64L*1024*1024) { "Catalog too large" }
                }
                val text=buffer.readUtf8()
                val parsed=parse(text)
                require(old==null || parsed.generated>=old.generated) { "Older catalog" }
                val tmp=File(cache.parentFile,"kids-catalog.tmp"); tmp.writeText(text)
                if(!tmp.renameTo(cache)) { cache.writeText(text); tmp.delete() }
                parsed
            }
        }
        snapshot=fresh.getOrNull() ?: old ?: Snapshot(0,emptyMap(),emptyMap())
        status=if(fresh.isSuccess) "" else if(old!=null) tr("מוצג קטלוג ילדים שמור", "Using cached kids catalog") else tr("קטלוג הילדים טרם פורסם או אינו זמין", "Kids catalog not published or unavailable")
        if(old==null && fresh.isFailure) cache.delete()
        return result()
    }
    private fun result(): M3u.Result {
        val categories = listOf(Category(HEBREW_CAT,tr("ערוצי ילדים בעברית","Kids in Hebrew")), Category(CAT,tr("ערוצי ילדים ללא דיבור","Kids without speech")), Category(MIXED_CAT,tr("ערוצי ילדים – תוכן משולב","Kids – mixed programming")))
        val byCategory = categories.associate { cat ->
            val feeds = snapshot.feeds.values.filter { categoryFor(it.languageGroup) == cat.id }
                .sortedWith(compareBy<Feed> { it.key != "he-tutitu" }.thenBy { it.name })
            cat.id to feeds.mapIndexed { i,f ->
                Channel(PREFIX+f.key,f.name,f.logo,PREFIX+f.key,listOf(cat.id),i+1,desc=listOf(f.age, if(f.liveSources.isNotEmpty()) if(f.timeline.cycles.isNotEmpty()) tr("שידור חי · גיבוי YouTube", "Live · YouTube fallback") else tr("שידור חי", "Live broadcast") else tr("לוח וירטואלי · YouTube", "Virtual schedule · YouTube")).filter { it.isNotBlank() }.joinToString(" · "),group=when(f.languageGroup) { "hebrew" -> "Kids Hebrew"; "mixed" -> "Kids Mixed"; else -> "Kids Silent" })
            }.toMutableList()
        }
        return M3u.Result(categories,byCategory,emptyList(),emptyMap(),null)
    }
    fun feed(id: String) = snapshot.feeds[id]
    fun meta(video: String) = snapshot.videos[video]
    fun playable(v: String): Boolean = meta(v)!=null && System.currentTimeMillis()-prefs.getLong(v,0)>7L*86400*1000
    fun block(v: String) { prefs.edit().putLong(v,System.currentTimeMillis()).apply() }
    fun programs(id: String, t: Long, full: Boolean = false): List<Prog>? {
        if (!id.startsWith(PREFIX)) return null
        val f = feed(id) ?: return emptyList(); var s=f.timeline.at(t) ?: return emptyList()
        val out=mutableListOf<Prog>(); val limit=if(full) t+86400 else t+7200; val max=if(full) 1600 else 3
        while(s.start<limit && out.size<max) {
            meta(s.item.v)?.let { m -> out+=Prog(if(f.liveSources.isNotEmpty()) tr("גיבוי: {0}","Fallback: {0}",m.title) else m.title, if(f.liveSources.isNotEmpty()) tr("לוח הגיבוי בלבד · {0}","Fallback schedule only · {0}",f.english) else "YouTube · ${f.english}",s.start,s.end) }
            s=f.timeline.after(s)?:break
        }
        return out
    }
}
