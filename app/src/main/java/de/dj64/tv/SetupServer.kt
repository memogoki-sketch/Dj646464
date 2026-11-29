package de.dj64.tv

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest

/** Kleiner Einrichtungs-Server fürs Heimnetz. Läuft nur, solange der Dialog offen ist. */
class SetupServer(private val key: String, private val onSave: (Map<String, String>) -> Unit) {
    private var ss: ServerSocket? = null
    @Volatile private var running = false
    @Volatile private var fails = 0
    @Volatile private var lockUntil = 0L
    var port = 0
        private set

    fun start(): Boolean {
        for (p in 8080..8090) {
            try {
                ss = ServerSocket(p)
                port = p
                break
            } catch (_: Exception) { }
        }
        val s = ss ?: return false
        running = true
        Thread {
            while (running) {
                try {
                    val c = s.accept()
                    Thread { handle(c) }.start()
                } catch (_: Exception) { break }
            }
        }.start()
        return true
    }

    fun stop() {
        running = false
        runCatching { ss?.close() }
        ss = null
    }

    private fun handle(c: Socket) {
        try {
            c.soTimeout = 8000
            val addr = c.inetAddress
            if (!(addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress)) { c.close(); return }
            val inp = c.getInputStream()
            val head = readHead(inp) ?: run { c.close(); return }
            val lines = head.split("\r\n")
            val req = lines[0].split(" ")
            val method = req.getOrNull(0) ?: ""
            val path = req.getOrNull(1) ?: "/"
            var len = 0
            lines.drop(1).forEach {
                if (it.lowercase().startsWith("content-length:")) len = it.substring(15).trim().toIntOrNull() ?: 0
            }
            if (method == "GET" && (path == "/" || path.startsWith("/?"))) {
                reply(c, 200, page(null))
            } else if (method == "POST" && path == "/save") {
                if (len <= 0 || len > 16384) { reply(c, 413, page("Eingabe zu groß.")); return }
                val body = ByteArray(len)
                var n = 0
                while (n < len) {
                    val r = inp.read(body, n, len - n)
                    if (r < 0) break
                    n += r
                }
                val m = HashMap<String, String>()
                String(body, 0, n, Charsets.UTF_8).split('&').forEach {
                    val kv = it.split('=', limit = 2)
                    if (kv.size == 2) m[URLDecoder.decode(kv[0], "UTF-8")] = URLDecoder.decode(kv[1], "UTF-8")
                }
                val now = System.currentTimeMillis()
                if (now < lockUntil) { reply(c, 429, page("Zu viele Fehlversuche. Bitte eine Minute warten.")); return }
                val given = (m["key"] ?: "").trim().uppercase()
                val ok = MessageDigest.isEqual(given.toByteArray(), key.toByteArray())
                if (!ok) {
                    fails++
                    if (fails >= 5) { lockUntil = now + 60_000; fails = 0 }
                    reply(c, 403, page("Device Key falsch."))
                    return
                }
                fails = 0
                reply(c, 200, "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
                    "<body style='font-family:sans-serif;background:#0b1530;color:#fff;padding:24px'><h2>Gespeichert ✔</h2><p>Du kannst diese Seite schließen. Die Playlist wird auf dem Fernseher geladen.</p></body>")
                onSave(m)
                stop()
            } else reply(c, 404, "Nicht gefunden")
        } catch (_: Exception) {
            runCatching { c.close() }
        }
    }

    private fun readHead(inp: InputStream): String? {
        val bo = ByteArrayOutputStream()
        var state = 0
        while (bo.size() < 8192) {
            val b = inp.read()
            if (b < 0) return null
            bo.write(b)
            state = when {
                b == 13 && (state == 0 || state == 2) -> state + 1
                b == 10 && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) return String(bo.toByteArray(), Charsets.ISO_8859_1).removeSuffix("\r\n\r\n")
        }
        return null
    }

    private fun reply(c: Socket, code: Int, html: String) {
        val b = html.toByteArray(Charsets.UTF_8)
        val o = c.getOutputStream()
        o.write("HTTP/1.1 $code X\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        o.write(b)
        o.flush()
        c.close()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")

    private fun page(msg: String?): String {
        val f = "style='width:100%;box-sizing:border-box;padding:12px;margin:4px 0 12px;font-size:16px;border-radius:8px;border:0'"
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>DJ64 Einrichtung</title>" +
            "<body style='font-family:sans-serif;background:#0b1530;color:#fff;padding:20px;max-width:480px;margin:auto'>" +
            "<h2>DJ64 – Einrichtung</h2>" + (if (msg != null) "<p style='background:#7a1f1f;padding:10px;border-radius:8px'>${esc(msg)}</p>" else "") +
            "<form method=post action=/save>" +
            "Device Key (steht auf dem Fernseher)<input name=key $f autocomplete=off autocapitalize=characters>" +
            "Profilname (leer = aktives Profil)<input name=profile $f>" +
            "Server (http://…:8080)<input name=server $f autocapitalize=off>" +
            "Benutzername<input name=user $f autocapitalize=off>" +
            "Passwort<input name=pass $f autocapitalize=off>" +
            "oder M3U-Link<input name=m3u $f autocapitalize=off>" +
            "EPG-Link (optional)<input name=epg $f autocapitalize=off>" +
            "<button style='width:100%;padding:14px;font-size:17px;border-radius:8px;border:0;background:#f5c400'>Speichern</button></form>" +
            "<p style='opacity:.7;font-size:13px'>Nur im eigenen WLAN nutzen. Die Daten werden unverschlüsselt im Heimnetz übertragen.</p></body>"
    }

    companion object {
        fun localIp(): String? {
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (a in ni.inetAddresses) {
                        if (a is java.net.Inet4Address && a.isSiteLocalAddress) return a.hostAddress
                    }
                }
            } catch (_: Exception) { }
            return null
        }
    }
}
