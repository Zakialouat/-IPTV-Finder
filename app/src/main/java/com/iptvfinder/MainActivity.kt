package com.iptvfinder

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class Channel(val name: String, val url: String, val fallbackUrl: String? = null)
data class XtreamSource(val name: String, val server: String, val username: String, val password: String)

class MainActivity : Activity() {
    companion object {
        private const val PUBLIC_PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.m3u"
        private val PUBLIC_SOURCES = mutableListOf(
            "كل القنوات — iptv-org" to "https://iptv-org.github.io/iptv/index.m3u",
            "Free-TV — قنوات مجانية رسمية" to "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
            "قنوات المغرب" to "https://iptv-org.github.io/iptv/countries/ma.m3u",
            "المغرب العربي" to "https://iptv-org.github.io/iptv/regions/maghreb.m3u",
            "العالم العربي" to "https://iptv-org.github.io/iptv/regions/arab.m3u",
            "قنوات الأخبار" to "https://iptv-org.github.io/iptv/categories/news.m3u",
            "قنوات الرياضة" to "https://iptv-org.github.io/iptv/categories/sports.m3u"
        )
    }

    private var player: ExoPlayer? = null
    private var currentFallbackUrl: String? = null
    private var fallbackAttempted = false
    private lateinit var playerView: PlayerView
    private lateinit var playlistInput: EditText
    private lateinit var serverInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var channelList: ListView
    private lateinit var channelSearchInput: EditText
    private lateinit var channelAdapter: ArrayAdapter<String>
    private val visibleChannels = mutableListOf<Channel>()
    private lateinit var status: TextView
    private lateinit var serverCheckStatus: TextView
    private val channels = mutableListOf<Channel>()
    private val channelHealth = mutableMapOf<String, Boolean>()
    private val favoriteChannels = mutableListOf<Channel>()
    private val playbackHistory = mutableListOf<Channel>()
    private var showingFavorites = false
    private var showingHistory = false
    private var currentSourceIndex = 0
    private val savedXtreamSources = mutableListOf<XtreamSource>()
    private val xtreamSourceUrls = mutableListOf<String>()
    private var currentXtreamIndex = -1
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadSavedXtreamSources()
        loadChannelCollections()
        buildScreen()
        // Refresh both remote catalogs whenever the app starts.
        fetchXtreamSources()
        fetchRemotePlaylistSources()
        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            playerView.player = exoPlayer
            exoPlayer.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    runOnUiThread {
                        val fallback = currentFallbackUrl
                        if (!fallbackAttempted && !fallback.isNullOrBlank()) {
                            fallbackAttempted = true
                            status.text = "تعذرت الصيغة الأولى؛ أجرب صيغة بث بديلة..."
                            exoPlayer.stop()
                            exoPlayer.clearMediaItems()
                            exoPlayer.setMediaItem(MediaItem.fromUri(fallback))
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        } else {
                            status.text = "فشل تشغيل القناة (${error.errorCodeName}). جرّب قناة أخرى؛ قد يكون رابط المصدر متوقفاً أو محجوباً."
                        }
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        runOnUiThread { status.text = "✓ القناة جاهزة للتشغيل." }
                    }
                }
            })
        }
        // Start with a public M3U playlist. Xtream accounts are loaded only
        // from user-authorized sources or credentials entered by the user.
        playlistInput.setText(PUBLIC_SOURCES[currentSourceIndex].second)
        loadPlaylist(PUBLIC_SOURCES[currentSourceIndex].second)
    }

    private fun field(hintText: String, secret: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(12, 4, 12, 4)
            if (secret) inputType = 0x81
        }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(18))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(3, 7, 25), Color.rgb(13, 17, 55), Color.rgb(7, 25, 48))
            )
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val heading = TextView(this).apply {
            text = "IPTV Finder"
            textSize = 30f
            setTypeface(null, android.graphics.Typeface.BOLD_ITALIC)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
        }
        val tagline = TextView(this).apply {
            text = "ابحث .. اكتشف .. استمتع"
            textSize = 16f
            setTextColor(Color.rgb(85, 205, 255))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        val hero = TextView(this).apply {
            text = "▶   أفضل قوائم IPTV من مصادر موثوقة\nبجودة عالية"
            textSize = 21f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(24), dp(12), dp(24))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(5, 35, 105), Color.rgb(35, 10, 105), Color.rgb(5, 70, 105))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(30, 170, 255))
            }
        }
        fun sectionTitle(label: String) = TextView(this).apply {
            text = label
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(4), dp(16), dp(4), dp(8))
        }
        fun tile(symbol: String, label: String, colors: IntArray, action: () -> Unit): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(10), dp(5), dp(10))
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, colors
                ).apply {
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(2), Color.argb(210, 95, 125, 255))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            val glyph = TextView(this).apply {
                text = symbol
                textSize = 38f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            val caption = TextView(this).apply {
                text = label
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }
            glyph.isClickable = false
            glyph.isFocusable = false
            caption.isClickable = false
            caption.isFocusable = false
            card.addView(glyph)
            card.addView(caption)
            return card
        }
        fun addTileRow(items: List<LinearLayout>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            items.forEach { item ->
                row.addView(item, LinearLayout.LayoutParams(0, dp(112), 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            page.addView(row)
        }

        page.addView(heading)
        page.addView(tagline)
        page.addView(hero, LinearLayout.LayoutParams(-1, dp(142)).apply {
            setMargins(0, dp(4), 0, dp(10))
        })
        page.addView(sectionTitle("الخدمات الرئيسية"))
        addTileRow(listOf(
            tile("⌕", "اكتشاف قوائم\nGitHub", intArrayOf(Color.rgb(105, 0, 210), Color.rgb(35, 10, 100))) { discoverGitHubPlaylists() },
            tile("▤", "إضافة سيرفر\nيدوياً", intArrayOf(Color.rgb(0, 95, 210), Color.rgb(5, 25, 100))) { scroll.post { scroll.smoothScrollTo(0, serverInput.top); serverInput.requestFocus(); serverInput.setSelection(serverInput.text.length) } },
            tile("★", "المفضلة", intArrayOf(Color.rgb(105, 0, 180), Color.rgb(35, 10, 95))) { showFavorites() }
        ))
        addTileRow(listOf(
            tile("⟳", "تحديث القوائم", intArrayOf(Color.rgb(0, 160, 150), Color.rgb(0, 55, 90))) { loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL }); scroll.post { scroll.smoothScrollTo(0, channelList.top) } },
            tile("▷", "مشغل IPTV", intArrayOf(Color.rgb(205, 105, 0), Color.rgb(95, 35, 0))) { scroll.post { scroll.smoothScrollTo(0, playerView.top); playerView.requestFocus() } },
            tile("ⓘ", "حول التطبيق", intArrayOf(Color.rgb(80, 150, 0), Color.rgb(15, 75, 20))) { android.app.AlertDialog.Builder(this).setTitle("حول IPTV Finder").setMessage("تطبيق لاكتشاف قوائم M3U وإدارة مصادر Xtream وتشغيل القنوات التي تملك حق الوصول إليها.\n\nاضغط على قناة لتشغيلها، واضغط مطولاً لإضافتها أو إزالتها من المفضلة.").setPositiveButton("حسناً", null).show() }
        ))

        page.addView(sectionTitle("إعدادات Xtream Codes"))
        serverInput = field("رابط السيرفر، مثال: https://example.com")
        usernameInput = field("اسم المستخدم")
        passwordInput = field("كلمة المرور", secret = true)
        playlistInput = field("رابط قائمة M3U المصرّح بها")
        serverCheckStatus = TextView(this).apply {
            text = "لم يتم فحص السيرفر بعد"
            setTextColor(Color.LTGRAY)
            textSize = 13f
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        fun styleInput(view: EditText) {
            view.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(18, 27, 58))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(55, 115, 205))
            }
        }
        listOf(serverInput, usernameInput, passwordInput, playlistInput).forEach {
            styleInput(it)
            page.addView(it, LinearLayout.LayoutParams(-1, dp(48)).apply {
                setMargins(0, dp(4), 0, dp(4))
            })
        }
        page.addView(serverCheckStatus)
        fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(35, 65, 145)))
            setOnClickListener { action() }
        }
        val checkServerButton = actionButton("⌕ فحص السيرفر") {
            checkXtreamServer(serverInput.text.toString().trim(), usernameInput.text.toString().trim(), passwordInput.text.toString())
        }
        val xtreamButton = actionButton("دخول Xtream Codes") {
            loadXtream(serverInput.text.toString().trim(), usernameInput.text.toString().trim(), passwordInput.text.toString())
        }
        val saveXtreamButton = actionButton("حفظ السيرفر") { saveCurrentXtreamSource() }
        val switchXtreamButton = actionButton("تبديل سيرفر Xtream") { switchNextXtreamSource() }
        val manageSourcesButton = actionButton("مصادر الجلب") { addXtreamSourceUrl() }
        val fetchSourcesButton = actionButton("جلب السيرفرات") { fetchXtreamSources() }
        listOf(checkServerButton, xtreamButton, saveXtreamButton, switchXtreamButton, manageSourcesButton, fetchSourcesButton).forEach {
            page.addView(it, LinearLayout.LayoutParams(-1, dp(46)).apply { setMargins(0, dp(3), 0, dp(3)) })
        }

        page.addView(sectionTitle("قوائم M3U"))
        page.addView(actionButton("تحديث القنوات المفتوحة") {
            loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL })
        })
        page.addView(actionButton("تبديل مصدر القنوات") {
            currentSourceIndex = (currentSourceIndex + 1) % PUBLIC_SOURCES.size
            val source = PUBLIC_SOURCES[currentSourceIndex]
            playlistInput.setText(source.second)
            status.text = "تم اختيار المصدر: ${source.first}"
            loadPlaylist(source.second)
        })
        page.addView(actionButton("فحص روابط القنوات") { checkLoadedChannelLinks() })
        status = TextView(this).apply {
            text = "ابدأ بالقنوات المفتوحة، أو أدخل بيانات Xtream التي تملك حق استخدامها."
            setTextColor(Color.LTGRAY)
            textSize = 13f
            setPadding(dp(4), dp(10), dp(4), dp(8))
        }
        page.addView(status)
        playerView = PlayerView(this).apply {
            useController = true
            layoutParams = LinearLayout.LayoutParams(-1, dp(205))
        }
        page.addView(playerView)
        channelSearchInput = field("ابحث عن قناة بالاسم").apply {
            visibility = android.view.View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    filterChannels(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        val searchButton = actionButton("⌕ بحث عن قناة") {
            channelSearchInput.visibility =
                if (channelSearchInput.visibility == android.view.View.VISIBLE) android.view.View.GONE
                else android.view.View.VISIBLE
            if (channelSearchInput.visibility == android.view.View.VISIBLE) channelSearchInput.requestFocus()
            else channelSearchInput.text.clear()
        }
        page.addView(searchButton)
        page.addView(channelSearchInput, LinearLayout.LayoutParams(-1, dp(44)))
        channelList = ListView(this).apply { setBackgroundColor(Color.rgb(13, 20, 42)) }
        page.addView(channelList, LinearLayout.LayoutParams(-1, dp(300)))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(5, 10, 35))
                setStroke(dp(1), Color.rgb(80, 55, 160))
                cornerRadius = dp(18).toFloat()
            }
        }
        fun navAction(label: String, action: () -> Unit) {
            val item = TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.rgb(220, 210, 255))
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(3), dp(8), dp(3), dp(8))
                setOnClickListener { action() }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
        navAction("⌂\nالرئيسية") { scroll.smoothScrollTo(0, 0); status.text = "الصفحة الرئيسية" }
        navAction("▤\nالقوائم") { restoreAllChannels(); channelList.requestFocus(); scroll.post { scroll.smoothScrollTo(0, channelList.top) } }
        navAction("★\nالمفضلة") { showFavorites(); scroll.post { scroll.smoothScrollTo(0, channelList.top) } }
        navAction("◷\nالسجل") { showHistory(); scroll.post { scroll.smoothScrollTo(0, channelList.top) } }
        navAction("•••\nالمزيد") {
            android.app.AlertDialog.Builder(this).setTitle("المزيد")
                .setItems(arrayOf("حول التطبيق", "تحديث القوائم", "جلب سيرفرات Xtream")) { _, which ->
                    when (which) {
                        0 -> status.text = "IPTV Finder — اكتشاف وتشغيل قوائم IPTV."
                        1 -> loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL })
                        2 -> fetchXtreamSources()
                    }
                }.show()
        }
        page.addView(nav, LinearLayout.LayoutParams(-1, dp(58)).apply { setMargins(0, dp(12), 0, 0) })
        scroll.addView(page)
        setContentView(scroll)
    }

    private fun fetchRemotePlaylistSources() {
        val catalogUrl = "https://raw.githubusercontent.com/Zakialouat/-IPTV-Finder/main/playlist-sources.json"
        executor.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(catalogUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                }
                if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP " + connection.responseCode)
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val array = org.json.JSONObject(body).optJSONArray("sources") ?: JSONArray()
                val additions = mutableListOf<Pair<String, String>>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val name = item.optString("name").trim()
                    val address = item.optString("url").trim()
                    if (name.isNotBlank() && (address.startsWith("https://") || address.startsWith("http://"))) additions.add(name to address)
                }
                runOnUiThread {
                    additions.forEach { source -> if (PUBLIC_SOURCES.none { it.second == source.second }) PUBLIC_SOURCES.add(source) }
                    status.text = "✓ تم تحديث مصادر القنوات: " + PUBLIC_SOURCES.size + " مصدر متاح."
                }
            } catch (_: Exception) {
                runOnUiThread { status.text = "تعذر تحديث فهرس المصادر؛ ستُستخدم المصادر المدمجة." }
            } finally { connection?.disconnect() }
        }
    }

    private fun addXtreamSourceUrl() {
        val input = EditText(this).apply {
            hint = "https://example.com/xtream-sources.json"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("إضافة مصدر Xtream")
            .setMessage("أضف رابط TXT أو CSV أو JSON يحتوي فقط على حسابات تملك حق استخدامها.")
            .setView(input)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("إضافة") { _, _ ->
                val address = input.text.toString().trim()
                if (!(address.startsWith("https://") || address.startsWith("http://"))) {
                    status.text = "أدخل رابط HTTP أو HTTPS صحيح."
                } else if (!xtreamSourceUrls.contains(address)) {
                    xtreamSourceUrls.add(address)
                    persistXtreamSourceUrls()
                    status.text = "✓ تمت إضافة مصدر الجلب."
                } else {
                    status.text = "هذا المصدر مضاف من قبل."
                }
            }.show()
    }

    private fun persistXtreamSourceUrls() {
        getSharedPreferences("iptv_finder", MODE_PRIVATE).edit()
            .putString("xtream_source_urls", JSONArray(xtreamSourceUrls).toString()).apply()
    }

    private fun loadXtreamSourceUrls() {
        // Remote catalog is maintained separately from the Android application.
        val remoteCatalog = "https://raw.githubusercontent.com/Zakialouat/-IPTV-Finder/main/xtream-sources.json"
        if (!xtreamSourceUrls.contains(remoteCatalog)) xtreamSourceUrls.add(remoteCatalog)
        try {
            val raw = getSharedPreferences("iptv_finder", MODE_PRIVATE)
                .getString("xtream_source_urls", "[]") ?: "[]"
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val address = array.optString(i).trim()
                if (address.startsWith("https://") || address.startsWith("http://")) {
                    if (!xtreamSourceUrls.contains(address)) xtreamSourceUrls.add(address)
                }
            }
        } catch (_: Exception) { xtreamSourceUrls.clear() }
    }

    private fun parseXtreamSourceDocument(body: String): List<XtreamSource> {
        val parsed = mutableListOf<XtreamSource>()
        val trimmed = body.trim()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val array = if (trimmed.startsWith("[")) JSONArray(trimmed)
                else org.json.JSONObject(trimmed).optJSONArray("servers")
                    ?: org.json.JSONObject(trimmed).optJSONArray("sources") ?: JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val server = item.optString("server", item.optString("url", "")).trim().trimEnd('/')
                val username = item.optString("username", item.optString("user", "")).trim()
                val password = item.optString("password", item.optString("pass", ""))
                val name = item.optString("name", "مصدر مستورد")
                if ((server.startsWith("https://") || server.startsWith("http://")) &&
                    username.isNotBlank() && password.isNotBlank()) {
                    parsed.add(XtreamSource(name, server, username, password))
                }
            }
        } else {
            trimmed.lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isBlank() || line.startsWith("#") ||
                    line.startsWith("server", true) || line.startsWith("url,", true)) return@forEach
                val separator = when {
                    line.contains("|") -> "|"
                    line.contains(",") -> ","
                    line.contains("\t") -> "\t"
                    else -> return@forEach
                }
                val parts = line.split(separator).map { it.trim().trim('"') }
                if (parts.size >= 3) {
                    val server = parts[0].trimEnd('/')
                    if ((server.startsWith("https://") || server.startsWith("http://")) &&
                        parts[1].isNotBlank() && parts[2].isNotBlank()) {
                        parsed.add(XtreamSource("مصدر مستورد", server, parts[1], parts[2]))
                    }
                }
            }
        }
        return parsed.distinctBy { "${it.server}| ${it.username}" }
    }

    private fun fetchXtreamSources() {
        if (xtreamSourceUrls.isEmpty()) {
            status.text = "أضف رابط مصدر TXT أو CSV أو JSON أولاً."
            return
        }
        status.text = "جارٍ جلب بيانات المصادر المضافة..."
        executor.execute {
            var imported = 0
            var failed = 0
            for (address in xtreamSourceUrls.toList()) {
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(address).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 12000
                        readTimeout = 15000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "IPTVFinder/1.0")
                    }
                    if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP ${connection.responseCode}")
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val found = parseXtreamSourceDocument(body)
                    found.forEach { candidate ->
                        val existing = savedXtreamSources.indexOfFirst {
                            it.server == candidate.server && it.username == candidate.username
                        }
                        if (existing >= 0) savedXtreamSources[existing] = candidate
                        else savedXtreamSources.add(candidate)
                        imported++
                    }
                } catch (_: Exception) {
                    failed++
                } finally {
                    connection?.disconnect()
                }
            }
            persistXtreamSources()
            runOnUiThread {
                status.text = "انتهى الجلب: أضيف/حدّث $imported حساباً، وتعذر فتح $failed مصدر. افحص الحساب قبل التشغيل."
                if (savedXtreamSources.isNotEmpty()) {
                    currentXtreamIndex = 0
                    val first = savedXtreamSources[0]
                    serverInput.setText(first.server)
                    usernameInput.setText(first.username)
                    passwordInput.setText(first.password)
                    serverCheckStatus.text = "تم استيراد الحسابات؛ اضغط فحص للتحقق من الأول."
                    serverCheckStatus.setTextColor(Color.YELLOW)
                }
            }
        }
    }

    private fun loadSavedXtreamSources() {
        loadXtreamSourceUrls()
        try {
            val raw = getSharedPreferences("iptv_finder", MODE_PRIVATE)
                .getString("xtream_sources", "[]") ?: "[]"
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val source = XtreamSource(
                    item.optString("name"), item.optString("server"),
                    item.optString("username"), item.optString("password")
                )
                if (source.server.isNotBlank() && source.username.isNotBlank() &&
                    savedXtreamSources.none { it.server == source.server && it.username == source.username }) {
                    savedXtreamSources.add(source)
                }
            }
        } catch (_: Exception) { savedXtreamSources.clear() }

        // User-provided Xtream account is bundled locally so it remains available
        // even if the remote GitHub catalog becomes private or unreachable.
        val bundledSource = XtreamSource(
            "caffe.link — Xtream Codes",
            "http://caffe.link:25461",
            "65juricaspoljar",
            "W2SC6bKvAqmU"
        )
        if (savedXtreamSources.none {
                it.server == bundledSource.server && it.username == bundledSource.username
            }) {
            savedXtreamSources.add(bundledSource)
            persistXtreamSources()
        }
    }

    private fun persistXtreamSources() {
        val array = JSONArray()
        savedXtreamSources.forEach { source ->
            array.put(org.json.JSONObject().apply {
                put("name", source.name)
                put("server", source.server)
                put("username", source.username)
                put("password", source.password)
            })
        }
        getSharedPreferences("iptv_finder", MODE_PRIVATE).edit()
            .putString("xtream_sources", array.toString()).apply()
    }

    private fun saveCurrentXtreamSource() {
        val server = serverInput.text.toString().trim().trimEnd('/')
        val username = usernameInput.text.toString().trim()
        val password = passwordInput.text.toString()
        if (!(server.startsWith("https://") || server.startsWith("http://")) ||
            username.isBlank() || password.isBlank()) {
            status.text = "أدخل رابط السيرفر وبيانات الدخول الصحيحة قبل الحفظ."
            return
        }
        val existing = savedXtreamSources.indexOfFirst {
            it.server == server && it.username == username
        }
        val source = XtreamSource("سيرفر ${savedXtreamSources.size + 1}", server, username, password)
        if (existing >= 0) {
            savedXtreamSources[existing] = source
            currentXtreamIndex = existing
        } else {
            savedXtreamSources.add(source)
            currentXtreamIndex = savedXtreamSources.lastIndex
        }
        persistXtreamSources()
        status.text = "✓ تم حفظ السيرفر على هذا الجهاز."
    }

    private fun switchNextXtreamSource() {
        if (savedXtreamSources.isEmpty()) {
            status.text = "لا توجد مصادر Xtream متاحة."
            return
        }
        loadNextWorkingXtreamSource((currentXtreamIndex + 1).coerceAtLeast(0))
    }

    // Select a source only after its Xtream API returns a non-empty live-channel list.
    private fun loadNextWorkingXtreamSource(startIndex: Int) {
        if (savedXtreamSources.isEmpty()) {
            status.text = "لا توجد مصادر Xtream متاحة."
            return
        }
        status.text = "جارٍ فحص المصادر والبحث عن سيرفر يعرض قنوات..."
        serverCheckStatus.text = "يتم اختبار المصادر بالتتابع..."
        serverCheckStatus.setTextColor(Color.YELLOW)
        executor.execute {
            var selectedIndex = -1
            var selectedChannels: List<Channel> = emptyList()
            var lastError = "لم يُرجع أي مصدر قنوات"
            for (offset in savedXtreamSources.indices) {
                val index = (startIndex + offset) % savedXtreamSources.size
                val source = savedXtreamSources[index]
                var connection: HttpURLConnection? = null
                try {
                    val base = source.server.trimEnd('/')
                    val user = URLEncoder.encode(source.username, "UTF-8")
                    val pass = URLEncoder.encode(source.password, "UTF-8")
                    val endpoint = "$base/player_api.php?username=$user&password=$pass&action=get_live_streams"
                    connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 9000
                        readTimeout = 12000
                        requestMethod = "GET"
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "IPTVFinder/1.0")
                    }
                    if (connection.responseCode !in 200..299) {
                        throw IllegalStateException("HTTP ${connection.responseCode}")
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONArray(body)
                    val parsed = mutableListOf<Channel>()
                    for (i in 0 until json.length()) {
                        val item = json.optJSONObject(i) ?: continue
                        val id = item.optString("stream_id")
                        val name = item.optString("name", "قناة بدون اسم")
                        if (id.isNotBlank()) {
                            val direct = item.optString("direct_source", "").trim()
                            val streamType = item.optString("stream_type", "live").ifBlank { "live" }
                            val extension = item.optString("container_extension", "ts")
                                .trim().removePrefix(".").ifBlank { "ts" }
                            val pathUser = android.net.Uri.encode(source.username)
                            val pathPass = android.net.Uri.encode(source.password)
                            val streamId = android.net.Uri.encode(id)
                            val streamUrl = if (direct.startsWith("http://") || direct.startsWith("https://")) {
                                direct
                            } else {
                                "$base/$streamType/$pathUser/$pathPass/$streamId.$extension"
                            }
                            val alternateExtension = if (extension.equals("ts", true)) "m3u8" else "ts"
                            val fallbackUrl = if (direct.startsWith("http://") || direct.startsWith("https://")) {
                                null
                            } else {
                                "$base/$streamType/$pathUser/$pathPass/$streamId.$alternateExtension"
                            }
                            parsed.add(Channel(name, streamUrl, fallbackUrl))
                        }
                    }
                    if (parsed.isNotEmpty()) {
                        selectedIndex = index
                        selectedChannels = parsed
                        break
                    }
                    lastError = "استجابة فارغة من ${source.name}"
                } catch (e: Exception) {
                    lastError = "${source.name}: ${e.localizedMessage ?: "تعذر الاتصال"}"
                } finally {
                    connection?.disconnect()
                }
            }
            runOnUiThread {
                if (selectedIndex >= 0) {
                    currentXtreamIndex = selectedIndex
                    val source = savedXtreamSources[selectedIndex]
                    serverInput.setText(source.server)
                    usernameInput.setText(source.username)
                    passwordInput.setText(source.password)
                    serverCheckStatus.text = "✓ يعمل: ${source.name} — تم العثور على ${selectedChannels.size} قناة"
                    serverCheckStatus.setTextColor(Color.rgb(70, 220, 110))
                    showChannels(selectedChannels, "Xtream — ${source.name}")
                } else {
                    serverCheckStatus.text = "✗ لم ينجح أي مصدر Xtream"
                    serverCheckStatus.setTextColor(Color.rgb(255, 90, 90))
                    status.text = "تعذر العثور على سيرفر يعرض قنوات. آخر نتيجة: $lastError"
                }
            }
        }
    }

    private fun checkXtreamServer(server: String, username: String, password: String) {
        if (server.isBlank() || username.isBlank() || password.isBlank()) {
            serverCheckStatus.text = "أدخل رابط السيرفر وبيانات الدخول أولاً."
            serverCheckStatus.setTextColor(Color.RED)
            return
        }
        if (!server.startsWith("https://") && !server.startsWith("http://")) {
            serverCheckStatus.text = "رابط السيرفر غير صحيح."
            serverCheckStatus.setTextColor(Color.RED)
            return
        }
        serverCheckStatus.text = "جارٍ فحص السيرفر..."
        serverCheckStatus.setTextColor(Color.YELLOW)
        executor.execute {
            var connection: HttpURLConnection? = null
            try {
                val base = server.trimEnd('/')
                val user = URLEncoder.encode(username, "UTF-8")
                val pass = URLEncoder.encode(password, "UTF-8")
                val apiUrl = "$base/player_api.php?username=$user&password=$pass"
                connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 12000
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                }
                if (connection.responseCode !in 200..299) {
                    throw IllegalStateException("رمز الاستجابة: ${connection.responseCode}")
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = org.json.JSONObject(body)
                val userInfo = json.optJSONObject("user_info")
                val serverInfo = json.optJSONObject("server_info")
                if (userInfo == null && serverInfo == null) {
                    throw IllegalStateException("استجابة API غير معروفة")
                }
                if (userInfo != null && userInfo.has("auth") && userInfo.optInt("auth", 0) != 1) {
                    throw IllegalStateException("بيانات الدخول غير صالحة")
                }
                runOnUiThread {
                    serverCheckStatus.text = "✓ السيرفر يعمل وبيانات الدخول مقبولة"
                    serverCheckStatus.setTextColor(Color.rgb(70, 220, 110))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    serverCheckStatus.text = "✗ السيرفر لا يعمل أو بيانات الدخول غير صحيحة"
                    serverCheckStatus.setTextColor(Color.rgb(255, 90, 90))
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun loadXtream(server: String, username: String, password: String) {
        if (server.isBlank() || username.isBlank() || password.isBlank()) {
            status.text = "أدخل رابط السيرفر واسم المستخدم وكلمة المرور."
            return
        }
        if (!server.startsWith("https://") && !server.startsWith("http://")) {
            status.text = "رابط السيرفر يجب أن يبدأ بـ https:// أو http://"
            return
        }
        status.text = "جارٍ الاتصال بالسيرفر..."
        executor.execute {
            try {
                val base = server.trimEnd('/')
                val user = URLEncoder.encode(username, "UTF-8")
                val pass = URLEncoder.encode(password, "UTF-8")
                val apiUrl = "$base/player_api.php?username=$user&password=$pass&action=get_live_streams"
                val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                }
                if (connection.responseCode !in 200..299) {
                    throw IllegalStateException("استجابة السيرفر: ${connection.responseCode}")
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val json = JSONArray(body)
                val parsed = mutableListOf<Channel>()
                for (i in 0 until json.length()) {
                    val item = json.optJSONObject(i) ?: continue
                    val id = item.optString("stream_id")
                    val name = item.optString("name", "قناة بدون اسم")
                    if (id.isNotBlank()) {
                        val direct = item.optString("direct_source", "").trim()
                        val streamType = item.optString("stream_type", "live").ifBlank { "live" }
                        val extension = item.optString("container_extension", "ts")
                            .trim().removePrefix(".").ifBlank { "ts" }
                        val pathUser = android.net.Uri.encode(username)
                        val pathPass = android.net.Uri.encode(password)
                        val streamId = android.net.Uri.encode(id)
                        val streamUrl = if (direct.startsWith("http://") || direct.startsWith("https://")) {
                            direct
                        } else {
                            "$base/$streamType/$pathUser/$pathPass/$streamId.$extension"
                        }
                        val alternateExtension = if (extension.equals("ts", true)) "m3u8" else "ts"
                        val fallbackUrl = if (direct.startsWith("http://") || direct.startsWith("https://")) {
                            null
                        } else {
                            "$base/$streamType/$pathUser/$pathPass/$streamId.$alternateExtension"
                        }
                        parsed.add(Channel(name, streamUrl, fallbackUrl))
                    }
                }
                showChannels(parsed, "Xtream Codes")
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر الاتصال: ${e.localizedMessage ?: "تحقق من بياناتك والسيرفر"}"
                }
            }
        }
    }

    // Search public GitHub repositories for M3U playlists.
    // Public visibility alone is not proof that a stream is authorized.
    // Discover playlists from a small, curated set of public GitHub-hosted raw files.
    // This deliberately avoids GitHub Search/REST API calls, which are rate-limited.
    private fun discoverGitHubPlaylists() {
        status.text = "جارٍ فحص مصادر قوائم GitHub العامة دون استخدام واجهة البحث..."
        executor.execute {
            val playlistSources = linkedMapOf(
                "iptv-org — كل القنوات" to "https://iptv-org.github.io/iptv/index.m3u",
                "iptv-org — المغرب" to "https://iptv-org.github.io/iptv/countries/ma.m3u",
                "iptv-org — المغرب العربي" to "https://iptv-org.github.io/iptv/regions/maghreb.m3u",
                "iptv-org — العالم العربي" to "https://iptv-org.github.io/iptv/regions/arab.m3u",
                "iptv-org — الأخبار" to "https://iptv-org.github.io/iptv/categories/news.m3u",
                "iptv-org — الرياضة" to "https://iptv-org.github.io/iptv/categories/sports.m3u",
                "Free-TV — قنوات مجانية" to "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u"
            )
            val combined = mutableListOf<Channel>()
            var successfulLists = 0
            var failedLists = 0
            var totalBytes = 0L

            for ((sourceName, address) in playlistSources) {
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(address).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 12000
                        readTimeout = 20000
                        instanceFollowRedirects = true
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "IPTVFinder/1.0")
                        setRequestProperty("Accept", "application/vnd.apple.mpegurl, text/plain, */*")
                    }
                    if (connection.responseCode !in 200..299) {
                        throw IllegalStateException("HTTP ${connection.responseCode}")
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    totalBytes += body.length.toLong()
                    if (!body.trimStart().startsWith("#EXTM3U", ignoreCase = true)) {
                        throw IllegalStateException("الملف ليس قائمة M3U")
                    }

                    var name = sourceName
                    var foundInSource = 0
                    body.lineSequence().forEach { raw ->
                        val line = raw.trim()
                        if (line.startsWith("#EXTINF", ignoreCase = true)) {
                            name = line.substringAfterLast(",", sourceName).trim()
                                .ifBlank { sourceName }
                        } else if (line.startsWith("http://") || line.startsWith("https://")) {
                            combined.add(Channel(name, line))
                            foundInSource++
                            name = sourceName
                        }
                    }
                    if (foundInSource > 0) successfulLists++ else failedLists++
                } catch (_: Exception) {
                    failedLists++
                } finally {
                    connection?.disconnect()
                }
            }

            val unique = combined.distinctBy { it.url }
            runOnUiThread {
                if (unique.isEmpty()) {
                    status.text = "لم يتم تحميل قنوات من المصادر الحالية. نجح $successfulLists من ${playlistSources.size} مصادر؛ تعذر $failedLists. حاول لاحقاً أو استخدم تبديل المصدر."
                } else {
                    showChannels(
                        unique,
                        "GitHub: $successfulLists مصادر ناجحة، $failedLists متعذرة"
                    )
                }
            }
        }
    }

    private fun loadPlaylist(address: String) {
        if (!address.startsWith("https://") && !address.startsWith("http://")) {
            status.text = "أدخل رابط HTTP أو HTTPS صحيح."
            return
        }
        status.text = "جارٍ تحميل القائمة..."
        executor.execute {
            try {
                val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                }
                val parsed = mutableListOf<Channel>()
                connection.inputStream.bufferedReader().useLines { lines ->
                    var name = "قناة بدون اسم"
                    lines.forEach { raw ->
                        val line = raw.trim()
                        if (line.startsWith("#EXTINF", ignoreCase = true)) {
                            name = line.substringAfterLast(",", "قناة بدون اسم").trim()
                                .ifBlank { "قناة بدون اسم" }
                        } else if (line.isNotEmpty() && !line.startsWith("#") &&
                            (line.startsWith("http://") || line.startsWith("https://"))) {
                            parsed.add(Channel(name, line))
                            name = "قناة بدون اسم"
                        }
                    }
                }
                connection.disconnect()
                showChannels(parsed, "M3U")
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر تحميل القائمة: ${e.localizedMessage ?: "خطأ في الاتصال"}"
                }
            }
        }
    }

    private fun showChannels(parsed: List<Channel>, source: String) {
        runOnUiThread {
            channels.clear()
            channels.addAll(parsed)
            channelSearchInput.text.clear()
            visibleChannels.clear()
            visibleChannels.addAll(channels)
            channelAdapter = ArrayAdapter(
                this, android.R.layout.simple_list_item_1, visibleChannels.map { channelLabel(it) }
            )
            channelList.adapter = channelAdapter
            status.text = "مصدر $source: تم العثور على ${channels.size} قناة."
            channelList.setOnItemClickListener { _, _, position, _ ->
                if (position in visibleChannels.indices) playChannel(visibleChannels[position])
            }
            channelList.setOnItemLongClickListener { _, _, position, _ ->
                if (position in visibleChannels.indices) toggleFavorite(visibleChannels[position])
                true
            }
        }
    }

    private fun filterChannels(query: String) {
        val normalized = query.trim()
        visibleChannels.clear()
        if (normalized.isBlank()) {
            visibleChannels.addAll(channels)
        } else {
            visibleChannels.addAll(channels.filter { it.name.contains(normalized, ignoreCase = true) })
        }
        if (::channelAdapter.isInitialized) {
            channelAdapter.clear()
            channelAdapter.addAll(visibleChannels.map { channelLabel(it) })
            channelAdapter.notifyDataSetChanged()
        }
        status.text = if (normalized.isBlank()) {
            "عدد القنوات: ${channels.size}"
        } else {
            "نتائج البحث: ${visibleChannels.size} من ${channels.size}"
        }
    }

    private fun channelLabel(channel: Channel): String {
        return when (channelHealth[channel.url]) {
            true -> "🟢 ${channel.name} — الرابط يستجيب"
            false -> "🔴 ${channel.name} — تعذر الوصول"
            null -> "⚪ ${channel.name} — لم يُفحص"
        }
    }

    // Lightweight GET probe; ExoPlayer remains the definitive playback test.
    private fun probeStream(channel: Channel): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(channel.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "IPTVFinder/1.0")
                setRequestProperty("Range", "bytes=0-511")
            }
            if (connection.responseCode !in 200..299) {
                false
            } else {
                val stream = connection.inputStream
                val sample = ByteArray(512)
                val count = stream.read(sample)
                stream.close()
                val prefix = if (count > 0) String(sample, 0, count, Charsets.UTF_8).trimStart().lowercase() else ""
                !prefix.startsWith("<!doctype html") && !prefix.startsWith("<html")
            }
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun checkLoadedChannelLinks() {
        if (channels.isEmpty()) {
            status.text = "حمّل قائمة قنوات أولاً."
            return
        }
        val targets = channels.take(50)
        status.text = "جارٍ فحص أول ${targets.size} رابطاً..."
        executor.execute {
            var reachable = 0
            var unavailable = 0
            targets.forEachIndexed { index, channel ->
                val ok = probeStream(channel)
                channelHealth[channel.url] = ok
                if (ok) reachable++ else unavailable++
                if (index % 5 == 0 || index == targets.lastIndex) {
                    runOnUiThread {
                        channelAdapter.clear()
                        channelAdapter.addAll(visibleChannels.map { channelLabel(it) })
                        channelAdapter.notifyDataSetChanged()
                        status.text = "فحص الروابط: ${index + 1}/${targets.size} — تستجيب: $reachable، متعذرة: $unavailable"
                    }
                }
            }
            runOnUiThread {
                channelAdapter.clear()
                channelAdapter.addAll(visibleChannels.map { channelLabel(it) })
                channelAdapter.notifyDataSetChanged()
                status.text = "انتهى الفحص: $reachable رابطاً يستجيب و$unavailable تعذر الوصول إليه. الأخضر يعني أن الرابط استجاب فقط، وليس ضماناً نهائياً لفك البث."
            }
        }
    }

    private fun playChannel(channel: Channel) {
        addToPlaybackHistory(channel)
        status.text = "جارٍ تشغيل: ${channel.name}"
        currentFallbackUrl = channel.fallbackUrl
        fallbackAttempted = false
        try {
            val uri = android.net.Uri.parse(channel.url)
            if (uri.scheme != "http" && uri.scheme != "https") {
                status.text = "رابط القناة غير صالح."
                return
            }
            val exoPlayer = player
            if (exoPlayer == null) {
                status.text = "مشغّل الفيديو غير جاهز. أعد فتح التطبيق."
                return
            }
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } catch (e: Exception) {
            status.text = "حدث خطأ أثناء تشغيل القناة: ${e.localizedMessage ?: "رابط غير صالح"}"
        }
    }

    private fun channelCollectionJson(items: List<Channel>): String {
        val array = JSONArray()
        items.forEach { channel ->
            array.put(org.json.JSONObject().apply {
                put("name", channel.name)
                put("url", channel.url)
                put("fallbackUrl", channel.fallbackUrl ?: "")
            })
        }
        return array.toString()
    }

    private fun parseChannelCollection(raw: String?): List<Channel> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name").trim()
                val url = item.optString("url").trim()
                if (name.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) null
                else Channel(name, url, item.optString("fallbackUrl").takeIf { it.isNotBlank() })
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun loadChannelCollections() {
        val prefs = getSharedPreferences("iptv_finder", MODE_PRIVATE)
        favoriteChannels.clear()
        favoriteChannels.addAll(parseChannelCollection(prefs.getString("favorite_channels", "[]")))
        playbackHistory.clear()
        playbackHistory.addAll(parseChannelCollection(prefs.getString("playback_history", "[]")))
    }

    private fun persistChannelCollections() {
        getSharedPreferences("iptv_finder", MODE_PRIVATE).edit()
            .putString("favorite_channels", channelCollectionJson(favoriteChannels))
            .putString("playback_history", channelCollectionJson(playbackHistory))
            .apply()
    }

    private fun refreshChannelDisplay(items: List<Channel>, emptyMessage: String) {
        visibleChannels.clear()
        visibleChannels.addAll(items)
        if (!::channelAdapter.isInitialized) {
            channelAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, visibleChannels.map { channelLabel(it) })
            channelList.adapter = channelAdapter
        } else {
            channelAdapter.clear()
            channelAdapter.addAll(visibleChannels.map { channelLabel(it) })
            channelAdapter.notifyDataSetChanged()
        }
        status.text = if (items.isEmpty()) emptyMessage else "عدد القنوات المعروضة: ${items.size} — اضغط للتشغيل واضغط مطولاً لإدارة المفضلة."
    }

    private fun restoreAllChannels() {
        showingFavorites = false
        showingHistory = false
        refreshChannelDisplay(channels, "حمّل قائمة M3U أو سجّل الدخول إلى Xtream لعرض القنوات.")
    }

    private fun showFavorites() {
        showingFavorites = true
        showingHistory = false
        refreshChannelDisplay(favoriteChannels, "لا توجد قنوات في المفضلة بعد. اضغط مطولاً على أي قناة لإضافتها.")
    }

    private fun showHistory() {
        showingFavorites = false
        showingHistory = true
        refreshChannelDisplay(playbackHistory, "سجل المشاهدة فارغ حتى الآن.")
    }

    private fun toggleFavorite(channel: Channel) {
        val existing = favoriteChannels.indexOfFirst { it.url == channel.url }
        if (existing >= 0) {
            favoriteChannels.removeAt(existing)
            status.text = "تمت إزالة ${channel.name} من المفضلة."
        } else {
            favoriteChannels.add(0, channel)
            status.text = "★ تمت إضافة ${channel.name} إلى المفضلة."
        }
        persistChannelCollections()
        when {
            showingFavorites -> showFavorites()
            showingHistory -> showHistory()
            else -> {
                channelAdapter.clear()
                channelAdapter.addAll(visibleChannels.map { channelLabel(it) })
                channelAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun addToPlaybackHistory(channel: Channel) {
        playbackHistory.removeAll { it.url == channel.url }
        playbackHistory.add(0, channel)
        while (playbackHistory.size > 100) playbackHistory.removeAt(playbackHistory.lastIndex)
        persistChannelCollections()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        executor.shutdown()
        super.onDestroy()
    }
}