package com.bool.iptv

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * הגדרה מהטלפון: שרת קטן ברשת הביתית שמגיש טופס. סורקים את קוד ה-QR בטלוויזיה,
 * ממלאים את פרטי ה-Xtream בטלפון, והטלוויזיה שומרת ומתחברת.
 * הגנה: קוד חד-פעמי בן 4 ספרות שמוצג רק על מסך הטלוויזיה; בלעדיו הטופס לא נשמר.
 * השרת רץ רק כשמסך ההגדרות פתוח.
 */
class RemoteSetup(
    private val current: () -> Config,
    private val onSave: (Config) -> Unit,
) {
    @Volatile private var server: ServerSocket? = null
    val pin: String = (1000..9999).random().toString()
    var address: String? = null; private set

    fun start(): String? {
        if (server != null) return address
        val ip = lanIp() ?: return null
        val ss = runCatching { ServerSocket(PORT) }.recoverCatching { ServerSocket(0) }.getOrNull() ?: return null
        server = ss
        address = "http://$ip:${ss.localPort}"
        thread(name = "bool-setup", isDaemon = true) {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(sock) }; runCatching { sock.close() } }
            }
        }
        return address
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 15_000
        val inp = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        val first = inp.readLine() ?: return
        val (method, path) = first.split(" ").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        var len = 0
        while (true) {
            val h = inp.readLine() ?: break
            if (h.isEmpty()) break
            if (h.startsWith("Content-Length:", true)) len = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val body = if (method == "POST" && len in 1..65536) CharArray(len).let { buf ->
            var n = 0
            while (n < len) { val k = inp.read(buf, n, len - n); if (k <= 0) break; n += k }
            String(buf, 0, n)
        } else ""
        val html = when {
            method == "POST" && path.startsWith("/save") -> save(parse(body))
            else -> form(null)
        }
        val bytes = html.toByteArray(Charsets.UTF_8)
        val out = sock.getOutputStream()
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun parse(body: String) = body.split('&').mapNotNull {
        val i = it.indexOf('=')
        if (i <= 0) null else URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
    }.toMap()

    private fun save(f: Map<String, String>): String {
        if (f["pin"]?.trim() != pin) return form(tr("הקוד לא נכון. הקוד מוצג על מסך הטלוויזיה.", "Wrong code. The code is shown on the TV screen."))
        val c = current()
        val server = f["server"].orEmpty().trim()
        val user = f["user"].orEmpty().trim()
        val pass = f["pass"].orEmpty().ifBlank { c.password }
        val lines = { k: String -> f[k].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() } }
        // additional playlists: one per line, "name | address" or just the address
        val pls = lines("playlists").mapIndexed { i, l ->
            val parts = l.split('|').map { it.trim() }
            if (parts.size >= 2) Playlist(parts[0], "m3u", parts[1], parts.getOrElse(2) { "" }) else Playlist(tr("רשימה {0}", "Playlist {0}", i + 1), "m3u", parts[0])
        }.filter { it.valid }
        val n = c.copy(
            server = server, username = user, password = if (server.isBlank()) "" else pass,
            backupServers = lines("backups"),
            playlists = c.playlists.filter { it.xtream } + pls,
            osKey = f["osk"].orEmpty().trim().ifBlank { c.osKey },
            osUser = f["osu"].orEmpty().trim().ifBlank { c.osUser },
            osPass = f["osp"].orEmpty().ifBlank { c.osPass },
        )
        if (!n.configured) return form(tr("צריך למלא שרת Xtream (כתובת, שם משתמש וסיסמה) או לפחות רשימת ניגון אחת.", "Fill in an Xtream server (address, user name and password) or at least one playlist."))
        onSave(n)
        return page("""<div class="ok">${esc(tr("נשמר. הטלוויזיה מתחברת עכשיו.", "Saved. The TV is connecting now."))}</div><p>${esc(tr("אפשר לסגור את הדף.", "You can close this page."))}</p>""")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun form(err: String?): String {
        val c = current()
        val kept = tr("שמור. השאירו ריק כדי לא לשנות", "Saved. Leave empty to keep it")
        fun field(name: String, label: String, value: String = "", type: String = "text", ph: String = "") =
            """<label>${esc(label)}<input name="$name" type="$type" dir="ltr" value="${esc(value)}" placeholder="${esc(ph)}" autocomplete="off"></label>"""
        val pls = c.playlists.filter { !it.xtream }.joinToString("\n") { "${it.name} | ${it.url}" + if (it.epg.isNotBlank()) " | ${it.epg}" else "" }
        return page(
            (if (err != null) """<div class="err">${esc(err)}</div>""" else "") + """
            <form method="post" action="/save">
              <label>${esc(tr("הקוד שמוצג בטלוויזיה", "The code shown on the TV"))}<input name="pin" inputmode="numeric" maxlength="4" dir="ltr" required autofocus></label>
              <h2>${esc(tr("ספק Xtream Codes", "Xtream Codes provider"))}</h2>
              ${field("server", tr("כתובת השרת", "Server address"), c.server, ph = "http://example.com:8080")}
              ${field("user", tr("שם משתמש", "User name"), c.username)}
              ${field("pass", tr("סיסמה", "Password"), type = "password", ph = if (c.password.isNotEmpty()) kept else "")}
              <label>${esc(tr("כתובות גיבוי לשרת (כתובת בכל שורה)", "Backup server addresses (one per line)"))}<textarea name="backups" dir="ltr" rows="3">${esc(c.backupServers.joinToString("\n"))}</textarea></label>
              <h2>${esc(tr("רשימות ניגון נוספות", "Additional playlists"))}</h2>
              <label>${esc(tr("רשימה בכל שורה: שם | כתובת M3U | כתובת לוח שידורים (לא חובה)", "One per line: name | M3U address | TV guide address (optional)"))}<textarea name="playlists" dir="ltr" rows="4">${esc(pls)}</textarea></label>
              <h2>${esc(tr("כתוביות (לא חובה)", "Subtitles (optional)"))}</h2>
              ${field("osk", tr("מפתח OpenSubtitles", "OpenSubtitles key"), type = "password", ph = if (c.osKey.isNotEmpty()) kept else "")}
              ${field("osu", tr("שם משתמש ב-OpenSubtitles", "OpenSubtitles user name"), c.osUser)}
              ${field("osp", tr("סיסמה ב-OpenSubtitles", "OpenSubtitles password"), type = "password", ph = if (c.osPass.isNotEmpty()) kept else "")}
              <button type="submit">${esc(tr("שמירה ושליחה לטלוויזיה", "Save and send to the TV"))}</button>
            </form>""",
        )
    }

    private fun page(content: String) = """<!doctype html><html lang="${I18n.code}" dir="${if (I18n.rtl) "rtl" else "ltr"}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>booltv plus</title>
<style>
body{margin:0;background:#0F1724;color:#ECF1F8;font:16px/1.5 system-ui,Arial,sans-serif;padding:20px 16px 40px}
h1{font-size:24px;margin:0 0 4px}h2{font-size:17px;margin:22px 0 8px;color:#C5CFDE}
label{display:grid;gap:6px;margin:12px 0;font-weight:600}
input,textarea{background:#172133;color:#ECF1F8;border:1px solid #2B3B58;border-radius:10px;padding:12px;font:inherit;font-weight:400}
button{margin-top:20px;width:100%;padding:14px;border:0;border-radius:999px;background:#ECF1F8;color:#0F1724;font:700 17px system-ui}
.err{background:#F0503C;color:#fff;padding:12px;border-radius:10px;margin:12px 0}.ok{background:#1f7a4d;padding:14px;border-radius:10px;font-weight:700}
p{color:#8C9AB3}
</style></head><body><h1 dir="ltr">bool<span style="color:#F0503C"> iptv</span></h1><p>${esc(tr("הפרטים נשלחים ישירות לטלוויזיה ברשת הביתית.", "The details go straight to the TV on your home network."))}</p>$content</body></html>"""

    companion object {
        const val PORT = 8765

        fun lanIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
