package de.dj64.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private enum class Screen { HOME, BROWSE, SETTINGS, PLAYER }

    private class AppTheme(val name: String, val accent: Int, val bg: IntArray)

    private val themes = listOf(
        AppTheme("DJ64 Blau-Gelb", 0xFFFFD400.toInt(), intArrayOf(0xFF0B1F4B.toInt(), 0xFF14307A.toInt(), 0xFF0B1F4B.toInt())),
        AppTheme("Mitternacht Violett", 0xFFB388FF.toInt(), intArrayOf(0xFF120B2E.toInt(), 0xFF2A1560.toInt(), 0xFF120B2E.toInt())),
        AppTheme("Dunkel Grün", 0xFF00E5A0.toInt(), intArrayOf(0xFF08201C.toInt(), 0xFF0F3D35.toInt(), 0xFF08201C.toInt())),
        AppTheme("Rubin Rot", 0xFFFF5A6E.toInt(), intArrayOf(0xFF2A0912.toInt(), 0xFF5C1424.toInt(), 0xFF2A0912.toInt())),
        AppTheme("Sonnenuntergang", 0xFFFF9A3D.toInt(), intArrayOf(0xFF2A1206.toInt(), 0xFF6A2E12.toInt(), 0xFF2A1206.toInt())),
        AppTheme("Ozean Cyan", 0xFF2DD4F0.toInt(), intArrayOf(0xFF04202B.toInt(), 0xFF0B4A5E.toInt(), 0xFF04202B.toInt())),
        AppTheme("Schwarz (OLED)", 0xFF7CF29A.toInt(), intArrayOf(0xFF000000.toInt(), 0xFF0B0B0D.toInt(), 0xFF000000.toInt())),
        AppTheme("Graphit Gold", 0xFFFFB300.toInt(), intArrayOf(0xFF16171B.toInt(), 0xFF2C2F38.toInt(), 0xFF16171B.toInt()))
    )
    private val bufNames = arrayOf("Klein (geringe Verzögerung)", "Normal", "Groß (stabiler)", "Sehr groß (schwache Leitung)")
    private val retryNames = arrayOf("3 Versuche", "5 Versuche", "10 Versuche", "Unbegrenzt")
    private val retryValues = intArrayOf(3, 5, 10, Int.MAX_VALUE)
    private val previewDelays = arrayOf(0.4, 0.7, 1.0, 1.5)
    private val introNames = arrayOf("Voll (5,6 Sekunden)", "Kurz (3,5 Sekunden)", "Aus")
    private val bufMin = intArrayOf(5000, 15000, 30000, 50000)
    private val bufMax = intArrayOf(15000, 50000, 90000, 150000)
    private val bufPlay = intArrayOf(500, 1000, 2000, 3500)
    private val bufRe = intArrayOf(1500, 2500, 4500, 7000)
    private val stallSec = intArrayOf(10, 15, 20, 30)
    private var bufBoost = 0
    private var introView: IntroView? = null
    private var weatherTitle: TextView? = null
    private val boostRunnable = Runnable {
        if (store.bufAuto && effectiveBuf() < 3 && streamChannel != null) {
            bufBoost++
            status("Puffer wird vergrößert: ${bufNames[effectiveBuf()]}", 3000)
            restartPlayer()
        }
    }
    private val stallRunnable = Runnable {
        val live = playKind == Kind.LIVE || screen == Screen.BROWSE
        if (live && streamChannel != null) startStream()
    }
    private val fontNames = listOf("Modern", "Kompakt", "Klassisch")
    private val marginNames = listOf("Aus", "Klein", "Mittel", "Groß", "Sehr groß")
    private val marginDp = listOf(0, 12, 24, 36, 48)
    private val resizeNames = listOf("Anpassen (Original-Format)", "Gestreckt (Vollbild)", "Zoom (Ränder abschneiden)")
    private val seekChoices = listOf(5, 10, 15, 20, 30, 60, 120, 300, 600)
    private var resumeAt = 0L
    private val uaNames = arrayOf("VLC (empfohlen)", "DJ64", "Browser (Chrome)", "Kodi", "IPTV Smarters", "okhttp", "Eigene …")
    private val engineNames = arrayOf("Eingebaut (ExoPlayer)", "VLC (extern)", "MX Player (extern)", "Systemauswahl (extern)")
    private val decoderNames = arrayOf("Hardware", "Hardware mit Ersatz (empfohlen)", "Software bevorzugt")
    private val fmtNames = arrayOf("Wie in der Liste", "TS", "HLS (m3u8)")
    private val containerNames = arrayOf("Automatisch", "HLS", "MPEG-TS", "DASH")
    private val loginNames = arrayOf("Automatisch", "Nur M3U-Datei", "Nur Xtream-API")
    private var httpFactory: DefaultHttpDataSource.Factory? = null
    private val xepCache = HashMap<String, List<Channel>>()
    private var archiveBack: Pair<Int, Int>? = null
    private val binFile: File get() = File(filesDir, if (store.activeProfile == 0) "playlist.bin" else "playlist_${store.activeProfile}.bin")
    private val volumeChoices = listOf(100, 90, 80, 70, 60, 50, 40, 30, 20, 10)
    private val scaleNames = listOf("Klein", "Normal", "Groß", "Sehr groß")
    private val scaleValues = listOf(0.85f, 1.0f, 1.2f, 1.4f)
    private val pickImageCode = 42

    private val handler = Handler(Looper.getMainLooper())
    private val hideStatusRunnable = Runnable { status(null) }
    private val retryRunnable = Runnable { startStream() }
    private val previewRunnable = Runnable {
        val ch = pendingPreview
        if (ch != null && store.preview && screen == Screen.BROWSE && browseKind == Kind.LIVE) loadStream(ch, false)
    }
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClock()
            if (screen == Screen.HOME) handler.postDelayed(this, 15000)
        }
    }

    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var statusView: TextView
    private val cacheFile: File get() = File(filesDir, if (store.activeProfile == 0) "playlist.m3u" else "playlist_${store.activeProfile}.m3u")
    private val bgFile by lazy { File(filesDir, "bg.jpg") }

    private var player: ExoPlayer? = null
    private var screen = Screen.HOME
    private var uiScale = 1f

    private var channels: List<Channel> = emptyList()
        set(v) { field = v; kindCache = null }
    private var kindCache: Map<Kind, List<Channel>>? = null
    private val seriesFolders = HashMap<String, List<Channel>>()
    private val seriesInfo = HashMap<String, String>()
    private var openSeries: String? = null
    private var openFolderPos = 0
    private var pcUnlockUntil = 0L
    private var settingsOkUntil = 0L
    private var pcFails = 0
    private var pcLockoutUntil = 0L
    private var headerEpgUrl = ""
    private var epg: Epg? = null

    // Startseite
    private var clockView: TextView? = null
    private var dateView: TextView? = null

    // Browse-Zustand
    private var browseKind = Kind.LIVE
    private var browseCat = 0
    private var browseQuery = ""
    private var catGroups: List<String> = emptyList()
    private var currentItems: List<Channel> = emptyList()
    private var chanList: ListView? = null
    private var chanAdapter: ChannelAdapter? = null
    private var pendingPreview: Channel? = null

    // Infofeld rechts neben der Senderliste
    private var infoName: TextView? = null
    private var infoTime: TextView? = null
    private var infoProgress: ProgressBar? = null
    private var infoDesc: TextView? = null
    private var infoNext: TextView? = null

    // Wiedergabe-Zustand
    private var streamChannel: Channel? = null
    private var playList: List<Channel> = emptyList()
    private var playIndex = 0
    private var playKind = Kind.LIVE
    private var retries = 0
    private var infoPending = false

    // ---------------------------------------------------------------- Lebenszyklus

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        Epg.offsetMs = store.epgShiftMin * 60_000L
        uiScale = store.uiScale
        buildRoot()
        applyBackground()
        applyMargin()

        showHome()
        store.migrateSecrets()
        loadCacheAsync()
        loadWeather(false)

        val url = store.playlistUrl()
        if (url.isNotBlank()) refreshPlaylist(url)
        startIntro { if (url.isBlank()) showAccountDialog() }
    }

    override fun onStart() {
        super.onStart()
        initPlayer()
        val ch = streamChannel
        if (ch != null && (screen == Screen.PLAYER || (screen == Screen.BROWSE && browseKind == Kind.LIVE))) {
            loadStream(ch, true)
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(previewRunnable)
        handler.removeCallbacks(boostRunnable)
        handler.removeCallbacks(stallRunnable)
        pcUnlockUntil = 0L
        settingsOkUntil = 0L
        savePos()
        if (streamChannel?.kind != Kind.LIVE) resumeAt = player?.currentPosition ?: 0L
        handler.removeCallbacks(savePosRunnable)
        player?.release()
        player = null
    }

    // ---------------------------------------------------------------- Grundgerüst

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density * uiScale).toInt()

    private fun ts(v: Float): Float = v * uiScale

    private fun accent(): Int = themes[store.theme.coerceIn(0, themes.size - 1)].accent

    private fun font(bold: Boolean): Typeface = when (store.fontStyle) {
        1 -> Typeface.create("sans-serif-condensed", if (bold) Typeface.BOLD else Typeface.NORMAL)
        2 -> if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        else -> Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun lightFont(): Typeface =
        if (store.fontStyle == 0) Typeface.create("sans-serif-light", Typeface.NORMAL) else font(false)

    private fun buildRoot() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        playerView = PlayerView(this).apply {
            useController = false
            isFocusable = false
            visibility = View.GONE
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        }
        applyResize()
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        statusView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = font(false)
            setBackgroundColor(0xCC000000.toInt())
            setPadding(24, 12, 24, 12)
            visibility = View.GONE
        }
        root.addView(
            statusView,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                setMargins(32, 32, 32, 32)
            }
        )
        setContentView(root)
    }

    private fun applyResize() {
        playerView.resizeMode = when (store.resize) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    private fun applyMargin() {
        val m = dp(marginDp[store.margin.coerceIn(0, marginDp.size - 1)])
        content.setPadding(m, m, m, m)
    }

    private fun applyBackground() {
        val bmp: Bitmap? = if (bgFile.exists()) {
            try {
                BitmapFactory.decodeFile(bgFile.path)
            } catch (e: Throwable) {
                null
            }
        } else null
        if (bmp != null) {
            val layers = arrayOf<Drawable>(
                BitmapDrawable(resources, bmp),
                ColorDrawable(0xB3000000.toInt() or (themes[store.theme].bg[0] and 0x00FFFFFF))
            )
            content.background = LayerDrawable(layers)
        } else {
            content.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                themes[store.theme.coerceIn(0, themes.size - 1)].bg
            )
        }
    }

    private fun setScreen(view: View) {
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        content.visibility = View.VISIBLE
    }

    private fun status(text: String?, autoHideMs: Long = 0) {
        handler.removeCallbacks(hideStatusRunnable)
        if (text.isNullOrEmpty()) {
            statusView.visibility = View.GONE
        } else {
            statusView.text = text
            statusView.visibility = View.VISIBLE
            if (autoHideMs > 0) handler.postDelayed(hideStatusRunnable, autoHideMs)
        }
    }

    private fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = ts(size)
            setTextColor(color)
            typeface = font(bold)
        }

    private fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight)

    private fun lpMargin(w: Int, h: Int, weight: Float, m: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(m, m, m, m) }

    private fun icon(res: Int, sizeDp: Int, color: Int = Color.WHITE): ImageView {
        val iv = ImageView(this)
        try {
            iv.setImageDrawable(resources.getDrawable(res, theme))
            iv.setColorFilter(color)
        } catch (t: Throwable) {
            // Icon fehlt: dann bleibt die Fläche leer
        }
        iv.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return iv
    }

    private fun tileBg(colors: IntArray?, orient: GradientDrawable.Orientation, focused: Boolean): GradientDrawable {
        val d = if (colors != null) {
            GradientDrawable(orient, colors)
        } else {
            GradientDrawable().apply { setColor(if (focused) 0x66FFFFFF else 0x33FFFFFF) }
        }
        d.cornerRadius = dp(16).toFloat()
        d.setStroke(dp(if (focused) 4 else 0), accent())
        return d
    }

    private fun focusEffect(v: View, bg: (Boolean) -> Drawable) {
        v.background = bg(false)
        v.setOnFocusChangeListener { view, focused ->
            view.background = bg(focused)
            val s = if (focused) 1.05f else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(120).start()
        }
    }

    /** Große, hochformatige Kachel mit Icon, Titel und Untertitel. */
    private fun tile(
        iconRes: Int, title: String, subtitle: String?, big: Boolean,
        colors: IntArray?, orient: GradientDrawable.Orientation, onClick: () -> Unit
    ): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { onClick() }
        }
        focusEffect(box) { f -> tileBg(colors, orient, f) }
        box.addView(icon(iconRes, if (big) 72 else 30))
        val t = label(title, if (big) 26f else 15f, Color.WHITE, true)
        t.gravity = Gravity.CENTER
        box.addView(t, lp(-2, -2).apply { topMargin = dp(if (big) 12 else 6) })
        if (subtitle != null) {
            val s = label(subtitle, if (big) 17f else 13f, 0xCCFFFFFF.toInt())
            s.gravity = Gravity.CENTER
            box.addView(s, lp(-2, -2))
        }
        return box
    }

    /** Flache, breite Kachel: Icon links, Text rechts. */
    private fun smallTile(iconRes: Int, title: String, colors: IntArray?, onClick: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { onClick() }
        }
        focusEffect(box) { f -> tileBg(colors, GradientDrawable.Orientation.LEFT_RIGHT, f) }
        box.addView(icon(iconRes, 30))
        box.addView(label(title, 20f, Color.WHITE, true), lp(-2, -2).apply { leftMargin = dp(12) })
        return box
    }

    private fun iconButton(iconRes: Int, onClick: () -> Unit): FrameLayout {
        val size = dp(52)
        val fl = FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
        }
        focusEffect(fl) { f ->
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (f) 0x77FFFFFF else 0x33FFFFFF)
                setStroke(dp(if (f) 3 else 0), accent())
            }
        }
        fl.addView(icon(iconRes, 26), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        fl.layoutParams = lpMargin(size, size, 0f, dp(5))
        return fl
    }

    // ---------------------------------------------------------------- Startseite

    @Suppress("DEPRECATION")
    private fun networkText(): String {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val ni = cm.activeNetworkInfo
            when {
                ni == null || !ni.isConnected -> "Offline"
                ni.type == ConnectivityManager.TYPE_ETHERNET -> "LAN verbunden"
                ni.type == ConnectivityManager.TYPE_WIFI -> "WLAN verbunden"
                else -> "Online"
            }
        } catch (e: Exception) {
            "unbekannt"
        }
    }

    private fun kindList(kind: Kind): List<Channel> {
        val m = kindCache ?: channels.groupBy { it.kind }.also { kindCache = it }
        return m[kind] ?: emptyList()
    }

    private fun count(kind: Kind): Int = kindList(kind).size

    private fun refreshAll() {
        val url = store.playlistUrl()
        if (url.isBlank()) showAccountDialog() else refreshPlaylist(url)
    }

    private fun updateClock() {
        val now = Date()
        clockView?.text = SimpleDateFormat("HH:mm", Locale.GERMANY).format(now)
        dateView?.text = SimpleDateFormat("EEEE, d. MMMM yyyy", Locale.GERMANY).format(now)
    }

    private fun showHome() {
        screen = Screen.HOME
        handler.removeCallbacks(previewRunnable)
        hidePlayer()

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(20), dp(40), dp(20))
        }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val timeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val clock = label("", 54f, Color.WHITE)
        clock.typeface = lightFont()
        val date = label("", 17f, 0xCCFFFFFF.toInt())
        timeBox.addView(clock)
        timeBox.addView(date)
        clockView = clock
        dateView = date
        top.addView(timeBox, lp(0, -2, 1f))
        top.addView(iconButton(R.drawable.ic_search) { showSearchDialog(Kind.LIVE) })
        top.addView(iconButton(R.drawable.ic_heart) { showBrowse(Kind.LIVE, 1) })
        top.addView(iconButton(R.drawable.ic_user) { gate { profileMenu() } })
        top.addView(iconButton(R.drawable.ic_refresh) { refreshAll() })
        page.addView(top, lp(-1, -2))

        val grid = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val live = tile(
            R.drawable.ic_live, "Live-TV", "${count(Kind.LIVE)} Sender", true,
            intArrayOf(0xFF00D49A.toInt(), 0xFF3A56E8.toInt()), GradientDrawable.Orientation.TOP_BOTTOM
        ) { showBrowse(Kind.LIVE, 0) }
        grid.addView(live, lpMargin(0, -1, 1f, dp(7)))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val movies = tile(
            R.drawable.ic_movie, "Filme", "${count(Kind.MOVIE)} Titel", true,
            intArrayOf(0xFFA23BB8.toInt(), 0xFF1E9BE8.toInt()), GradientDrawable.Orientation.LEFT_RIGHT
        ) { showBrowse(Kind.MOVIE, 0) }
        val series = tile(
            R.drawable.ic_series, "Serien", "${count(Kind.SERIES)} Folgen", true,
            intArrayOf(0xFFF50A55.toInt(), 0xFFFF9A1F.toInt()), GradientDrawable.Orientation.LEFT_RIGHT
        ) { showBrowse(Kind.SERIES, 0) }
        topRow.addView(movies, lpMargin(0, -1, 1f, dp(7)))
        topRow.addView(series, lpMargin(0, -1, 1f, dp(7)))
        right.addView(topRow, lp(-1, 0, 3f))

        val botRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val glass: IntArray? = null
        botRow.addView(smallTile(R.drawable.ic_heart, "Favoriten", glass) { showBrowse(Kind.LIVE, 1) }, lpMargin(0, -1, 1f, dp(7)))
        botRow.addView(smallTile(R.drawable.ic_settings, "Einstellungen", glass) { showSettings() }, lpMargin(0, -1, 1f, dp(7)))
        val wxTile = smallTile(R.drawable.ic_weather, weatherLabel(), glass) { showWeather() }
        weatherTitle = wxTile.getChildAt(1) as? TextView
        botRow.addView(wxTile, lpMargin(0, -1, 1f, dp(7)))
        right.addView(botRow, lp(-1, 0, 1f))
        grid.addView(right, lp(0, -1, 2f))
        page.addView(grid, lp(-1, 0, 1f))

        val sourceText = when {
            store.usesXtream() -> "Xtream"
            store.playlistUrl().isNotBlank() -> "M3U"
            else -> "keine Playlist"
        }
        page.addView(
            label("${if (store.profiles().size > 1) "Profil: ${store.profileName(store.activeProfile)}  ·  " else ""}${channels.size} Einträge  ·  ${networkText()}  ·  $sourceText", 14f, 0xAAFFFFFF.toInt()),
            lp(-2, -2).apply { topMargin = dp(6) }
        )

        setScreen(page)
        handler.removeCallbacks(clockRunnable)
        handler.post(clockRunnable)
        live.post { live.requestFocus() }
    }

    // ---------------------------------------------------------------- Liste mit Kategorien

    private fun groupOf(c: Channel): String = c.group.ifBlank { "Ohne Kategorie" }

    private fun visibleOfKind(kind: Kind): List<Channel> {
        val hidden = store.hiddenGroups
        val l = kindList(kind)
        return if (hidden.isEmpty()) l else l.filter { groupOf(it) !in hidden }
    }

    private class Row {
        lateinit var num: TextView
        lateinit var logo: ImageView
        lateinit var name: TextView
        lateinit var sub: TextView
    }

    private inner class ChannelAdapter : BaseAdapter() {
        var items: List<Channel> = emptyList()
        var favs: Set<String> = emptySet()
        var epgNow: Epg? = null
        var now: Long = 0L

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row: Row
            val v: View
            if (convertView == null) {
                row = Row()
                v = buildRow(row)
                v.tag = row
            } else {
                v = convertView
                row = v.tag as Row
            }
            val c = items[position]
            row.num.text = (position + 1).toString()
            row.name.text = (if (c.url in favs) "★ " else "") + c.name + (if (c.archiveDays > 0) "  📼" else "")
            var sub = c.group
            val info = seriesInfo[c.url]
            if (info != null) {
                sub = info
            } else if (c.kind == Kind.SERIES) {
                M3uParser.episode(c.name)?.let { sub = "Staffel ${it.season} · Folge ${it.episode}" }
            }
            val e = epgNow
            if (e != null && c.kind == Kind.LIVE) {
                val cur = e.nowNext(c, now).first
                if (cur != null) sub = cur.title
            }
            row.sub.text = sub
            if (store.logos) Logos.load(c.logo, row.logo) else row.logo.setImageDrawable(null)
            return v
        }
    }

    private fun buildRow(h: Row): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        h.num = label("", 15f, 0x99FFFFFF.toInt())
        row.addView(h.num, lp(dp(48), -2))
        h.logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        row.addView(h.logo, lp(dp(60), dp(38)).apply { rightMargin = dp(14) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        h.name = label("", 19f, Color.WHITE, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        h.sub = label("", 14f, 0xAAFFFFFF.toInt()).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(h.name)
        col.addView(h.sub)
        row.addView(col, lp(0, -2, 1f))
        return row
    }

    private fun styledAdapter(): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = ts(17f)
                v.typeface = font(false)
                v.maxLines = 1
                v.ellipsize = TextUtils.TruncateAt.END
                v.setPadding(dp(16), dp(12), dp(16), dp(12))
                return v
            }
        }

    private fun listBackground(alpha: Int): Int = (alpha shl 24) or 0x000000

    private fun showBrowse(kind: Kind, startCat: Int, selectPos: Int = -1, query: String = "") {
        screen = Screen.BROWSE
        browseKind = kind
        browseCat = startCat
        browseQuery = query
        if (selectPos < 0) openSeries = null
        handler.removeCallbacks(previewRunnable)
        val live = kind == Kind.LIVE
        if (!live) hidePlayer()
        infoName = null
        infoTime = null
        infoProgress = null
        infoDesc = null
        infoNext = null

        val title = when (kind) {
            Kind.LIVE -> "Live-TV"
            Kind.MOVIE -> "Filme"
            Kind.SERIES -> "Serien"
        }
        val base = visibleOfKind(kind)
        val items = if (query.isBlank()) base else base.filter { it.name.contains(query, ignoreCase = true) }
        val favs = store.favoriteSet()
        val unlockedNow = !pcActive() || pcUnlocked()
        var groups = orderGroups(items.map { groupOf(it) }.distinct())
        if (store.pcHide && !unlockedNow) groups = groups.filter { !groupLocked(it) }
        val groupCounts = items.groupingBy { groupOf(it) }.eachCount()
        val visItems = items.filter { !hiddenByPc(it) }
        val recentUrls = store.recent().toSet()

        val catLabels = ArrayList<String>()
        if (query.isBlank()) {
            catGroups = listOf("", "", "") + groups
            catLabels.add("Alle (${visItems.size})")
            catLabels.add("★ Favoriten (${visItems.count { it.url in favs }})")
            catLabels.add("🕘 Zuletzt gesehen (${visItems.count { it.url in recentUrls }})")
            groups.forEach { catLabels.add("${if (groupLocked(it) && !unlockedNow) "🔒 " else ""}$it (${groupCounts[it] ?: 0})") }
        } else {
            catGroups = listOf("")
            catLabels.add("Suchergebnisse (${items.size})")
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(16), dp(28), dp(12))
        }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val headerText = if (query.isBlank()) title else "$title  ·  Suche: $query"
        header.addView(label(headerText, 28f, accent(), true), lp(0, -2, 1f))
        header.addView(iconButton(R.drawable.ic_search) { showSearchDialog(kind) })
        header.addView(iconButton(R.drawable.ic_settings) { showSettings() })
        page.addView(header, lp(-1, -2))

        if (channels.isEmpty() || items.isEmpty()) {
            page.addView(
                label(
                    if (query.isBlank()) "Hier ist noch nichts. Trage unter Einstellungen → Zugangsdaten deine Playlist ein."
                    else "Nichts gefunden.",
                    18f
                ),
                lp(-2, -2).apply { topMargin = dp(24) }
            )
            setScreen(page)
            return
        }

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val catAdapter = styledAdapter()
        catAdapter.addAll(catLabels)
        val catList = ListView(this).apply {
            adapter = catAdapter
            background = GradientDrawable().apply { setColor(0x55000000); cornerRadius = dp(14).toFloat() }
            selector = ColorDrawable(0x55FFFFFF)
            divider = null
            isFocusable = true
        }

        val cAdapter = ChannelAdapter()
        chanAdapter = cAdapter
        val cList = ListView(this).apply {
            adapter = cAdapter
            background = GradientDrawable().apply { setColor(0x44000000); cornerRadius = dp(14).toFloat() }
            selector = ColorDrawable(0x55FFFFFF)
            divider = ColorDrawable(0x22FFFFFF)
            dividerHeight = 1
            isFocusable = true
        }
        chanList = cList

        catList.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (pos != browseCat || currentItems.isEmpty()) {
                    openSeries = null
                    fillChannels(pos)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        catList.setOnItemClickListener { _, _, pos, _ ->
            openSeries = null
            fillChannels(pos)
            cList.requestFocus()
        }

        cList.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val ch = currentItems.getOrNull(pos)
                updateInfoPane(ch)
                if (live && ch != null && cList.hasFocus() && isReal(ch)) schedulePreview(ch)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        cList.setOnFocusChangeListener { _, has ->
            if (has) {
                val ch = currentItems.getOrNull(cList.selectedItemPosition)
                if (ch != null) {
                    updateInfoPane(ch)
                    if (live && isReal(ch)) schedulePreview(ch)
                }
            }
        }
        cList.setOnItemClickListener { _, _, pos, _ ->
            val ch = currentItems.getOrNull(pos)
            when {
                ch == null -> {}
                ch.url.startsWith("lock://") -> askPin("PIN für gesperrte Kategorie", unlock = true) {
                    fillChannels(browseCat)
                    showBrowse(browseKind, browseCat, -1, browseQuery)
                }
                ch.url.startsWith("xseries://") -> openXSeries(ch, pos)
                ch.url.startsWith("series://") -> {
                    openFolderPos = pos
                    openSeries = ch.url
                    fillChannels(browseCat)
                    cList.setSelection(0)
                }
                else -> play(currentItems, pos)
            }
        }
        cList.setOnItemLongClickListener { _, _, pos, _ ->
            currentItems.getOrNull(pos)?.let { channelMenu(it, pos) }
            true
        }

        body.addView(catList, lpMargin(0, -1, 2f, dp(5)))
        body.addView(cList, lpMargin(0, -1, if (live) 4.4f else 7f, dp(5)))

        if (live) {
            val pane = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val holder = AspectRatioFrameLayout(this).apply {
                setAspectRatio(16f / 9f)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                setBackgroundColor(Color.BLACK)
            }
            holder.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> positionPlayer(v) }
            pane.addView(holder, lp(-1, -2))

            val name = label("", 19f, Color.WHITE, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val time = label("", 15f, accent(), true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progress = 0
                progressDrawable.setColorFilter(accent(), android.graphics.PorterDuff.Mode.SRC_IN)
            }
            val desc = label("", 14f, 0xDDFFFFFF.toInt()).apply {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            }
            val next = label("", 14f, 0xAAFFFFFF.toInt()).apply {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            }
            pane.addView(name, lp(-1, -2).apply { topMargin = dp(10) })
            pane.addView(time, lp(-1, -2))
            pane.addView(bar, lp(-1, dp(8)).apply { topMargin = dp(6); bottomMargin = dp(6) })
            pane.addView(desc, lp(-1, -2))
            pane.addView(next, lp(-1, -2).apply { topMargin = dp(10) })
            infoName = name
            infoTime = time
            infoProgress = bar
            infoDesc = desc
            infoNext = next
            body.addView(pane, lpMargin(0, -1, 3.8f, dp(5)))
        }
        page.addView(body, lp(-1, 0, 1f).apply { topMargin = dp(6) })

        page.addView(
            label("OK = Vollbild  ·  OK lange drücken = Menü (Favorit, Archiv)  ·  Zurück = Startseite", 13f, 0xAAFFFFFF.toInt()),
            lp(-2, -2).apply { topMargin = dp(6) }
        )

        setScreen(page)

        val cat = startCat.coerceIn(0, catLabels.size - 1)
        fillChannels(cat)
        catList.setSelection(cat)
        if (selectPos >= 0) {
            cList.setSelection(selectPos)
            cList.post { cList.requestFocus() }
        } else {
            catList.post { catList.requestFocus() }
        }
    }

    private fun fillChannels(cat: Int) {
        browseCat = cat
        val kind = browseKind
        val base = visibleOfKind(kind)
        val items = if (browseQuery.isBlank()) base else base.filter { it.name.contains(browseQuery, ignoreCase = true) }
        val favs = store.favoriteSet()
        val open = openSeries
        var list: List<Channel>
        var folders = false
        var sortIt = false
        if (open != null && seriesFolders.containsKey(open)) {
            list = seriesFolders[open] ?: emptyList()
        } else {
            openSeries = null
            val vis = items.filter { !hiddenByPc(it) }
            if (browseQuery.isNotBlank()) {
                list = vis; folders = kind == Kind.SERIES; sortIt = true
            } else when (cat) {
                0 -> { list = vis; folders = kind == Kind.SERIES; sortIt = true }
                1 -> list = vis.filter { it.url in favs }
                2 -> {
                    val byUrl = vis.associateBy { it.url }
                    list = store.recent().mapNotNull { byUrl[it] }
                }
                else -> {
                    val g = catGroups.getOrNull(cat) ?: ""
                    val inGroup = items.filter { groupOf(it) == g }
                    if (inGroup.isNotEmpty() && inGroup.all { hiddenByPc(it) } && groupLocked(g)) {
                        list = listOf(Channel("🔒 Gesperrt – OK drücken und PIN eingeben", "lock://$g", g, kind))
                    } else {
                        list = inGroup.filter { !hiddenByPc(it) }; folders = kind == Kind.SERIES; sortIt = true
                    }
                }
            }
            if (sortIt && kind != Kind.LIVE && store.sortAz) list = list.sortedWith { a, b -> naturalCmp.compare(a.name, b.name) }
            if (folders) list = buildFolders(list)
        }
        currentItems = list
        val adapter = chanAdapter ?: return
        adapter.items = currentItems
        adapter.favs = favs
        adapter.epgNow = epg
        adapter.now = System.currentTimeMillis()
        adapter.notifyDataSetChanged()
        if (currentItems.isEmpty()) updateInfoPane(null)
    }

    private fun toggleFavorite(pos: Int) {
        val ch = currentItems.getOrNull(pos) ?: return
        if (!isReal(ch)) {
            status("Favorit nur für einzelne Folgen und Sender", 2000)
            return
        }
        val now = store.toggleFavorite(ch.url)
        status(if (now) "★ Favorit gespeichert" else "Favorit entfernt", 1500)
        val list = chanList
        fillChannels(browseCat)
        val newPos = pos.coerceAtMost((currentItems.size - 1).coerceAtLeast(0))
        list?.setSelection(newPos)
    }

    private fun showSearchDialog(kind: Kind) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Name eingeben"
            setSingleLine(true)
            setText(if (browseKind == kind) browseQuery else "")
        }
        AlertDialog.Builder(this)
            .setTitle(
                when (kind) {
                    Kind.LIVE -> "Live-TV durchsuchen"
                    Kind.MOVIE -> "Filme durchsuchen"
                    Kind.SERIES -> "Serien durchsuchen"
                }
            )
            .setView(input)
            .setPositiveButton("Suchen") { _, _ ->
                showBrowse(kind, 0, -1, input.text.toString().trim())
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---------------------------------------------------------------- Infofeld

    private fun updateInfoPane(ch: Channel?) {
        val name = infoName ?: return
        val time = infoTime ?: return
        val bar = infoProgress ?: return
        val desc = infoDesc ?: return
        val next = infoNext ?: return
        if (ch == null) {
            name.text = ""
            time.text = ""
            bar.progress = 0
            desc.text = ""
            next.text = ""
            return
        }
        name.text = ch.name
        val e = epg
        if (e == null) {
            time.text = "Kein Programmführer geladen"
            bar.progress = 0
            desc.text = ""
            next.text = ""
            return
        }
        val now = System.currentTimeMillis()
        val (cur, upcoming) = e.upcoming(ch, now, 3)
        if (cur != null) {
            time.text = "${hm(cur.start)} – ${hm(cur.stop)}   ${cur.title}"
            val span = (cur.stop - cur.start).coerceAtLeast(1L)
            bar.progress = (((now - cur.start) * 1000L) / span).toInt().coerceIn(0, 1000)
            desc.text = cur.desc
        } else {
            time.text = "Keine Sendungsinfo"
            bar.progress = 0
            desc.text = ""
        }
        next.text = upcoming.joinToString("\n") { "${hm(it.start)}   ${it.title}" }
    }

    private fun positionPlayer(holder: View) {
        if (screen != Screen.BROWSE || browseKind != Kind.LIVE) return
        if (holder.width <= 0 || holder.height <= 0) return
        val a = IntArray(2)
        val b = IntArray(2)
        holder.getLocationOnScreen(a)
        root.getLocationOnScreen(b)
        val old = playerView.layoutParams as? FrameLayout.LayoutParams
        val x = a[0] - b[0]
        val y = a[1] - b[1]
        if (old != null && old.width == holder.width && old.height == holder.height &&
            old.leftMargin == x && old.topMargin == y && playerView.visibility == View.VISIBLE
        ) return
        val lp = FrameLayout.LayoutParams(holder.width, holder.height, Gravity.TOP or Gravity.START)
        lp.leftMargin = x
        lp.topMargin = y
        playerView.layoutParams = lp
        playerView.visibility = View.VISIBLE
    }

    private fun schedulePreview(ch: Channel) {
        pendingPreview = ch
        handler.removeCallbacks(previewRunnable)
        if (!store.preview || !isReal(ch)) return
        handler.postDelayed(previewRunnable, (previewDelays[store.previewDelayIdx.coerceIn(0, 3)] * 1000).toLong())
    }

    // ---------------------------------------------------------------- Einstellungen

    private fun showSettings() = gate { showSettingsInner() }

    private fun showSettingsInner() {
        screen = Screen.SETTINGS
        handler.removeCallbacks(previewRunnable)
        hidePlayer()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(20), dp(40), dp(16))
        }
        page.addView(label("Einstellungen", 34f, accent(), true), lp(-2, -2))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val w = dp(230)
        val h = dp(112)
        val o = GradientDrawable.Orientation.TL_BR

        fun st(res: Int, title: String, sub: String?, action: () -> Unit): LinearLayout =
            tile(res, title, sub, false, null, o, action)

        fun row(vararg tiles: View): LinearLayout {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
            tiles.forEach { r.addView(it, lpMargin(w, h, 0f, dp(7))) }
            return r
        }

        val accountTile = st(R.drawable.ic_user, "Zugangsdaten", if (store.usesXtream()) "Xtream" else "M3U") { showAccountDialog() }
        grid.addView(
            row(
                accountTile,
                st(R.drawable.ic_wifi, "Netzwerk / WLAN", networkText()) { openNetworkSettings() },
                st(R.drawable.ic_refresh, "Playlist aktualisieren", null) { refreshAll() },
                st(R.drawable.ic_folder, "Kategorien verwalten", null) { manageCategories() }
            )
        )
        grid.addView(
            row(
                st(R.drawable.ic_tune, "Player", "Spulen · Ton · Format") { playerSettings() },
                st(R.drawable.ic_text, "Darstellung", "Größe · Rand · Schrift · Farbe") { appearanceMenu() },
                st(R.drawable.ic_image, "Hintergrundbild", null) { backgroundMenu() },
                st(R.drawable.ic_calendar, "Programmführer (EPG)", null) { epgDialog() }
            )
        )
        grid.addView(
            row(
                st(R.drawable.ic_tune, "Leistung", "Puffer · Vorschau · Intro") { perfMenu() },
                st(R.drawable.ic_weather, "Wetter", if (store.wxName.isBlank()) "Ort wählen" else store.wxName) { weatherSettings() },
                st(R.drawable.ic_trash, "Cache leeren", null) { clearCache() },
                st(R.drawable.ic_info, "Info und Tasten", "Version 2.0") { showInfo() }
            )
        )
        grid.addView(
            row(
                st(R.drawable.ic_settings, "Weitere Einstellungen", "Android-System") { openSystemSettings() },
                st(R.drawable.ic_lock, "Jugendschutz", if (pcActive()) "PIN aktiv" else "Aus") { pcMenuEntry() },
                st(R.drawable.ic_folder, "Sortierung", if (store.sortAz) "A–Z" else "Original") { sortMenu() },
                st(R.drawable.ic_user, "Profile (Kunden)", store.profileName(store.activeProfile)) { profileMenu() }
            )
        )

        val scroll = ScrollView(this).apply { addView(grid, FrameLayout.LayoutParams(-1, -2)) }
        page.addView(scroll, lp(-1, 0, 1f))

        setScreen(page)
        accountTile.post { accountTile.requestFocus() }
    }

    private fun scaleIndex(): Int {
        var best = 1
        var diff = Float.MAX_VALUE
        scaleValues.forEachIndexed { i, v ->
            val d = Math.abs(v - store.uiScale)
            if (d < diff) {
                diff = d
                best = i
            }
        }
        return best
    }

    // ---- Darstellung

    private fun appearanceMenu() {
        val items = arrayOf(
            "Größe der App-Darstellung: ${scaleNames[scaleIndex()]}",
            "Bildrand (gegen abgeschnittene Ränder): ${marginNames[store.margin.coerceIn(0, 4)]}",
            "Schriftstil: ${fontNames[store.fontStyle.coerceIn(0, 2)]}",
            "Farbschema: ${themes[store.theme.coerceIn(0, themes.size - 1)].name}"
        )
        AlertDialog.Builder(this)
            .setTitle("Darstellung")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickScale()
                    1 -> pickMargin()
                    2 -> pickFont()
                    else -> pickTheme()
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun appearanceChanged() {
        applyMargin()
        applyBackground()
        showSettings()
        appearanceMenu()
    }

    private fun pickScale() {
        AlertDialog.Builder(this)
            .setTitle("Größe der App-Darstellung")
            .setSingleChoiceItems(scaleNames.toTypedArray(), scaleIndex()) { d, which ->
                store.uiScale = scaleValues[which]
                uiScale = scaleValues[which]
                d.dismiss()
                appearanceChanged()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun pickMargin() {
        AlertDialog.Builder(this)
            .setTitle("Bildrand")
            .setSingleChoiceItems(marginNames.toTypedArray(), store.margin.coerceIn(0, 4)) { d, which ->
                store.margin = which
                d.dismiss()
                appearanceChanged()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun pickFont() {
        AlertDialog.Builder(this)
            .setTitle("Schriftstil")
            .setSingleChoiceItems(fontNames.toTypedArray(), store.fontStyle.coerceIn(0, 2)) { d, which ->
                store.fontStyle = which
                d.dismiss()
                appearanceChanged()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun pickTheme() {
        AlertDialog.Builder(this)
            .setTitle("Farbschema")
            .setSingleChoiceItems(themes.map { it.name }.toTypedArray(), store.theme.coerceIn(0, themes.size - 1)) { d, which ->
                store.theme = which
                d.dismiss()
                appearanceChanged()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun openNetworkSettings() {
        try {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            openSystemSettings()
        } catch (e: SecurityException) {
            openSystemSettings()
        }
    }

    private fun openSystemSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (e: Exception) {
            status("Systemeinstellungen konnten nicht geöffnet werden", 3000)
        }
    }

    private fun manageCategories() {
        if (channels.isEmpty()) {
            status("Zuerst die Playlist laden", 2500)
            return
        }
        val all = channels.map { groupOf(it) }.distinct().sorted()
        val hidden = store.hiddenGroups
        val checked = BooleanArray(all.size) { all[it] !in hidden }
        AlertDialog.Builder(this)
            .setTitle("Sichtbare Kategorien")
            .setMultiChoiceItems(all.toTypedArray(), checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Speichern") { _, _ ->
                val newHidden = HashSet<String>()
                all.forEachIndexed { i, g -> if (!checked[i]) newHidden.add(g) }
                store.hiddenGroups = newHidden
                status("Kategorien gespeichert", 2000)
            }
            .setNeutralButton("Alle zeigen") { _, _ ->
                store.hiddenGroups = emptySet()
                status("Alle Kategorien sichtbar", 2000)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun clearCache() {
        runCatching { cacheFile.delete() }
        runCatching { binFile.delete() }
        runCatching { cacheDir.deleteRecursively() }
        status("Cache geleert", 2000)
        val url = store.playlistUrl()
        if (url.isNotBlank()) refreshPlaylist(url)
    }

    // ---- Player-Einstellungen

    private fun resumeName() = arrayOf("Automatisch", "Nachfragen", "Aus")[store.resumeMode.coerceIn(0, 2)]

    private fun playerSettings() {
        val items = arrayOf(
            "Player-Engine, Stream-Format, Kennung …",
            "Film/Serie – Spulschritt vorwärts: ${store.fwdSec} Sekunden",
            "Film/Serie – Spulschritt zurück: ${store.backSec} Sekunden",
            "Schneller spulen beim Gedrückthalten: ${onOff(store.accelSeek)}",
            "Film/Serie – Fortsetzen: ${resumeName()}",
            "Lautstärke in der App: ${store.volume} %",
            "Bildschirmformat: ${resizeNames[store.resize]}",
            "Bevorzugte Tonspur: ${audioLangNames[store.prefAudio]}",
            "Standard-Untertitel: ${subLangNames[store.prefSub]}",
            "EPG-Zeitverschiebung: ${shiftText(store.epgShiftMin)}"
        )
        AlertDialog.Builder(this)
            .setTitle("Player")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> engineMenu()
                    1 -> pickSeek(true)
                    2 -> pickSeek(false)
                    3 -> { store.accelSeek = !store.accelSeek; playerSettings() }
                    4 -> pickResume()
                    5 -> pickVolume()
                    7 -> pickLang(true)
                    8 -> pickLang(false)
                    9 -> pickShift()
                    else -> pickResize()
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private val audioLangNames = arrayOf("Aus", "Deutsch", "Türkisch", "Englisch", "Französisch", "Spanisch")
    private val audioLangCodes = arrayOf("", "de", "tr", "en", "fr", "es")
    private val subLangNames = arrayOf("Aus", "Deutsch", "Türkisch", "Englisch")
    private val subLangCodes = arrayOf("", "de", "tr", "en")

    private fun shiftText(min: Int) = if (min == 0) "keine" else "${if (min > 0) "+" else "−"}${Math.abs(min) / 60}${if (Math.abs(min) % 60 != 0) ",5" else ""} Std."

    private fun pickLang(audio: Boolean) {
        val names = if (audio) audioLangNames else subLangNames
        AlertDialog.Builder(this)
            .setTitle(if (audio) "Bevorzugte Tonspur" else "Standard-Untertitel")
            .setSingleChoiceItems(names, if (audio) store.prefAudio else store.prefSub) { d, which ->
                if (audio) store.prefAudio = which else store.prefSub = which
                applyLangPrefs()
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    private fun applyLangPrefs() {
        val p = player ?: return
        val b = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(audioLangCodes[store.prefAudio].ifEmpty { null })
        val sl = subLangCodes[store.prefSub]
        if (sl.isEmpty()) b.setPreferredTextLanguage(null).setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
        else b.setPreferredTextLanguage(sl).setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
        p.trackSelectionParameters = b.build()
    }

    private fun pickShift() {
        val vals = (-24..24).map { it * 30 }
        val names = vals.map { shiftText(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("EPG-Zeitverschiebung")
            .setSingleChoiceItems(names, vals.indexOf(store.epgShiftMin).coerceAtLeast(24)) { d, which ->
                store.epgShiftMin = vals[which]
                Epg.offsetMs = vals[which] * 60_000L
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    private fun pickSeek(forward: Boolean) {
        val names = seekChoices.map { if (it >= 60) "${it / 60} Minute${if (it >= 120) "n" else ""}${if (it % 60 != 0) " ${it % 60} s" else ""}" else "$it Sekunden" }.toTypedArray()
        val curVal = if (forward) store.fwdSec else store.backSec
        val cur = seekChoices.indexOf(curVal).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(if (forward) "Spulschritt vorwärts (Rechts)" else "Spulschritt zurück (Links)")
            .setSingleChoiceItems(names, cur) { d, which ->
                if (forward) store.fwdSec = seekChoices[which] else store.backSec = seekChoices[which]
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    private fun pickResume() {
        AlertDialog.Builder(this)
            .setTitle("Film/Serie fortsetzen")
            .setSingleChoiceItems(arrayOf("Automatisch weiterspielen", "Nachfragen", "Aus (immer von vorn)"), store.resumeMode) { d, which ->
                store.resumeMode = which
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    private fun pickVolume() {
        val names = volumeChoices.map { "$it %" }.toTypedArray()
        val cur = volumeChoices.indexOf(store.volume).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Lautstärke in der App")
            .setSingleChoiceItems(names, cur) { d, which ->
                store.volume = volumeChoices[which]
                player?.volume = store.volume / 100f
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    private fun pickResize() {
        AlertDialog.Builder(this)
            .setTitle("Bildschirmformat")
            .setSingleChoiceItems(resizeNames.toTypedArray(), store.resize) { d, which ->
                store.resize = which
                applyResize()
                d.dismiss()
                playerSettings()
            }
            .show()
    }

    // ---- Zugangsdaten

    private fun showAccountDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        fun addField(hint: String, value: String, type: Int): EditText {
            val e = EditText(this).apply {
                setSingleLine(true)
                this.hint = hint
                setText(value)
                inputType = type
            }
            box.addView(e, LinearLayout.LayoutParams(-1, -2))
            return e
        }
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val plain = InputType.TYPE_CLASS_TEXT
        val visiblePass = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

        box.addView(TextView(this).apply {
            text = "Xtream-Zugang (Server, Benutzername, Passwort)"
            setTextColor(Color.WHITE)
        })
        val server = addField("Server-URL, z. B. http://server.de:8080", store.server, uri)
        val user = addField("Benutzername", store.user, plain)
        val pass = addField("Passwort", store.pass, visiblePass)
        box.addView(TextView(this).apply {
            text = "\noder M3U-Wiedergabeliste (wird genutzt, wenn Server oder Benutzer leer ist)"
            setTextColor(Color.WHITE)
        })
        val m3u = addField("http://…/playlist.m3u", store.url, uri)

        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("Zugangsdaten")
            .setView(scroll)
            .setPositiveButton("Speichern") { _, _ ->
                store.server = server.text.toString().trim()
                store.user = user.text.toString().trim()
                store.pass = pass.text.toString()
                store.url = m3u.text.toString().trim()
                if (store.playlistUrl().isNotBlank()) refreshPlaylist(store.playlistUrl())
                else status("Keine Zugangsdaten eingetragen", 3000)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---- EPG

    private fun epgDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(store.epgManual)
            hint = "leer = automatisch"
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        val auto = store.epgUrl(headerEpgUrl)
        box.addView(TextView(this).apply {
            text = "EPG-Adresse (XMLTV, auch .gz). Leer lassen, dann nutzt die App " +
                "automatisch die Adresse aus der Playlist oder dem Xtream-Zugang.\n" +
                "Aktuell: " + (if (auto.isBlank()) "keine" else "gefunden") +
                (epg?.let { "  ·  ${it.size()} Sender mit Programm" } ?: "")
            setTextColor(Color.WHITE)
        })
        box.addView(input, LinearLayout.LayoutParams(-1, -2))
        AlertDialog.Builder(this)
            .setTitle("Programmführer (EPG)")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern und laden") { _, _ ->
                store.epgManual = input.text.toString().trim()
                loadEpg(true)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun loadEpg(verbose: Boolean = false) {
        val url = store.epgUrl(headerEpgUrl)
        if (url.isBlank()) {
            epg = null
            if (verbose) status("Keine EPG-Adresse vorhanden", 3000)
            return
        }
        if (verbose) status("EPG wird geladen …")
        val epgPid = store.activeProfile
        val live = channels.filter { it.kind == Kind.LIVE }
        val ids = live.mapNotNull { it.tvgId.takeIf { s -> s.isNotEmpty() } }.toHashSet()
        val names = live.map { Epg.norm(it.name) }.toHashSet()
        val arc = live.filter { it.archiveDays > 0 }
        val arcIds = arc.mapNotNull { it.tvgId.takeIf { s -> s.isNotEmpty() } }.toHashSet()
        val arcNames = arc.map { Epg.norm(it.name) }.toHashSet()
        val epgFile = File(cacheDir, "epg_$epgPid.xml")
        Thread {
            try {
                val fresh = !verbose && epgFile.exists() && System.currentTimeMillis() - epgFile.lastModified() < 6 * 3600_000L
                if (!fresh) {
                    try {
                        val tmp = File(epgFile.path + ".tmp")
                        openStream(url).use { i -> tmp.outputStream().use { o -> i.copyTo(o, 65536) } }
                        epgFile.delete()
                        tmp.renameTo(epgFile)
                    } catch (t: Throwable) {
                        if (!epgFile.exists()) throw t
                    }
                }
                val loaded = epgFile.inputStream().use { Epg.load(it, System.currentTimeMillis(), ids, names, arcIds, arcNames) }
                handler.post {
                    if (epgPid != store.activeProfile) return@post
                    epg = loaded
                    status("EPG geladen: ${loaded.size()} Sender", 2500)
                    if (screen == Screen.BROWSE && browseKind == Kind.LIVE) {
                        val pos = chanList?.selectedItemPosition ?: 0
                        fillChannels(browseCat)
                        chanList?.setSelection(pos.coerceAtLeast(0))
                        updateInfoPane(currentItems.getOrNull(pos.coerceAtLeast(0)))
                    }
                }
            } catch (t: Throwable) {
                handler.post { status("EPG-Fehler: ${t.message}", 4000) }
            }
        }.start()
    }

    // ---- Hintergrundbild

    private fun backgroundMenu() {
        val items = arrayOf(
            "Bild aus Datei oder von USB-Stick wählen",
            "Bild von Internet-Adresse laden",
            "Standard-Hintergrund wiederherstellen"
        )
        AlertDialog.Builder(this)
            .setTitle("Hintergrundbild")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickBackgroundFile()
                    1 -> backgroundFromUrl()
                    else -> {
                        runCatching { bgFile.delete() }
                        applyBackground()
                        status("Standard-Hintergrund aktiv", 2000)
                    }
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun pickBackgroundFile() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, pickImageCode)
        } catch (e: Exception) {
            status("Keine Dateiauswahl auf diesem Fernseher. Nutze die Internet-Adresse.", 5000)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickImageCode || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        status("Bild wird übernommen …")
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { readLimited(it) }
                    ?: throw IOException("Datei nicht lesbar")
                finishBackground(bytes)
            } catch (t: Throwable) {
                handler.post { status("Bild-Fehler: ${t.message}", 4000) }
            }
        }.start()
    }

    private fun backgroundFromUrl() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = "https://…/bild.jpg"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Internet-Adresse des Bildes")
            .setView(input)
            .setPositiveButton("Laden") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isEmpty()) return@setPositiveButton
                status("Bild wird geladen …")
                Thread {
                    try {
                        val bytes = openStream(url).use { readLimited(it) }
                        finishBackground(bytes)
                    } catch (t: Throwable) {
                        handler.post { status("Bild-Fehler: ${t.message}", 4000) }
                    }
                }.start()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32768)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > 20_000_000) throw IOException("Bild ist zu groß")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun finishBackground(bytes: ByteArray) {
        val ok = saveBackground(bytes)
        handler.post {
            if (ok) {
                applyBackground()
                status("Hintergrundbild gesetzt", 2500)
            } else {
                status("Das Bild konnte nicht gelesen werden", 4000)
            }
        }
    }

    private fun saveBackground(bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1920 && bounds.outHeight / (sample * 2) >= 1080) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return false

        val target = 16f / 9f
        val ratio = src.width.toFloat() / src.height
        val cw: Int
        val ch: Int
        if (ratio > target) {
            ch = src.height
            cw = (src.height * target).toInt()
        } else {
            cw = src.width
            ch = (src.width / target).toInt()
        }
        val cropped = Bitmap.createBitmap(src, (src.width - cw) / 2, (src.height - ch) / 2, cw, ch)
        val scaled = Bitmap.createScaledBitmap(cropped, 1920, 1080, true)
        bgFile.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return true
    }

    // ---- Info

    private fun hostOf(url: String): String =
        try {
            URL(url).host
        } catch (e: Exception) {
            "?"
        }


    // ---------------------------------------------------------------- Startanimation

    private fun startIntro(done: () -> Unit) {
        val mode = store.introMode
        if (mode == 2) { done(); return }
        val th = themes[store.theme.coerceIn(0, themes.size - 1)]
        val v = IntroView(this, th.accent, th.bg[0], mode == 1) {
            introView?.let { root.removeView(it) }
            introView = null
            done()
        }
        introView = v
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
    }

    private fun skipIntro(): Boolean {
        val v = introView ?: return false
        v.skip()
        return true
    }

    // ---------------------------------------------------------------- Wetter

    private fun wmo(code: Int): String = when (code) {
        0 -> "Klar"; 1 -> "Überwiegend klar"; 2 -> "Teils bewölkt"; 3 -> "Bedeckt"
        45, 48 -> "Nebel"
        51, 53, 55, 56, 57 -> "Nieselregen"
        61 -> "Leichter Regen"; 63 -> "Regen"; 65 -> "Starker Regen"; 66, 67 -> "Gefrierender Regen"
        71, 73, 75, 77 -> "Schneefall"
        80, 81, 82 -> "Regenschauer"
        85, 86 -> "Schneeschauer"
        95 -> "Gewitter"; 96, 99 -> "Gewitter mit Hagel"
        else -> "Wetter"
    }

    private fun weatherLabel(): String {
        if (store.wxName.isBlank()) return "Wetter"
        val j = runCatching { org.json.JSONObject(store.wxCache) }.getOrNull() ?: return store.wxName
        val cur = j.optJSONObject("current") ?: return store.wxName
        return "${Math.round(cur.optDouble("temperature_2m"))}° · ${store.wxName}"
    }

    private fun updateWeatherTile() {
        val tv = weatherTitle ?: return
        if (screen == Screen.HOME) tv.text = weatherLabel()
    }

    private fun loadWeather(force: Boolean) {
        if (store.wxName.isBlank()) return
        if (!force && store.wxCache.isNotBlank() && System.currentTimeMillis() - store.wxTime < 30 * 60_000L) return
        val f = store.wxFahrenheit
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${store.wxLat}&longitude=${store.wxLon}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=4" +
            (if (f) "&temperature_unit=fahrenheit&wind_speed_unit=mph" else "")
        Thread {
            try {
                val text = openStream(url).use { String(it.readBytes(), Charsets.UTF_8) }
                org.json.JSONObject(text)
                handler.post {
                    store.wxCache = text
                    store.wxTime = System.currentTimeMillis()
                    updateWeatherTile()
                }
            } catch (t: Throwable) {
                handler.post { if (force) status("Wetter-Fehler: ${t.message}", 4000) }
            }
        }.start()
    }

    private fun showWeather() {
        if (store.wxName.isBlank()) { pickCity(); return }
        val j = runCatching { org.json.JSONObject(store.wxCache) }.getOrNull()
        val cur = j?.optJSONObject("current")
        val msg = if (cur == null) {
            "Keine Wetterdaten vorhanden.\nOrt: ${store.wxName}"
        } else {
            val u = if (store.wxFahrenheit) "°F" else "°C"
            val ws = if (store.wxFahrenheit) "mph" else "km/h"
            val sb = StringBuilder()
            sb.append("${store.wxName}\n\n")
            sb.append("${Math.round(cur.optDouble("temperature_2m"))}$u  ·  ${wmo(cur.optInt("weather_code"))}\n")
            sb.append("Gefühlt ${Math.round(cur.optDouble("apparent_temperature"))}$u  ·  Wind ${Math.round(cur.optDouble("wind_speed_10m"))} $ws  ·  Luftfeuchte ${cur.optInt("relative_humidity_2m")} %\n\n")
            val d = j!!.optJSONObject("daily")
            if (d != null) {
                val days = d.optJSONArray("time")
                for (i in 0 until (days?.length() ?: 0)) {
                    val name = when (i) {
                        0 -> "Heute"
                        1 -> "Morgen"
                        else -> {
                            val dt = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).parse(days!!.getString(i))
                            SimpleDateFormat("EEEE", Locale.GERMANY).format(dt!!)
                        }
                    }
                    val rain = d.optJSONArray("precipitation_probability_max")?.optInt(i, -1) ?: -1
                    sb.append(
                        "$name:  ${Math.round(d.getJSONArray("temperature_2m_min").getDouble(i))}° / ${Math.round(d.getJSONArray("temperature_2m_max").getDouble(i))}°  " +
                            "${wmo(d.getJSONArray("weather_code").getInt(i))}${if (rain >= 0) " ($rain %)" else ""}\n"
                    )
                }
            }
            sb.toString()
        }
        AlertDialog.Builder(this)
            .setTitle("Wetter")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .setNeutralButton("Ort ändern") { _, _ -> pickCity() }
            .setNegativeButton("Aktualisieren") { _, _ -> loadWeather(true) }
            .show()
    }

    private fun pickCity() {
        val input = EditText(this).apply {
            hint = "Stadt oder Ort, z. B. Hamburg"
            setSingleLine()
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle("Ort für das Wetter")
            .setView(input)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("Suchen") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) searchCity(q)
            }
            .show()
    }

    private fun searchCity(q: String) {
        status("Suche …")
        Thread {
            try {
                val url = "https://geocoding-api.open-meteo.com/v1/search?name=${java.net.URLEncoder.encode(q, "UTF-8")}&count=6&language=de&format=json"
                val text = openStream(url).use { String(it.readBytes(), Charsets.UTF_8) }
                val arr = org.json.JSONObject(text).optJSONArray("results")
                handler.post {
                    status(null)
                    if (arr == null || arr.length() == 0) {
                        status("Nichts gefunden.", 3000)
                        return@post
                    }
                    val names = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        names.add(listOf(o.optString("name"), o.optString("admin1"), o.optString("country")).filter { it.isNotBlank() }.joinToString(", "))
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Ort wählen")
                        .setItems(names.toTypedArray()) { _, which ->
                            val o = arr.getJSONObject(which)
                            store.wxName = o.optString("name")
                            store.wxLat = o.optDouble("latitude").toFloat()
                            store.wxLon = o.optDouble("longitude").toFloat()
                            store.wxCache = ""
                            store.wxTime = 0L
                            status("Ort gespeichert: ${store.wxName}", 2500)
                            updateWeatherTile()
                            loadWeather(true)
                            if (screen == Screen.SETTINGS) showSettings()
                        }
                        .setNegativeButton("Abbrechen", null)
                        .show()
                }
            } catch (t: Throwable) {
                handler.post { status("Fehler: ${t.message}", 4000) }
            }
        }.start()
    }

    private fun weatherSettings() {
        val items = arrayOf(
            "Ort: ${if (store.wxName.isBlank()) "nicht gewählt" else store.wxName}",
            "Einheit: ${if (store.wxFahrenheit) "°F" else "°C"}",
            "Wetter anzeigen"
        )
        AlertDialog.Builder(this)
            .setTitle("Wetter")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickCity()
                    1 -> {
                        store.wxFahrenheit = !store.wxFahrenheit
                        store.wxCache = ""; store.wxTime = 0L
                        loadWeather(true)
                        weatherSettings()
                    }
                    2 -> showWeather()
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    // ---------------------------------------------------------------- Leistung

    private fun onOff(b: Boolean) = if (b) "An" else "Aus"

    private fun perfMenu() {
        val items = arrayOf(
            "Puffergröße: ${bufNames[store.bufLevel.coerceIn(0, 3)]}",
            "Puffer bei Stockern automatisch vergrößern: ${onOff(store.bufAuto)}",
            "Wiederverbindung: ${retryNames[store.retryIdx.coerceIn(0, 3)]}",
            "Live-Vorschau in der Liste: ${onOff(store.preview)}",
            "Verzögerung der Vorschau: ${previewDelays[store.previewDelayIdx.coerceIn(0, 3)]} s",
            "Senderlogos laden: ${onOff(store.logos)}",
            "Programmführer automatisch laden: ${onOff(store.epgAuto)}",
            "Startanimation: ${introNames[store.introMode.coerceIn(0, 2)]}",
            "Startanimation jetzt ansehen",
            "Player, Stream-Format und Kennung …"
        )
        AlertDialog.Builder(this)
            .setTitle("Leistung")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> choose("Puffergröße", bufNames, store.bufLevel) { store.bufLevel = it; bufBoost = 0; restartPlayer() }
                    1 -> { store.bufAuto = !store.bufAuto; perfMenu() }
                    2 -> choose("Wiederverbindung", retryNames, store.retryIdx) { store.retryIdx = it }
                    3 -> { store.preview = !store.preview; perfMenu() }
                    4 -> choose("Verzögerung der Vorschau", previewDelays.map { "$it Sekunden" }.toTypedArray(), store.previewDelayIdx) { store.previewDelayIdx = it }
                    5 -> { store.logos = !store.logos; perfMenu() }
                    6 -> { store.epgAuto = !store.epgAuto; perfMenu() }
                    7 -> choose("Startanimation", introNames, store.introMode) { store.introMode = it }
                    9 -> engineMenu()
                    8 -> {
                        val keep = store.introMode
                        if (keep == 2) store.introMode = 0
                        startIntro { store.introMode = keep }
                    }
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun choose(title: String, names: Array<String>, cur: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(names, cur) { d, which ->
                apply(which)
                d.dismiss()
                perfMenu()
            }
            .setNegativeButton("Abbrechen") { _, _ -> perfMenu() }
            .show()
    }

    private fun restartPlayer() {
        if (player == null) return
        if (streamChannel?.kind != Kind.LIVE) resumeAt = player?.currentPosition ?: 0L
        player?.release()
        player = null
        initPlayer()
        val ch = streamChannel
        if (ch != null && (screen == Screen.PLAYER || (screen == Screen.BROWSE && browseKind == Kind.LIVE))) loadStream(ch, true)
    }

    private fun effectiveBuf(): Int = (store.bufLevel + bufBoost).coerceIn(0, 3)


    // ---------------------------------------------------------------- Sortierung und Serienordner

    private val naturalCmp = Comparator<String> { a, b ->
        var i = 0
        var j = 0
        var res = 0
        while (res == 0 && i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val na = a.substring(i, ie).trimStart('0')
                val nb = b.substring(j, je).trimStart('0')
                res = if (na.length != nb.length) na.length - nb.length else na.compareTo(nb)
                i = ie
                j = je
            } else {
                res = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                i++
                j++
            }
        }
        if (res != 0) res else (a.length - i) - (b.length - j)
    }

    private fun orderGroups(groups: List<String>): List<String> =
        if (!store.sortAz) groups
        else groups.sortedWith(compareBy<String> { groupLocked(it) }.thenComparator { a, b -> naturalCmp.compare(a, b) })

    private fun buildFolders(list: List<Channel>): List<Channel> {
        seriesFolders.clear()
        seriesInfo.clear()
        val order = LinkedHashMap<String, Any>()
        val eps = HashMap<String, MutableList<Channel>>()
        val titles = HashMap<String, String>()
        for (c in list) {
            val e = M3uParser.episode(c.name)
            if (e == null) {
                order["#" + c.url] = c
            } else {
                val key = e.title.lowercase()
                if (key !in eps) {
                    eps[key] = ArrayList()
                    titles[key] = e.title
                    order[key] = key
                }
                eps[key]!!.add(c)
            }
        }
        val out = ArrayList<Channel>()
        for ((k, v) in order) {
            if (v is Channel) { out.add(v); continue }
            val episodes = eps[k]!!
            val first = episodes[0]
            val url = "series://$k"
            seriesFolders[url] = sortEpisodes(episodes)
            val seasons = episodes.mapNotNull { M3uParser.episode(it.name)?.season }.distinct().size
            seriesInfo[url] = "${episodes.size} Folgen · $seasons Staffel${if (seasons == 1) "" else "n"}"
            out.add(Channel(titles[k] ?: k, url, first.group, Kind.SERIES, "", episodes.firstOrNull { it.logo.isNotBlank() }?.logo ?: ""))
        }
        return out
    }

    private fun sortEpisodes(l: List<Channel>): List<Channel> = l.sortedWith(Comparator { a, b ->
        val ea = M3uParser.episode(a.name)
        val eb = M3uParser.episode(b.name)
        val c1 = (ea?.season ?: 0) - (eb?.season ?: 0)
        if (c1 != 0) c1 else {
            val c2 = (ea?.episode ?: 0) - (eb?.episode ?: 0)
            if (c2 != 0) c2 else naturalCmp.compare(a.name, b.name)
        }
    })

    private fun isReal(c: Channel) = !c.url.startsWith("series://") && !c.url.startsWith("xseries://") && !c.url.startsWith("lock://")

    // ---------------------------------------------------------------- Jugendschutz

    private val adultRe = Regex("""(?i)(\bxxx\b|adult|\b18\s?\+|\+\s?18|erotik|porn|\bsex|erwachsene|nsfw|ab 18|fsk ?18|playboy|hustler|dorcel|brazzers|yetişkin)""")

    private fun pcActive() = store.pcEnabled && store.pcHash.isNotBlank()
    private fun pcUnlocked() = System.currentTimeMillis() < pcUnlockUntil
    private fun groupLocked(g: String) = pcActive() && (g in store.pcGroups || (store.pcAuto && adultRe.containsMatchIn(g)))
    private fun chLocked(c: Channel) = groupLocked(groupOf(c)) || (pcActive() && store.pcAuto && adultRe.containsMatchIn(c.name))
    private fun hiddenByPc(c: Channel) = chLocked(c) && !pcUnlocked()

    private fun hashWith(pin: String, salt: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    private fun hashPin(pin: String): String = hashWith(pin, store.pinSalt())

    private fun pinOk(pin: String): Boolean {
        if (hashPin(pin) == store.pcHash) return true
        if (hashWith(pin, "dj64") == store.pcHash) { store.pcHash = hashPin(pin); return true }
        return false
    }

    private fun askPin(title: String = "PIN eingeben", unlock: Boolean = false, ok: () -> Unit) {
        if (!pcActive()) { ok(); return }
        val now = System.currentTimeMillis()
        if (now < pcLockoutUntil) {
            status("Zu viele Versuche. Bitte ${(pcLockoutUntil - now) / 1000 + 1} s warten.", 3000)
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "PIN"
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("OK") { _, _ ->
                if (pinOk(input.text.toString())) {
                    pcFails = 0
                    if (unlock) pcUnlockUntil = System.currentTimeMillis() + 30 * 60_000L
                    ok()
                } else {
                    pcFails++
                    if (pcFails >= 5) {
                        pcFails = 0
                        pcLockoutUntil = System.currentTimeMillis() + 60_000L
                        status("Zu viele falsche PINs – 60 Sekunden gesperrt", 4000)
                    } else {
                        status("Falsche PIN", 2500)
                    }
                }
            }
            .show()
    }

    private fun setPin(done: () -> Unit) {
        fun field(h: String) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = h
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        }
        val a = field("Neue PIN (4–6 Ziffern)")
        val b = field("PIN wiederholen")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(12))
            addView(a)
            addView(b)
        }
        AlertDialog.Builder(this)
            .setTitle("PIN festlegen")
            .setView(box)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("Speichern") { _, _ ->
                val p1 = a.text.toString()
                if (p1.length in 4..6 && p1 == b.text.toString()) {
                    store.pcHash = hashPin(p1)
                    store.pcEnabled = true
                    pcUnlockUntil = 0L
                    status("PIN gespeichert", 2500)
                    done()
                } else {
                    status("PIN: 4–6 Ziffern, beide Eingaben gleich", 4000)
                }
            }
            .show()
    }

    private fun gate(action: () -> Unit) {
        if (!pcActive() || !store.pcLockSettings || System.currentTimeMillis() < settingsOkUntil) { action(); return }
        askPin("PIN für Einstellungen") {
            settingsOkUntil = System.currentTimeMillis() + 5 * 60_000L
            action()
        }
    }

    private fun pcMenuEntry() = askPin("Jugendschutz – PIN eingeben") { pcMenu() }

    private fun pcMenu() {
        val active = pcActive()
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        labels.add("Jugendschutz: ${onOff(active)}")
        acts.add {
            if (active) {
                store.pcEnabled = false
                store.pcHash = ""
                pcUnlockUntil = 0L
                status("Jugendschutz ausgeschaltet", 2500)
                pcMenu()
            } else setPin { pcMenu() }
        }
        if (active) {
            labels.add("PIN ändern"); acts.add { setPin { pcMenu() } }
            labels.add("Erwachsenen-Kategorien automatisch sperren: ${onOff(store.pcAuto)}"); acts.add { store.pcAuto = !store.pcAuto; pcMenu() }
            labels.add("Kategorien manuell sperren (${store.pcGroups.size})"); acts.add { pickLockedGroups() }
            labels.add("Gesperrte Kategorien ausblenden: ${onOff(store.pcHide)}"); acts.add { store.pcHide = !store.pcHide; pcMenu() }
            labels.add("Einstellungen mit PIN schützen: ${onOff(store.pcLockSettings)}"); acts.add { store.pcLockSettings = !store.pcLockSettings; pcMenu() }
            labels.add("Jetzt sperren"); acts.add { pcUnlockUntil = 0L; settingsOkUntil = 0L; status("Gesperrt", 2000) }
        }
        AlertDialog.Builder(this)
            .setTitle("Jugendschutz")
            .setItems(labels.toTypedArray()) { _, which -> acts[which]() }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun pickLockedGroups() {
        if (channels.isEmpty()) { status("Zuerst die Playlist laden", 2500); pcMenu(); return }
        val all = channels.map { groupOf(it) }.distinct().sortedWith(naturalCmp)
        val locked = store.pcGroups
        val checked = BooleanArray(all.size) { all[it] in locked }
        AlertDialog.Builder(this)
            .setTitle("Kategorien sperren")
            .setMultiChoiceItems(all.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Speichern") { _, _ ->
                val s = HashSet<String>()
                all.forEachIndexed { i, g -> if (checked[i]) s.add(g) }
                store.pcGroups = s
                status("Gespeichert", 2000)
                pcMenu()
            }
            .setNegativeButton("Abbrechen") { _, _ -> pcMenu() }
            .show()
    }

    private fun sortMenu() {
        AlertDialog.Builder(this)
            .setTitle("Sortierung (Kategorien, Filme, Serien)")
            .setSingleChoiceItems(arrayOf("A–Z (empfohlen)", "Original der Playlist"), if (store.sortAz) 0 else 1) { d, which ->
                store.sortAz = which == 0
                d.dismiss()
                status("Sortierung gespeichert", 2000)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }


    // ---------------------------------------------------------------- Profile (Kunden)

    private fun loadCacheAsync() {
        val pid = store.activeProfile
        val f = cacheFile
        val bf = binFile
        if (!f.exists() && !bf.exists()) return
        Thread {
            runCatching {
                val pl = (if (bf.exists()) PlaylistCache.read(bf) else null) ?: M3uParser.parse(f.readText())
                handler.post {
                    if (pid == store.activeProfile && channels.isEmpty()) {
                        channels = pl.channels
                        headerEpgUrl = pl.epgUrl
                        if (screen == Screen.HOME) showHome()
                        if (store.epgAuto) loadEpg()
                    }
                }
            }
        }.start()
    }

    private fun switchProfile(id: Int) {
        if (id == store.activeProfile) return
        savePos()
        store.activeProfile = id
        channels = emptyList()
        epg = null
        headerEpgUrl = ""
        openSeries = null
        showHome()
        status("Profil: ${store.profileName(id)}", 2500)
        loadCacheAsync()
        val url = store.playlistUrl()
        if (url.isNotBlank()) refreshPlaylist(url) else showAccountDialog()
    }

    private fun askName(title: String, initial: String, ok: (String) -> Unit) {
        val input = EditText(this).apply {
            setSingleLine()
            setText(initial)
            hint = "Name, z. B. Kunde Müller"
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) ok(n)
            }
            .show()
    }

    private fun profileMenu() {
        val list = store.profiles()
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        list.forEach { (id, name) ->
            labels.add((if (id == store.activeProfile) "● " else "○ ") + name)
            acts.add { switchProfile(id) }
        }
        labels.add("＋ Neues Profil"); acts.add {
            askName("Neues Profil", "") { n ->
                val id = store.addProfile(n)
                switchProfile(id)
            }
        }
        labels.add("Zugangsdaten bearbeiten"); acts.add { showAccountDialog() }
        labels.add("📱 Einrichtung per Handy/PC (Heimnetz)"); acts.add { setupDialog() }
        labels.add("Aktives Profil umbenennen"); acts.add {
            askName("Profil umbenennen", store.profileName(store.activeProfile)) { n ->
                store.renameProfile(store.activeProfile, n)
                if (screen == Screen.HOME) showHome()
            }
        }
        if (list.size > 1) {
            labels.add("Aktives Profil löschen"); acts.add {
                AlertDialog.Builder(this)
                    .setTitle("Profil löschen?")
                    .setMessage("„${store.profileName(store.activeProfile)}“ mit Zugangsdaten und Favoriten wird gelöscht.")
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Löschen") { _, _ ->
                        val id = store.activeProfile
                        val f = cacheFile
                        val bf = binFile
                        store.deleteProfile(id)
                        runCatching { f.delete() }
                        runCatching { bf.delete() }
                        channels = emptyList(); epg = null; headerEpgUrl = ""
                        showHome()
                        loadCacheAsync()
                        val url = store.playlistUrl()
                        if (url.isNotBlank()) refreshPlaylist(url) else showAccountDialog()
                    }
                    .show()
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Profile (Kunden)")
            .setItems(labels.toTypedArray()) { _, which -> acts[which]() }
            .setNegativeButton("Schließen", null)
            .show()
    }

    // ---------------------------------------------------------------- Film/Serie: Position merken

    private fun clock(ms: Long): String {
        val t = (ms / 1000).coerceAtLeast(0)
        val h = t / 3600
        val m = (t % 3600) / 60
        val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private fun progressBar(pos: Long, dur: Long): String {
        if (dur <= 0) return ""
        val n = 24
        val i = ((pos.toDouble() / dur) * n).toInt().coerceIn(0, n - 1)
        return "━".repeat(i) + "●" + "─".repeat(n - 1 - i)
    }

    private fun savePos() {
        val ch = streamChannel ?: return
        if (ch.kind == Kind.LIVE) return
        val p = player ?: return
        val pos = p.currentPosition
        val d = p.duration
        if (pos < 10_000) return
        if (d > 0 && d != androidx.media3.common.C.TIME_UNSET && (pos > d * 0.95 || d - pos < 60_000)) store.clearPos(ch.url)
        else store.setPos(ch.url, pos)
    }

    private val savePosRunnable = object : Runnable {
        override fun run() {
            savePos()
            handler.postDelayed(this, 10_000)
        }
    }

    private fun startWithResume(ch: Channel) {
        resumeAt = 0L
        if (ch.kind == Kind.LIVE || store.resumeMode == 2) { loadStream(ch, true); return }
        val saved = store.pos(ch.url)
        if (saved < 10_000) { loadStream(ch, true); return }
        if (store.resumeMode == 0) {
            resumeAt = saved
            status("Weiter bei ${clock(saved)}", 2500)
            loadStream(ch, true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Fortsetzen?")
            .setMessage("${ch.name}\n\nWeiterschauen bei ${clock(saved)}?")
            .setPositiveButton("Fortsetzen") { _, _ -> resumeAt = saved; loadStream(ch, true) }
            .setNegativeButton("Von vorn") { _, _ -> store.clearPos(ch.url); loadStream(ch, true) }
            .setOnCancelListener { loadStream(ch, true) }
            .show()
    }


    // ---------------------------------------------------------------- Xtream-Serien, Archiv, DRM

    private fun openXSeries(ch: Channel, pos: Int) {
        val xt = store.xtream() ?: return
        fun show(eps: List<Channel>) {
            seriesFolders[ch.url] = eps
            openFolderPos = pos
            openSeries = ch.url
            fillChannels(browseCat)
            chanList?.setSelection(0)
        }
        val cached = xepCache[ch.url]
        if (cached != null) { show(cached); return }
        status("Folgen werden geladen …")
        val pid = store.activeProfile
        Thread {
            try {
                val eps = sortEpisodes(XtreamApi.episodes(xt, ch) { openStream(it) })
                handler.post {
                    status(null)
                    if (pid == store.activeProfile && screen == Screen.BROWSE) {
                        xepCache[ch.url] = eps
                        show(eps)
                    }
                }
            } catch (t: Throwable) {
                handler.post { status("Fehler: ${t.message}", 4000) }
            }
        }.start()
    }

    private fun toggleFavUrl(ch: Channel, pos: Int) {
        if (pos >= 0 && currentItems.getOrNull(pos)?.url == ch.url) { toggleFavorite(pos); return }
        val now = store.toggleFavorite(ch.url)
        status(if (now) "★ Favorit gespeichert" else "Favorit entfernt", 1500)
    }

    private fun channelMenu(ch: Channel, pos: Int) {
        if (!isReal(ch)) { toggleFavorite(pos); return }
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        labels.add(if (ch.url in store.favoriteSet()) "★ Aus Favoriten entfernen" else "★ Zu Favoriten hinzufügen")
        acts.add { toggleFavUrl(ch, pos) }
        if (ch.kind == Kind.LIVE) {
            labels.add("Programm (nächste Sendungen)"); acts.add { showUpcoming(ch) }
            if (Catchup.has(ch)) {
                labels.add("📼 Sendungsarchiv (verpasste Sendungen)"); acts.add { showArchive(ch) }
                val cur = epg?.nowNext(ch, System.currentTimeMillis())?.first
                if (cur != null) {
                    labels.add("⏮ Laufende Sendung von vorn schauen"); acts.add { playArchive(ch, cur) }
                }
            }
        } else if (store.pos(ch.url) > 0) {
            labels.add("Gemerkte Position löschen"); acts.add { store.clearPos(ch.url); status("Position gelöscht", 1500) }
        }
        AlertDialog.Builder(this)
            .setTitle(ch.name)
            .setItems(labels.toTypedArray()) { _, which -> acts[which]() }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun showUpcoming(ch: Channel) {
        val (cur, next) = epg?.upcoming(ch, System.currentTimeMillis(), 10) ?: Pair(null, emptyList())
        val sb = StringBuilder()
        if (cur != null) sb.append("Jetzt: ${hm(cur.start)}–${hm(cur.stop)}  ${cur.title}\n\n")
        next.forEach { sb.append("${hm(it.start)}  ${it.title}\n") }
        AlertDialog.Builder(this)
            .setTitle(ch.name)
            .setMessage(if (sb.isEmpty()) "Kein Programm vorhanden." else sb.toString())
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showArchive(ch: Channel) {
        val list = epg?.past(ch, System.currentTimeMillis(), ch.archiveDays) ?: emptyList()
        if (list.isEmpty()) { status("Im Programmführer sind keine vergangenen Sendungen vorhanden", 4000); return }
        val dayFmt = SimpleDateFormat("EEEE, dd.MM.", Locale.GERMANY)
        val days = LinkedHashMap<String, MutableList<Prog>>()
        list.forEach { days.getOrPut(dayFmt.format(Date(it.start))) { ArrayList() }.add(it) }
        val keys = days.keys.toList()
        AlertDialog.Builder(this)
            .setTitle("Archiv – ${ch.name}")
            .setItems(keys.map { "$it  (${days[it]!!.size})" }.toTypedArray()) { _, which ->
                val progs = days[keys[which]]!!
                AlertDialog.Builder(this)
                    .setTitle(keys[which])
                    .setItems(progs.map { "${hm(it.start)}  ${it.title}" }.toTypedArray()) { _, i -> playArchive(ch, progs[i]) }
                    .setNegativeButton("Zurück") { _, _ -> showArchive(ch) }
                    .show()
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun playArchive(ch: Channel, p: Prog) {
        val mins = ((p.stop - p.start) / 60_000).toInt().coerceAtLeast(1)
        val u = Catchup.url(ch, p.start - Epg.offsetMs, mins)
        if (u == null) { status("Archiv für diesen Sender nicht verfügbar", 3000); return }
        val a = ch.copy(name = "${ch.name} – ${p.title}", url = u, kind = Kind.MOVIE, archiveDays = 0, catchupSource = "")
        val back = Pair(browseCat, if (screen == Screen.PLAYER) playIndex else (chanList?.selectedItemPosition ?: -1))
        archiveBack = back
        play(listOf(a), 0)
    }

    private val liveExt = Regex("""^(https?://.+?/live/[^/]+/[^/]+/\d+)\.\w+(.*)$""")

    /** Stellt das gewählte Stream-Format für Xtream-Live-Adressen ein (TS oder HLS). */
    private fun streamUrl(ch: Channel): String {
        if (ch.kind != Kind.LIVE || store.streamFmt == 0) return ch.url
        val m = liveExt.find(ch.url) ?: return ch.url
        return m.groupValues[1] + (if (store.streamFmt == 2) ".m3u8" else ".ts") + m.groupValues[2]
    }

    private fun buildItem(ch: Channel): MediaItem {
        val url = streamUrl(ch)
        val b = MediaItem.Builder().setUri(url)
        if (url.substringBefore('?').endsWith(".mpd", true)) b.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD)
        if (ch.kind == Kind.LIVE) {
            when (store.container) {
                1 -> b.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                2 -> b.setMimeType(androidx.media3.common.MimeTypes.VIDEO_MP2T)
                3 -> b.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD)
            }
        }
        val headers = HashMap<String, String>()
        if (ch.ua.isNotBlank()) headers["User-Agent"] = ch.ua
        if (ch.referer.isNotBlank()) headers["Referer"] = ch.referer
        when (ch.drmType) {
            "widevine" -> if (ch.drmKey.startsWith("http")) {
                b.setDrmConfiguration(
                    MediaItem.DrmConfiguration.Builder(androidx.media3.common.C.WIDEVINE_UUID)
                        .setLicenseUri(ch.drmKey)
                        .setLicenseRequestHeaders(headers)
                        .setMultiSession(true)
                        .build()
                )
            }
            "clearkey" -> {
                val lic: String? = if (ch.drmKey.startsWith("http")) ch.drmKey else {
                    val kid = ch.drmKey.substringBefore(':')
                    val key = ch.drmKey.substringAfter(':', "")
                    fun b64(hex: String): String? = try {
                        val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
                    } catch (e: Exception) { null }
                    val k = b64(key)
                    val i = b64(kid)
                    if (k == null || i == null) null else {
                        val json = "{\"keys\":[{\"kty\":\"oct\",\"k\":\"$k\",\"kid\":\"$i\"}],\"type\":\"temporary\"}"
                        "data:application/json;base64," + android.util.Base64.encodeToString(json.toByteArray(), android.util.Base64.NO_WRAP)
                    }
                }
                if (lic != null) {
                    b.setDrmConfiguration(
                        MediaItem.DrmConfiguration.Builder(androidx.media3.common.C.CLEARKEY_UUID)
                            .setLicenseUri(lic)
                            .build()
                    )
                }
            }
        }
        return b.build()
    }


    // ---------------------------------------------------------------- Engine, Format, Kennung

    private fun chooseTo(title: String, names: Array<String>, cur: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(names, cur) { d, which ->
                apply(which)
                d.dismiss()
                engineMenu()
            }
            .setNegativeButton("Zurück") { _, _ -> engineMenu() }
            .show()
    }

    private fun engineMenu() {
        val ua = store.uaMode.coerceIn(0, 6)
        val items = arrayOf(
            "Live-Player: ${engineNames[store.engineLive.coerceIn(0, 3)]}",
            "Film/Serie-Player: ${engineNames[store.engineVod.coerceIn(0, 3)]}",
            "Decoder (eingebaut): ${decoderNames[store.decoder.coerceIn(0, 2)]}",
            "Stream-Format (Xtream-Live): ${fmtNames[store.streamFmt.coerceIn(0, 2)]}",
            "Container erzwingen (Live): ${containerNames[store.container.coerceIn(0, 3)]}",
            "Kennung (User-Agent): ${uaNames[ua]}${if (ua == 6) " – ${store.uaCustom}" else ""}",
            "Anmeldeart: ${loginNames[store.loginMode.coerceIn(0, 2)]}"
        )
        AlertDialog.Builder(this)
            .setTitle("Player, Format und Kennung")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> chooseTo("Live-Player", engineNames, store.engineLive) { store.engineLive = it }
                    1 -> chooseTo("Film/Serie-Player", engineNames, store.engineVod) { store.engineVod = it }
                    2 -> chooseTo("Decoder", decoderNames, store.decoder) { store.decoder = it; restartPlayer() }
                    3 -> chooseTo("Stream-Format", fmtNames, store.streamFmt) { store.streamFmt = it; restartPlayer() }
                    4 -> chooseTo("Container erzwingen", containerNames, store.container) { store.container = it; restartPlayer() }
                    5 -> chooseTo("Kennung gegenüber dem Anbieter", uaNames, store.uaMode) { m ->
                        store.uaMode = m
                        if (m == 6) askUa() else restartPlayer()
                    }
                    6 -> chooseTo("Anmeldeart", loginNames, store.loginMode) { store.loginMode = it; val u = store.playlistUrl(); if (u.isNotBlank()) refreshPlaylist(u) }
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun askUa() {
        val input = EditText(this).apply {
            setSingleLine()
            setText(store.uaCustom)
            hint = "z. B. VLC/3.0.20 LibVLC/3.0.20"
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle("Eigene Kennung (User-Agent)")
            .setView(input)
            .setNegativeButton("Abbrechen", null)
            .setPositiveButton("Speichern") { _, _ ->
                store.uaCustom = input.text.toString().trim()
                restartPlayer()
                engineMenu()
            }
            .show()
    }

    /** Startet einen externen Player, wenn dieser für Live bzw. Film/Serie gewählt ist. */
    private fun launchExternal(ch: Channel): Boolean {
        val eng = if (ch.kind == Kind.LIVE) store.engineLive else store.engineVod
        if (eng == 0 || !isReal(ch)) return false
        val url = streamUrl(ch)
        val ua = ch.ua.ifBlank { store.userAgent() }
        fun intentFor(pkg: String?): Intent {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(android.net.Uri.parse(url), if (url.substringBefore('?').endsWith(".m3u8", true)) "application/x-mpegURL" else "video/*")
            i.putExtra("title", ch.name)
            val h = arrayListOf("User-Agent", ua)
            if (ch.referer.isNotBlank()) { h.add("Referer"); h.add(ch.referer) }
            i.putExtra("headers", h.toTypedArray())
            if (pkg != null) i.setPackage(pkg)
            return i
        }
        try {
            when (eng) {
                1 -> startActivity(intentFor("org.videolan.vlc"))
                2 -> try {
                    startActivity(intentFor("com.mxtech.videoplayer.ad"))
                } catch (e: ActivityNotFoundException) {
                    startActivity(intentFor("com.mxtech.videoplayer.pro"))
                }
                else -> startActivity(Intent.createChooser(intentFor(null), "Abspielen mit"))
            }
            if (archiveBack == null) store.addRecent(ch.url)
            status("Läuft im externen Player", 2000)
            return true
        } catch (e: ActivityNotFoundException) {
            status("Der gewählte Player ist nicht installiert – eingebauter Player startet", 4000)
            return false
        } catch (e: Exception) {
            status("Externer Player nicht startbar: ${e.message}", 4000)
            return false
        }
    }

    private fun showInfo() {
        val source = if (store.usesXtream()) {
            "Xtream: ${hostOf(store.playlistUrl())} (Benutzer ${store.user})"
        } else if (store.playlistUrl().isNotBlank()) {
            "M3U: ${hostOf(store.playlistUrl())}"
        } else "(keine)"
        AlertDialog.Builder(this)
            .setTitle("DJ64 2.0")
            .setMessage(
                "Live-TV: ${count(Kind.LIVE)}   Filme: ${count(Kind.MOVIE)}   Serien: ${count(Kind.SERIES)}\n" +
                    "Geräte-ID: ${store.deviceId}\nDevice Key: ${store.deviceKey}\n" +
                    "Favoriten: ${store.favoriteSet().size}\nNetzwerk: ${networkText()}\nQuelle: $source\n\n" +
                    "In der Liste:\n" +
                    "• Live-TV: Sender auswählen = Vorschau rechts, OK = Vollbild\n" +
                    "• OK lange drücken = Favorit\n\n" +
                    "Beim Abspielen:\n" +
                    "• Live: Hoch/Runter = Sender wechseln, OK/Links = zurück zur Liste\n" +
                    "• Film/Serie: Links/Rechts = Spulen, OK = Pause, Hoch/Runter = App-Lautstärke\n" +
                    "• Rote Taste = Bildschirmformat wechseln\n" +
                    "• Menü-Taste: Ton, Untertitel, Tempo, Einschlaf-Timer\n" +
                    "• Zifferntasten: Sender-Nummer, Blau/Letzter-Sender-Taste: zurück zum vorigen Sender\n" +
                    "• Zurück = zur Liste"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // ---------------------------------------------------------------- Playlist

    private fun refreshPlaylist(url: String) {
        val pid = store.activeProfile
        status("Playlist wird geladen …")
        Thread {
            try {
                var got: Playlist? = null
                val mode = store.loginMode
                val xt = if (mode == 1) null else store.xtream()
                if (mode == 2 && xt == null) throw IOException("Xtream-API gewählt: bitte Server und Benutzername eintragen")
                if (xt != null) {
                    try {
                        val list = XtreamApi.load(xt) { openStream(it) }
                        if (list.isNotEmpty()) got = Playlist(list, "")
                    } catch (e: Exception) {
                        if (mode == 2) throw e
                        /* sonst Rückfall auf die M3U-Liste */
                    }
                }
                val parsed = got ?: openStream(url).use { M3uParser.parse(java.io.InputStreamReader(it, Charsets.UTF_8)) }
                if (parsed.channels.isEmpty()) throw IOException("Keine Einträge in der Playlist gefunden")
                val bf = binFile
                runCatching { PlaylistCache.write(bf, parsed) }
                handler.post {
                    if (pid != store.activeProfile) return@post
                    xepCache.clear()
                    channels = parsed.channels
                    headerEpgUrl = parsed.epgUrl
                    status("${parsed.channels.size} Einträge geladen", 2500)
                    rerender()
                    loadEpg()
                }
            } catch (e: Exception) {
                handler.post {
                    val hint = if (channels.isEmpty()) "" else " (gespeicherte Liste bleibt aktiv)"
                    status("Playlist-Fehler: ${e.message}$hint", 6000)
                }
            }
        }.start()
    }

    private fun rerender() {
        when (screen) {
            Screen.HOME -> showHome()
            Screen.BROWSE -> showBrowse(browseKind, browseCat, -1, browseQuery)
            Screen.SETTINGS -> showSettings()
            Screen.PLAYER -> {}
        }
    }

    /**
     * Öffnet eine Adresse. Manche Anbieter sperren unbekannte Programme (seltsame Codes wie 884):
     * erst als VLC melden, bei HTTP-Fehlern die anderen Kennungen probieren und die passende merken.
     */
    private fun openStream(urlStr: String): InputStream {
        val clean = urlStr.filter { !it.isWhitespace() }
        var lastCode = 0
        val selected = store.uaMode
        val cycle = if (selected in 0..2) listOf(selected) + (0..2).filter { it != selected } else listOf(selected)
        for (mode in cycle) {
            var current = clean
            var redirects = 0
            while (true) {
                val c = URL(current).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 60000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", store.userAgent(mode))
                val code = c.responseCode
                if (code in 300..399 && redirects < 5) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Weiterleitung ohne Ziel")
                    current = URL(URL(current), loc).toString()
                    c.disconnect()
                    redirects++
                    continue
                }
                if (code in 200..299) {
                    if (selected in 0..2 && mode != selected) store.uaMode = mode
                    return c.inputStream
                }
                lastCode = code
                c.disconnect()
                break
            }
        }
        throw IOException("HTTP $lastCode – der Anbieter lehnt die Anfrage ab (Konto abgelaufen, zu viele gleichzeitige Verbindungen, IP gesperrt oder falsche Zugangsdaten)")
    }

    // ---------------------------------------------------------------- Player

    private fun initPlayer() {
        if (player != null) return
        Epg.offsetMs = store.epgShiftMin * 60_000L
        val dataSource = DefaultHttpDataSource.Factory().also { httpFactory = it }
            .setUserAgent(store.userAgent())
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        val lvl = effectiveBuf()
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(bufMin[lvl], bufMax[lvl], bufPlay[lvl], bufRe[lvl])
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val rf = androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setEnableDecoderFallback(store.decoder >= 1)
        if (store.decoder == 2) {
            rf.setMediaCodecSelector { mime, secure, tunneling ->
                androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                    .sortedBy { !(it.name.startsWith("OMX.google") || it.name.startsWith("c2.android")) }
            }
        }
        val p = ExoPlayer.Builder(this, rf)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSource))
            .build()
        p.volume = store.volume / 100f
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state != Player.STATE_BUFFERING) {
                    handler.removeCallbacks(boostRunnable)
                    handler.removeCallbacks(stallRunnable)
                }
                when (state) {
                    Player.STATE_BUFFERING -> {
                        if (screen == Screen.PLAYER) status("Lade …")
                        handler.removeCallbacks(boostRunnable)
                        handler.removeCallbacks(stallRunnable)
                        handler.postDelayed(boostRunnable, 6000)
                        handler.postDelayed(stallRunnable, stallSec[effectiveBuf()] * 1000L)
                    }
                    Player.STATE_READY -> {
                        retries = 0
                        if (infoPending && screen == Screen.PLAYER) {
                            infoPending = false
                            showNowInfo()
                        } else {
                            status(null)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val maxR = retryValues[store.retryIdx.coerceIn(0, 3)]
                if (retries < maxR) {
                    retries++
                    status("Verbindung unterbrochen – neuer Versuch $retries${if (maxR == Int.MAX_VALUE) "" else "/$maxR"} …")
                    handler.postDelayed(retryRunnable, 3000)
                } else {
                    status("Nicht erreichbar.", 4000)
                }
            }
        })
        playerView.player = p
        player = p
        applyLangPrefs()
    }

    private fun hm(ms: Long): String = SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(ms))

    private fun showNowInfo() {
        val ch = playList.getOrNull(playIndex) ?: return
        val sb = StringBuilder(ch.name)
        val e = epg
        if (e != null && ch.kind == Kind.LIVE) {
            val (cur, next) = e.nowNext(ch, System.currentTimeMillis())
            if (cur != null) sb.append("\nJetzt: ${hm(cur.start)}–${hm(cur.stop)}  ${cur.title}")
            if (next != null) sb.append("\nDanach: ${hm(next.start)}  ${next.title}")
        }
        status(sb.toString(), 5000)
    }

    /** Lädt einen Sender; läuft er schon, passiert nichts (außer force). */
    private fun loadStream(ch: Channel, force: Boolean) {
        val p = player ?: return
        if (!force && streamChannel?.url == ch.url && p.playbackState != Player.STATE_IDLE) return
        if (streamChannel?.url != ch.url) bufBoost = 0
        streamChannel = ch
        retries = 0
        handler.removeCallbacks(retryRunnable)
        val startAt = if (ch.kind != Kind.LIVE) resumeAt else 0L
        resumeAt = 0L
        httpFactory?.setUserAgent(ch.ua.ifBlank { store.userAgent() })
        httpFactory?.setDefaultRequestProperties(if (ch.referer.isNotBlank()) mapOf("Referer" to ch.referer) else emptyMap())
        val item = buildItem(ch)
        if (startAt > 0) p.setMediaItem(item, startAt) else p.setMediaItem(item)
        p.prepare()
        p.playWhenReady = true
    }

    private fun startStream() {
        val ch = streamChannel ?: return
        if (ch.kind != Kind.LIVE) resumeAt = player?.currentPosition ?: resumeAt
        loadStream(ch, true)
    }

    private fun hidePlayer() {
        handler.removeCallbacks(digitRun)
        savePos()
        handler.removeCallbacks(savePosRunnable)
        handler.removeCallbacks(retryRunnable)
        player?.stop()
        streamChannel = null
        playerView.visibility = View.GONE
    }

    private fun play(list: List<Channel>, index: Int) {
        if (index !in list.indices) return
        val ch = list[index]
        handler.removeCallbacks(previewRunnable)
        if (launchExternal(ch)) return
        if (screen == Screen.PLAYER && playKind == Kind.LIVE && ch.kind == Kind.LIVE) {
            playList.getOrNull(playIndex)?.let { if (it.url != ch.url) prevUrl = it.url }
        }
        playList = list
        playIndex = index
        playKind = ch.kind
        store.lastUrl = ch.url
        if (archiveBack == null) store.addRecent(ch.url)
        screen = Screen.PLAYER
        content.visibility = View.GONE
        playerView.layoutParams = FrameLayout.LayoutParams(-1, -1)
        playerView.visibility = View.VISIBLE

        val alreadyPlaying = streamChannel?.url == ch.url && player?.playbackState != Player.STATE_IDLE
        if (alreadyPlaying) {
            infoPending = false
            showNowInfo()
        } else {
            infoPending = true
            status(ch.name)
            handler.removeCallbacks(savePosRunnable)
            if (ch.kind != Kind.LIVE) handler.postDelayed(savePosRunnable, 10_000)
            startWithResume(ch)
        }
    }

    private fun exitPlayer() {
        infoPending = false
        status(null)
        val back = archiveBack
        if (back != null) {
            archiveBack = null
            hidePlayer()
            showBrowse(Kind.LIVE, back.first, back.second, browseQuery)
            return
        }
        val pos = playIndex
        if (playKind != Kind.LIVE) hidePlayer()
        showBrowse(playKind, browseCat, pos, browseQuery)
    }

    private var prevUrl = ""
    private var digits = ""
    private val digitRun = Runnable {
        val n = digits.toIntOrNull() ?: 0
        digits = ""
        if (screen == Screen.PLAYER && n in 1..playList.size) play(playList, n - 1)
        else if (screen == Screen.PLAYER) status("Kanal $n nicht vorhanden", 1800)
    }

    private fun typeDigit(d: Int) {
        if (digits.length >= 4) digits = ""
        digits += d
        status("Kanal $digits", 0)
        handler.removeCallbacks(digitRun)
        handler.postDelayed(digitRun, 2000)
    }

    private fun lastChannel() {
        val i = playList.indexOfFirst { it.url == prevUrl }
        if (i >= 0) play(playList, i) else status("Kein vorheriger Sender", 1800)
    }

    private val sleepRun = Runnable {
        sleepEnd = 0L
        if (screen == Screen.PLAYER) { exitPlayer(); status("Einschlaf-Timer abgelaufen", 4000) }
        else player?.pause()
    }
    private var sleepEnd = 0L

    private fun playerMenu() {
        val ch = playList.getOrNull(playIndex) ?: return
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        labels.add("🔊 Tonspur"); acts.add { trackPicker(true) }
        labels.add("💬 Untertitel"); acts.add { trackPicker(false) }
        if (ch.kind != Kind.LIVE) { labels.add("⏩ Tempo"); acts.add { speedPicker() } }
        val left = if (sleepEnd > 0) " (noch ${((sleepEnd - System.currentTimeMillis()) / 60000 + 1)} Min)" else ""
        labels.add("😴 Einschlaf-Timer$left"); acts.add { sleepPicker() }
        if (ch.kind == Kind.LIVE) { labels.add("Sender-Menü"); acts.add { channelMenu(ch, -1) } }
        AlertDialog.Builder(this).setTitle(ch.name)
            .setItems(labels.toTypedArray()) { _, w -> acts[w]() }
            .setNegativeButton("Schließen", null).show()
    }

    private fun trackPicker(audio: Boolean) {
        val p = player ?: return
        val type = if (audio) androidx.media3.common.C.TRACK_TYPE_AUDIO else androidx.media3.common.C.TRACK_TYPE_TEXT
        val groups = p.currentTracks.groups.filter { it.type == type }
        val names = ArrayList<String>()
        val picks = ArrayList<Pair<androidx.media3.common.Tracks.Group, Int>?>()
        if (!audio) { names.add("Aus"); picks.add(null) }
        for (g in groups) for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val lang = f.language?.let { l -> runCatching { java.util.Locale(l).getDisplayLanguage(Locale.GERMAN) }.getOrNull()?.takeIf { it.isNotBlank() } ?: l }
            val extra = if (audio && f.channelCount > 0) " · ${f.channelCount} Kanäle" else ""
            names.add(((f.label ?: lang ?: "Spur ${names.size + 1}") + extra) + if (g.isTrackSelected(i)) "  ✔" else "")
            picks.add(g to i)
        }
        if (names.isEmpty() || (!audio && picks.size == 1)) { status(if (audio) "Keine Tonspuren wählbar" else "Keine Untertitel vorhanden", 2500); return }
        AlertDialog.Builder(this).setTitle(if (audio) "Tonspur" else "Untertitel")
            .setItems(names.toTypedArray()) { _, w ->
                val b = p.trackSelectionParameters.buildUpon()
                val pk = picks[w]
                if (pk == null) b.setTrackTypeDisabled(type, true)
                else b.setTrackTypeDisabled(type, false).setOverrideForType(androidx.media3.common.TrackSelectionOverride(pk.first.mediaTrackGroup, pk.second))
                p.trackSelectionParameters = b.build()
            }
            .setNegativeButton("Schließen", null).show()
    }

    private fun speedPicker() {
        val p = player ?: return
        val v = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        AlertDialog.Builder(this).setTitle("Wiedergabetempo")
            .setSingleChoiceItems(v.map { "${it}×" }.toTypedArray(), v.indexOfFirst { it == p.playbackParameters.speed }) { d, w ->
                p.setPlaybackSpeed(v[w]); d.dismiss()
            }.show()
    }

    private fun sleepPicker() {
        val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120)
        AlertDialog.Builder(this).setTitle("Einschlaf-Timer")
            .setItems(mins.map { if (it == 0) "Aus" else "$it Minuten" }.toTypedArray()) { _, w ->
                handler.removeCallbacks(sleepRun)
                if (mins[w] == 0) { sleepEnd = 0L; status("Timer aus", 1500) }
                else {
                    sleepEnd = System.currentTimeMillis() + mins[w] * 60_000L
                    handler.postDelayed(sleepRun, mins[w] * 60_000L)
                    status("Ausschalten in ${mins[w]} Min", 2000)
                }
            }.show()
    }

    // ---- Einrichtung per Handy/PC
    private var setupServer: SetupServer? = null

    private fun setupDialog() {
        setupServer?.stop()
        var dlg: AlertDialog? = null
        val srv = SetupServer(store.deviceKey) { m ->
            runOnUiThread { applySetup(m); dlg?.dismiss() }
        }
        setupServer = srv
        if (!srv.start()) { status("Server konnte nicht gestartet werden", 3000); return }
        val ip = SetupServer.localIp()
        val msg = if (ip == null) "Kein WLAN/LAN gefunden." else
            "Öffne am Handy oder PC (gleiches WLAN):\n\nhttp://$ip:${srv.port}\n\nDevice Key: ${store.deviceKey}\nGeräte-ID: ${store.deviceId}\n\n" +
            "Nur im eigenen WLAN nutzen. Die Daten werden unverschlüsselt im Heimnetz übertragen."
        dlg = AlertDialog.Builder(this).setTitle("Einrichtung per Handy/PC").setMessage(msg)
            .setNegativeButton("Beenden", null)
            .setOnDismissListener { srv.stop() }
            .show()
    }

    private fun applySetup(m: Map<String, String>) {
        val name = (m["profile"] ?: "").trim()
        if (name.isNotEmpty()) {
            val ex = store.profiles().firstOrNull { it.second.equals(name, true) }
            val id = ex?.first ?: store.addProfile(name)
            if (id != store.activeProfile) {
                savePos()
                store.activeProfile = id
                channels = emptyList(); epg = null; headerEpgUrl = ""; openSeries = null
            }
        }
        fun v(k: String) = (m[k] ?: "").trim()
        if (v("server").isNotEmpty()) store.server = v("server")
        if (v("user").isNotEmpty()) store.user = v("user")
        if ((m["pass"] ?: "").isNotEmpty()) store.pass = m["pass"]!!
        if (v("m3u").isNotEmpty()) store.url = v("m3u")
        if (v("epg").isNotEmpty()) store.epgManual = v("epg")
        showHome()
        status("Einstellungen vom Handy übernommen", 3000)
        loadCacheAsync()
        val url = store.playlistUrl()
        if (url.isNotBlank()) refreshPlaylist(url)
    }

    private fun zap(delta: Int) {
        if (playList.isEmpty()) return
        val next = ((playIndex + delta) % playList.size + playList.size) % playList.size
        play(playList, next)
    }

    private fun seekBy(ms: Long) {
        val p = player ?: return
        val d = p.duration
        var target = (p.currentPosition + ms).coerceAtLeast(0)
        if (d > 0 && d != androidx.media3.common.C.TIME_UNSET) target = target.coerceAtMost((d - 1000).coerceAtLeast(0))
        p.seekTo(target)
        val total = if (d > 0 && d != androidx.media3.common.C.TIME_UNSET) " / ${clock(d)}" else ""
        val secs = Math.abs(ms) / 1000
        val amount = if (secs >= 60) "${secs / 60} min${if (secs % 60 != 0L) " ${secs % 60} s" else ""}" else "$secs s"
        status("${if (ms > 0) "⏩ +" else "⏪ −"}$amount  ·  ${clock(target)}$total\n${progressBar(target, if (d > 0) d else 0)}", 1800)
        if (!p.playWhenReady) showPauseInfo()
    }

    private fun showPauseInfo() {
        val p = player ?: return
        val d = p.duration
        val total = if (d > 0 && d != androidx.media3.common.C.TIME_UNSET) d else 0L
        val title = playList.getOrNull(playIndex)?.name ?: ""
        status("⏸ Pause  ·  ${clock(p.currentPosition)}${if (total > 0) " / ${clock(total)}" else ""}\n${progressBar(p.currentPosition, total)}\n$title")
    }

    private fun togglePause() {
        val p = player ?: return
        p.playWhenReady = !p.playWhenReady
        if (p.playWhenReady) status("▶ Weiter", 1200) else { savePos(); showPauseInfo() }
    }

    private fun changeVolume(delta: Int) {
        val v = (store.volume + delta).coerceIn(0, 100)
        store.volume = v
        player?.volume = v / 100f
        status("🔊 $v %", 1200)
    }

    private fun cycleResize() {
        store.resize = (store.resize + 1) % 3
        applyResize()
        status("Format: ${resizeNames[store.resize]}", 1800)
    }

    // ---------------------------------------------------------------- Fernbedienung

    override fun onBackPressed() {
        if (skipIntro()) return
        if (screen == Screen.BROWSE && openSeries != null) {
            openSeries = null
            fillChannels(browseCat)
            chanList?.setSelection(openFolderPos)
            return
        }
        when (screen) {
            Screen.PLAYER -> exitPlayer()
            Screen.BROWSE, Screen.SETTINGS -> showHome()
            Screen.HOME -> super.onBackPressed()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (skipIntro()) return true
        if (screen != Screen.PLAYER) return super.onKeyDown(keyCode, event)

        val live = playKind == Kind.LIVE
        val fwd = store.fwdSec * 1000L
        val back = store.backSec * 1000L
        val rc = event.repeatCount
        val isSeekKey = keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (!live && isSeekKey && rc > 0 && rc % 4 != 0) return true
        val accel = if (!store.accelSeek) 1 else when { rc < 4 -> 1; rc < 12 -> 2; rc < 24 -> 4; else -> 8 }
        val step = fwd
        return when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> { zap(1); true }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(-1); true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (live) zap(1) else changeVolume(10)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (live) zap(-1) else changeVolume(-10)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (live) exitPlayer() else seekBy(-back * accel)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!live) seekBy(fwd * accel)
                true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-3 * back); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(3 * fwd); true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                togglePause(); true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (live) exitPlayer() else togglePause()
                true
            }
            KeyEvent.KEYCODE_PROG_RED -> { cycleResize(); true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_INFO -> { playerMenu(); true }
            KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_LAST_CHANNEL -> { if (live) lastChannel(); true }
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { if (live) typeDigit(keyCode - KeyEvent.KEYCODE_0); true }
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> { if (live) typeDigit(keyCode - KeyEvent.KEYCODE_NUMPAD_0); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }
}
