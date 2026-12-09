package com.bool.iptv

import android.net.Uri
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/** מוריד טקסט מהרשת ושומר עותק; אם אין רשת, מחזיר את העותק האחרון. */
fun cachedText(url: String, file: File, headers: Map<String, String> = emptyMap()): String = try {
    // פרמטר זמן עוקף מטמונים בדרך, כדי לקבל תמיד את הגרסה האחרונה שפורסמה
    val fresh = url + (if (url.contains('?')) "&" else "?") + "t=" + System.currentTimeMillis() / 60_000
    Net.text(fresh, headers + ("Cache-Control" to "no-cache")).also { file.writeText(it) }
} catch (e: Exception) {
    if (file.exists()) file.readText() else throw e
}

