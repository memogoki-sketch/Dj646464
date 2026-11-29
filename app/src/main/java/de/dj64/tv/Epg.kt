package de.dj64.tv

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

class Prog(val start: Long, val stop: Long, val title: String, val desc: String)

class Epg(
    private val byId: Map<String, List<Prog>>,
    private val nameToId: Map<String, String>
) {
    fun size(): Int = byId.size

    private fun listFor(c: Channel): List<Prog>? {
        if (c.tvgId.isNotEmpty()) {
            val direct = byId[c.tvgId]
            if (direct != null) return direct
        }
        val id = nameToId[norm(c.name)] ?: return null
        return byId[id]
    }

    private fun sh(p: Prog?): Prog? = if (p == null || offsetMs == 0L) p else Prog(p.start + offsetMs, p.stop + offsetMs, p.title, p.desc)

    fun nowNext(c: Channel, now0: Long): Pair<Prog?, Prog?> {
        val now = now0 - offsetMs
        val l = listFor(c) ?: return Pair(null, null)
        val cur = l.firstOrNull { it.start <= now && now < it.stop }
        val after = cur?.stop ?: now
        val next = l.firstOrNull { it.start >= after }
        return Pair(sh(cur), sh(next))
    }

    fun past(c: Channel, now0: Long, days: Int): List<Prog> {
        val now = now0 - offsetMs
        val l = listFor(c) ?: return emptyList()
        val from = now - days * 86_400_000L
        return l.filter { it.stop <= now && it.start >= from }.reversed().map { sh(it)!! }
    }

    fun upcoming(c: Channel, now0: Long, n: Int): Pair<Prog?, List<Prog>> {
        val now = now0 - offsetMs
        val l = listFor(c) ?: return Pair(null, emptyList())
        val cur = l.firstOrNull { it.start <= now && now < it.stop }
        val after = cur?.stop ?: now
        return Pair(sh(cur), l.filter { it.start >= after }.take(n).map { sh(it)!! })
    }

    companion object {
        /** EPG-Zeitverschiebung in ms (nur Anzeige; Archiv rechnet zurück). */
        @Volatile var offsetMs: Long = 0L
        fun norm(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

        fun load(
            raw: InputStream, now: Long,
            liveIds: Set<String> = emptySet(), liveNames: Set<String> = emptySet(),
            arcIds: Set<String> = emptySet(), arcNames: Set<String> = emptySet()
        ): Epg {
            val filter = liveIds.isNotEmpty() || liveNames.isNotEmpty()
            val wanted = HashSet<String>()
            val wantedArc = HashSet<String>()
            val buf = BufferedInputStream(raw, 65536)
            buf.mark(4)
            val b1 = buf.read()
            val b2 = buf.read()
            buf.reset()
            val input: InputStream =
                if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buf, 65536) else buf

            val parser = Xml.newPullParser()
            parser.setInput(input, null)

            val byId = HashMap<String, ArrayList<Prog>>()
            val nameToId = HashMap<String, String>()
            val fmtTz = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
            val fmtNoTz = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)

            fun time(s: String?): Long {
                if (s == null) return -1L
                val t = s.trim()
                return try {
                    val d = (if (t.length > 14) fmtTz else fmtNoTz).parse(t)
                    d?.time ?: -1L
                } catch (e: Exception) {
                    -1L
                }
            }

            val fromShort = now - 2 * 3600_000L
            val fromArc = now - 7 * 86_400_000L
            val to = now + 36 * 3600_000L

            var channelId: String? = null
            var progChannel: String? = null
            var progStart = -1L
            var progStop = -1L
            var progTitle: String? = null
            var progDesc = ""
            var tag = ""

            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name
                        if (tag == "channel") {
                            channelId = parser.getAttributeValue(null, "id")
                            channelId?.let { id ->
                                if (id in liveIds) wanted.add(id)
                                if (id in arcIds) wantedArc.add(id)
                            }
                        } else if (tag == "programme") {
                            progChannel = parser.getAttributeValue(null, "channel")
                            progStart = time(parser.getAttributeValue(null, "start"))
                            progStop = time(parser.getAttributeValue(null, "stop"))
                            progTitle = null
                            progDesc = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text ?: ""
                        val cid = channelId
                        if (tag == "display-name" && cid != null) {
                            val key = norm(txt)
                            if (key.isNotEmpty() && !nameToId.containsKey(key)) nameToId[key] = cid
                            if (key in liveNames) wanted.add(cid)
                            if (key in arcNames) wantedArc.add(cid)
                        } else if (tag == "title" && progChannel != null && progTitle == null) {
                            progTitle = txt.trim()
                        } else if (tag == "desc" && progChannel != null && progDesc.isEmpty()) {
                            progDesc = txt.trim().take(400)
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name
                        if (name == "channel") {
                            channelId = null
                        } else if (name == "programme") {
                            val ch = progChannel
                            val title = progTitle
                            val from = if (ch != null && ch in wantedArc) fromArc else fromShort
                            if (ch != null && title != null && progStop > from && progStart < to && (!filter || ch in wanted)) {
                                byId.getOrPut(ch) { ArrayList() }.add(Prog(progStart, progStop, title, progDesc))
                            }
                            progChannel = null
                        }
                        tag = ""
                    }
                }
                ev = parser.next()
            }

            val sorted = HashMap<String, List<Prog>>()
            for ((k, v) in byId) sorted[k] = v.sortedBy { it.start }
            return Epg(sorted, nameToId)
        }
    }
}
