package com.iptvfinder

import android.app.Activity
import android.content.pm.ActivityInfo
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
import androidx.media3.ui.AspectRatioFrameLayout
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

    private var isEnglish = false
    private fun tr(ar: String, en: String): String = if (isEnglish) en else ar

    private var player: ExoPlayer? = null
    private var currentFallbackUrl: String? = null
    private var fallbackAttempted = false
    private lateinit var playerView: PlayerView
    private lateinit var screenRoot: LinearLayout
    private lateinit var fullscreenButton: TextView
    private lateinit var aspectButton: TextView
    private var isFullscreen = false
    private val fullscreenHiddenViews = mutableListOf<android.view.View>()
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
    private lateinit var xtreamSourcesSummary: TextView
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
        isEnglish = getSharedPreferences("iptv_finder", MODE_PRIVATE).getBoolean("english_ui", false)
        window.statusBarColor = Color.rgb(3, 7, 25)
        window.navigationBarColor = Color.rgb(3, 7, 25)
        window.decorView.systemUiVisibility = 0
        loadSavedXtreamSources()
        loadChannelCollections()
        buildScreen()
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
        // Load the first playlist before optional catalog refreshes so a slow
        // Xtream catalog cannot block the user's initial channel list.
        loadPlaylist(PUBLIC_SOURCES[currentSourceIndex].second)
        fetchXtreamSources()
        fetchRemotePlaylistSources()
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
        // Keep the layout close to the screen edges on compact phones, while
        // retaining a little breathing room on tablets and wide displays.
        val screenWidthDp = resources.configuration.screenWidthDp.coerceAtLeast(320)
        val horizontalInsetDp = if (screenWidthDp >= 600) 12 else 4
        val playerHeightDp = ((screenWidthDp - horizontalInsetDp * 2) * 9 / 16)
            .coerceIn(150, 280)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(dp(horizontalInsetDp), dp(4), dp(horizontalInsetDp), dp(4))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(3, 7, 25), Color.rgb(16, 16, 74), Color.rgb(7, 29, 53))
            ).apply {
                cornerRadius = dp(12).toFloat()
                setStroke(2, Color.argb(85, 124, 103, 255))
            }
        }
        screenRoot = root
        val heading = TextView(this).apply {
            text = "IPTV Finder"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
        }
        serverInput = field(tr("رابط السيرفر، مثال: https://example.com", "Server URL, e.g. https://example.com"))
        usernameInput = field(tr("اسم المستخدم", "Username"))
        passwordInput = field(tr("كلمة المرور", "Password"), secret = true)
        playlistInput = field(tr("أو رابط قائمة M3U المصرّح بها", "Or authorized M3U playlist URL"))
        serverCheckStatus = TextView(this).apply {
            text = tr("لم يتم فحص السيرفر بعد", "Server not checked yet")
            setTextColor(Color.LTGRAY)
            textSize = 13f
            setPadding(4, 2, 4, 6)
        }
        val serverRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val checkServerButton = Button(this).apply {
            text = "🔍 فحص"
            setOnClickListener {
                checkXtreamServer(
                    serverInput.text.toString().trim(),
                    usernameInput.text.toString().trim(),
                    passwordInput.text.toString()
                )
            }
        }
        serverRow.addView(serverInput, LinearLayout.LayoutParams(0, dp(46), 1f))
        serverRow.addView(checkServerButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)
        ))
        val xtreamButton = Button(this).apply {
            text = "دخول Xtream Codes"
            setOnClickListener {
                loadXtream(
                    serverInput.text.toString().trim(),
                    usernameInput.text.toString().trim(),
                    passwordInput.text.toString()
                )
            }
        }
        val saveXtreamButton = Button(this).apply {
            text = "💾 حفظ السيرفر"
            setOnClickListener { saveCurrentXtreamSource() }
        }
        val switchXtreamButton = Button(this).apply {
            text = "🔄 تبديل سيرفر Xtream"
            setOnClickListener { switchNextXtreamSource() }
        }
        val manageSourcesButton = Button(this).apply {
            text = "➕ مصادر الجلب"
            setOnClickListener { addXtreamSourceUrl() }
        }
        val fetchSourcesButton = Button(this).apply {
            text = "📥 جلب السيرفرات"
            setOnClickListener { fetchXtreamSources() }
        }
        val xtreamSourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(saveXtreamButton, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(switchXtreamButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        val fetchSourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(manageSourcesButton, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(fetchSourcesButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        val m3uButton = Button(this).apply {
            text = tr("تحديث القنوات المفتوحة", "Refresh free channels")
            setOnClickListener { loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL }) }
        }
        val githubDiscoverButton = Button(this).apply {
            text = tr("🌐 اكتشاف قوائم GitHub", "🌐 Discover GitHub playlists")
            setOnClickListener { discoverGitHubPlaylists() }
        }
        val checkChannelsButton = Button(this).apply {
            text = tr("🧪 فحص روابط القنوات", "🧪 Check channel links")
            setOnClickListener { checkLoadedChannelLinks() }
        }
        val switchSourceButton = Button(this).apply {
            text = tr("🔄 تبديل المصدر", "🔄 Switch source")
            setOnClickListener {
                currentSourceIndex = (currentSourceIndex + 1) % PUBLIC_SOURCES.size
                val source = PUBLIC_SOURCES[currentSourceIndex]
                playlistInput.setText(source.second)
                status.text = "تم اختيار المصدر: ${source.first}"
                loadPlaylist(source.second)
            }
        }
        val sourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(m3uButton, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(switchSourceButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        status = TextView(this).apply {
            text = "ابدأ بالقنوات المفتوحة، أو أدخل بيانات Xtream التي تملك حق استخدامها وأضف مصادر حسابات موثوقة."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(4, 4, 4, 6)
        }
        playerView = PlayerView(this).apply {
            useController = true
            layoutParams = LinearLayout.LayoutParams(-1, dp(playerHeightDp))
        }
        fullscreenButton = TextView(this).apply {
            text = "⛶"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = tr("تكبير الشاشة", "Enter fullscreen")
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(185, 8, 15, 35))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.argb(150, 150, 150, 255))
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { toggleFullscreen() }
        }
        playerView.addView(fullscreenButton, android.widget.FrameLayout.LayoutParams(
            dp(48), dp(44), Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(8), dp(8), 0) })
        aspectButton = TextView(this).apply {
            text = "▭"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = tr("تغيير أبعاد الصورة", "Change video aspect")
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(185, 8, 15, 35))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.argb(150, 150, 150, 255))
            }
            setOnClickListener { showAspectRatioMenu() }
        }
        playerView.addView(aspectButton, android.widget.FrameLayout.LayoutParams(
            dp(48), dp(44), Gravity.TOP or Gravity.START
        ).apply { setMargins(dp(8), dp(8), 0, 0) })
        channelList = ListView(this).apply {
            setBackgroundColor(Color.rgb(28, 34, 44))
        }
        channelSearchInput = field(tr("ابحث عن قناة بالاسم", "Search channels by name")).apply {
            visibility = android.view.View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    filterChannels(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val searchButton = Button(this).apply {
            text = tr("🔍 بحث", "🔍 Search")
            contentDescription = tr("البحث عن قناة", "Search channels")
            setOnClickListener {
                channelSearchInput.visibility =
                    if (channelSearchInput.visibility == android.view.View.VISIBLE) android.view.View.GONE
                    else android.view.View.VISIBLE
                if (channelSearchInput.visibility == android.view.View.VISIBLE) {
                    channelSearchInput.requestFocus()
                } else {
                    channelSearchInput.text.clear()
                }
            }
        }
        searchRow.addView(searchButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
        ))
        searchRow.addView(channelSearchInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        lateinit var menuPanel: ScrollView
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.gravity = Gravity.CENTER_VERTICAL
        topBar.addView(heading, LinearLayout.LayoutParams(0, dp(48), 1f))
        val menuButton = TextView(this).apply {
            text = "☰"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = "فتح القائمة"
            setPadding(dp(12), 0, dp(8), 0)
        }
        topBar.addView(menuButton, LinearLayout.LayoutParams(dp(56), dp(48)))
        val languageButton = Button(this).apply {
            text = if (isEnglish) "عربي" else "EN"
            setOnClickListener {
                isEnglish = !isEnglish
                getSharedPreferences("iptv_finder", MODE_PRIVATE).edit().putBoolean("english_ui", isEnglish).apply()
                recreate()
            }
        }
        topBar.addView(languageButton, LinearLayout.LayoutParams(dp(64), dp(44)))
        val menuContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "Xtream Codes"
                setTextColor(Color.WHITE)
                textSize = 18f
                setPadding(8, 10, 8, 6)
            })
            xtreamSourcesSummary = TextView(this@MainActivity).apply {
                text = savedXtreamSources.joinToString("\n") { "• ${it.name}" }
                    .ifBlank { "لا توجد سيرفرات محفوظة؛ استخدم جلب السيرفرات." }
                setTextColor(Color.WHITE)
                textSize = 14f
                setPadding(dp(8), dp(4), dp(8), dp(8))
            }
            addView(xtreamSourcesSummary, LinearLayout.LayoutParams(-1, -2))
            saveXtreamButton.visibility = android.view.View.GONE
            addView(xtreamSourceRow)
            addView(fetchSourceRow)
            addView(TextView(this@MainActivity).apply {
                text = "M3U"
                setTextColor(Color.WHITE)
                textSize = 18f
                setPadding(8, 12, 8, 6)
            })
            addView(playlistInput, LinearLayout.LayoutParams(-1, dp(46)))
            addView(sourceRow)
            addView(githubDiscoverButton, LinearLayout.LayoutParams(-1, dp(48)))
            addView(checkChannelsButton, LinearLayout.LayoutParams(-1, dp(46)))
        }
        menuPanel = ScrollView(this).apply {
            visibility = android.view.View.GONE
            isFillViewport = true
            setBackgroundColor(Color.rgb(12, 19, 43))
            addView(menuContent)
        }
        menuButton.setOnClickListener {
            val opening = menuPanel.visibility != android.view.View.VISIBLE
            menuPanel.visibility = if (opening) android.view.View.VISIBLE else android.view.View.GONE
            menuButton.contentDescription = if (opening) "إغلاق القائمة" else "فتح القائمة"
        }
        root.addView(topBar)
        root.addView(menuPanel, LinearLayout.LayoutParams(-1, dp(190)))
        root.addView(status)
        root.addView(playerView)
        // Keep channel search visible on the main screen, outside the hamburger menu.
        root.addView(searchRow)
        root.addView(channelList, LinearLayout.LayoutParams(-1, 0, 1f))
        fullscreenHiddenViews.clear()
        fullscreenHiddenViews.addAll(listOf(topBar, menuPanel, status, searchRow, channelList))
        setContentView(root)
    }

    private fun showAspectRatioMenu() {
        val popup = PopupMenu(this, aspectButton)
        val modes = listOf(
            tr("تلقائي / احتواء", "Fit / Original") to AspectRatioFrameLayout.RESIZE_MODE_FIT,
            tr("ملء مع قص الأطراف", "Fill / Crop edges") to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            tr("تمديد الصورة", "Stretch image") to AspectRatioFrameLayout.RESIZE_MODE_FILL,
            tr("تثبيت العرض", "Fixed width") to AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
            tr("تثبيت الارتفاع", "Fixed height") to AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
        )
        modes.forEachIndexed { index, item -> popup.menu.add(0, index, index, item.first) }
        popup.setOnMenuItemClickListener { item ->
            playerView.resizeMode = modes[item.itemId].second
            true
        }
        popup.show()
    }

    private fun toggleFullscreen() {
        if (!::screenRoot.isInitialized || !::playerView.isInitialized) return
        isFullscreen = !isFullscreen
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            fullscreenHiddenViews.forEach { it.visibility = android.view.View.GONE }
            screenRoot.setPadding(0, 0, 0, 0)
            playerView.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
            fullscreenButton.text = "⤢"
            fullscreenButton.contentDescription = tr("الخروج من ملء الشاشة", "Exit fullscreen")
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            window.decorView.systemUiVisibility = 0
            val widthDp = resources.configuration.screenWidthDp.coerceAtLeast(320)
            val insetDp = if (widthDp >= 600) 12 else 4
            val adaptivePlayerHeight = ((widthDp - insetDp * 2) * 9 / 16).coerceIn(150, 280)
            screenRoot.setPadding(dp(insetDp), dp(4), dp(insetDp), dp(4))
            playerView.layoutParams = LinearLayout.LayoutParams(-1, dp(adaptivePlayerHeight))
            fullscreenHiddenViews.forEach { it.visibility = android.view.View.VISIBLE }
            fullscreenButton.text = "⛶"
            fullscreenButton.contentDescription = tr("تكبير الشاشة", "Enter fullscreen")
        }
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
                xtreamSourcesSummary.text = savedXtreamSources.joinToString("\n") { "• ${it.name}" }
                    .ifBlank { "لا توجد سيرفرات محفوظة؛ استخدم جلب السيرفرات." }
                if (savedXtreamSources.isNotEmpty()) {
                    currentXtreamIndex = 0
                    status.text = "تم تحديث قائمة سيرفرات Xtream. اضغط تبديل السيرفر لاختيار سيرفر يعمل."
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
            var connection: HttpURLConnection? = null
            try {
                val base = server.trimEnd('/')
                val user = URLEncoder.encode(username, "UTF-8")
                val pass = URLEncoder.encode(password, "UTF-8")
                val apiUrl = "$base/player_api.php?username=$user&password=$pass&action=get_live_streams"
                connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                }
                if (connection.responseCode !in 200..299) {
                    throw IllegalStateException("استجابة السيرفر: ${connection.responseCode}")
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
                if (parsed.isEmpty()) throw IllegalStateException("لم يُرجع السيرفر أي قنوات مباشرة.")
                showChannels(parsed, "Xtream Codes")
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر الاتصال: ${e.localizedMessage ?: "تحقق من بياناتك والسيرفر"}"
                }
            } finally {
                connection?.disconnect()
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
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(address).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "IPTVFinder/1.0")
                    setRequestProperty("Accept", "application/vnd.apple.mpegurl, audio/x-mpegurl, text/plain, */*")
                }
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    throw IllegalStateException("استجابة المصدر: HTTP $responseCode")
                }
                val parsed = mutableListOf<Channel>()
                connection.inputStream.bufferedReader().useLines { lines ->
                    var name = "قناة بدون اسم"
                    lines.forEach { raw ->
                        if (parsed.size >= 25000) return@forEach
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
                if (parsed.isEmpty()) {
                    throw IllegalStateException("لم يعثر التطبيق على قنوات؛ تأكد أن الرابط يعيد ملف M3U صالحاً.")
                }
                showChannels(parsed, "M3U")
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر تحميل القائمة: ${e.localizedMessage ?: "خطأ في الاتصال"}"
                }
            } finally {
                connection?.disconnect()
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