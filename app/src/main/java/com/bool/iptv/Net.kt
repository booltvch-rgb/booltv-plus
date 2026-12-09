package com.bool.iptv

import android.util.JsonReader
import android.util.JsonToken
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

object Net {
    const val UA = "BoolIPTV/1.0 (Android; personal media player)"
    const val PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val r = chain.request()
            chain.proceed(if (r.header("User-Agent") == null) r.newBuilder().header("User-Agent", UA).build() else r)
        }
        .build()

    private fun request(url: String, headers: Map<String, String>) =
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()

    fun <T> stream(url: String, headers: Map<String, String> = emptyMap(), block: (InputStream) -> T): T {
        client.newCall(request(url, headers)).execute().use { r ->
            if (!r.isSuccessful) throw IOException(tr("השרת החזיר שגיאה {0}", "The server returned error {0}", r.code))
            val bis = BufferedInputStream(r.body!!.byteStream())
            bis.mark(4)
            val b0 = bis.read()
            val b1 = bis.read()
            bis.reset()
            return block(if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(bis) else bis)
        }
    }

    fun bytes(url: String, headers: Map<String, String> = emptyMap()) = stream(url, headers) { it.readBytes() }
    fun text(url: String, headers: Map<String, String> = emptyMap()) = String(bytes(url, headers), Charsets.UTF_8)
    fun json(url: String, headers: Map<String, String> = emptyMap()) = JSONObject(text(url, headers))

    fun post(url: String, body: String, headers: Map<String, String>): String {
        val rq = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType()))
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        client.newCall(rq).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${t.take(200)}")
            return t
        }
    }

    fun download(url: String, to: File) = stream(url) { ins -> to.outputStream().use { ins.copyTo(it) } }

    /** קורא מערך JSON גדול בזרימה ושומר רק את השדות שביקשנו, כדי לא להעמיס על הזיכרון. */
    fun objects(url: String, keys: Set<String>, headers: Map<String, String> = emptyMap()): List<Map<String, String>> =
        stream(url, headers) { ins ->
            JsonReader(InputStreamReader(ins, Charsets.UTF_8)).use { r ->
                r.isLenient = true
                readObjects(r, keys)
            }
        }

    fun readObjects(r: JsonReader, keys: Set<String>?): List<Map<String, String>> {
        val out = ArrayList<Map<String, String>>()
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return out }
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            out += readObject(r, keys)
        }
        r.endArray()
        return out
    }

    fun readObject(r: JsonReader, keys: Set<String>?): Map<String, String> {
        val m = HashMap<String, String>()
        r.beginObject()
        while (r.hasNext()) {
            val k = r.nextName()
            if (keys != null && k !in keys) { r.skipValue(); continue }
            when (r.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> m[k] = r.nextString()
                JsonToken.BOOLEAN -> m[k] = r.nextBoolean().toString()
                JsonToken.BEGIN_ARRAY -> {
                    val l = ArrayList<String>()
                    r.beginArray()
                    while (r.hasNext()) {
                        if (r.peek() == JsonToken.STRING || r.peek() == JsonToken.NUMBER) l += r.nextString() else r.skipValue()
                    }
                    r.endArray()
                    m[k] = l.joinToString("\u0001")
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return m
    }
}
