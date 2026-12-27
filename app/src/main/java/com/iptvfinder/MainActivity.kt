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

private val BUILT_IN_XTREAM_SOURCES = listOf(
    XtreamSource(
        "Nexonic — قنوات مجانية مفتوحة",
        "https://nexonic-iptv.shahrukhalid.workers.dev",
        "nexonic",
        "free"
    ),
    XtreamSource(
        "IPTV Nexus — قنوات مجانية مفتوحة",
        "https://iptv-nexus-xtream.bulutworks.workers.dev",
        "country",
        "free"
    )
)

class MainActivity : Activity() {
    companion object {
        private const val PUBLIC_PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.m3u"
        private val PUBLIC_SOURCES = listOf(
            "كل القنوات — iptv-org" to "https://iptv-org.github.io/iptv/index.m3u",
            "Free-TV — قنوات مجانية رسمية" to "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
            "قنوات المغرب" to "https://iptv-org.github.io/iptv/countries/ma.m3u",
            "المغرب العربي" to "https://iptv-org.github.io/iptv/regions/maghreb.m3u",
            "العالم العربي" to "https://iptv-org.github.io/iptv/regions/arab.m3u",
            "قنوات الأخبار" to "https://iptv-org.github.io/iptv/categories/news.m3u",
            "قنوات الرياضة" to "https://iptv-org.github.io/iptv/categories/sports.m3u"
        )
        private const val DEFAULT_XTREAM_SERVER = "https://nexonic-iptv.shahrukhalid.workers.dev"
        private const val DEFAULT_XTREAM_USERNAME = "nexonic"
        private const val DEFAULT_XTREAM_PASSWORD = "free"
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
    private var currentSourceIndex = 0
    private val savedXtreamSources = mutableListOf<XtreamSource>()
    private val xtreamSourceUrls = mutableListOf<String>()
    private var currentXtreamIndex = -1
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadSavedXtreamSources()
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
        // Load the publicly documented Nexonic Xtream source automatically on launch.
        serverInput.setText(DEFAULT_XTREAM_SERVER)
        usernameInput.setText(DEFAULT_XTREAM_USERNAME)
        passwordInput.setText(DEFAULT_XTREAM_PASSWORD)
        playlistInput.setText(PUBLIC_SOURCES[currentSourceIndex].second)
        loadNextWorkingXtreamSource(0)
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 8)
            setBackgroundColor(Color.rgb(18, 22, 30))
        }
        val heading = TextView(this).apply {
            text = "IPTV Finder"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
        }
        serverInput = field("رابط السيرفر، مثال: https://example.com")
        usernameInput = field("اسم المستخدم")
        passwordInput = field("كلمة المرور", secret = true)
        playlistInput = field("أو رابط قائمة M3U المصرّح بها")
        serverCheckStatus = TextView(this).apply {
            text = "لم يتم فحص السيرفر بعد"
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
            text = "تحديث القنوات المفتوحة"
            setOnClickListener { loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL }) }
        }
        val githubDiscoverButton = Button(this).apply {
            text = "🌐 اكتشاف قوائم GitHub"
            setOnClickListener { discoverGitHubPlaylists() }
        }
        val switchSourceButton = Button(this).apply {
            text = "🔄 تبديل المصدر"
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
            text = "مصدران Xtream عامّان للقنوات المجانية مدمجان؛ يمكنك التبديل بينهما أو إضافة مصادر أخرى."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(4, 4, 4, 6)
        }
        playerView = PlayerView(this).apply {
            useController = true
            layoutParams = LinearLayout.LayoutParams(-1, dp(185))
        }
        channelList = ListView(this).apply {
            setBackgroundColor(Color.rgb(28, 34, 44))
        }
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
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val searchButton = Button(this).apply {
            text = "🔍 بحث"
            contentDescription = "البحث عن قناة"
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
        root.addView(heading)
        root.addView(serverRow)
        root.addView(serverCheckStatus)
        root.addView(usernameInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(passwordInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(xtreamButton)
        root.addView(xtreamSourceRow)
        root.addView(fetchSourceRow)
        root.addView(playlistInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(sourceRow)
        root.addView(githubDiscoverButton, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(status)
        root.addView(playerView)
        root.addView(searchRow)
        root.addView(channelList, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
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
        // Public Xtream gateways intentionally provided for free-to-air channels.
        savedXtreamSources.addAll(BUILT_IN_XTREAM_SOURCES)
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
        } catch (_: Exception) { /* Keep the built-in public sources available. */ }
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
    private fun discoverGitHubPlaylists() {
        status.text = "جارٍ البحث في مستودعات GitHub العامة عن قوائم مجانية..."
        executor.execute {
            try {
                fun getText(address: String): String {
                    val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 15000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "IPTVFinder/1.0")
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    }
                    try {
                        val code = connection.responseCode
                        if (code !in 200..299) {
                            if (code == 403 || code == 429) {
                                throw IllegalStateException("بلغ البحث حد الطلبات المسموح به من GitHub؛ حاول لاحقاً.")
                            }
                            throw IllegalStateException("GitHub HTTP $code")
                        }
                        return connection.inputStream.bufferedReader().use { it.readText() }
                    } finally {
                        connection.disconnect()
                    }
                }

                val searchUrl = "https://api.github.com/search/repositories?q=" +
                    URLEncoder.encode("iptv m3u free-to-air", "UTF-8") +
                    "&sort=updated&order=desc&per_page=30"
                val repositories = org.json.JSONObject(getText(searchUrl)).optJSONArray("items")
                    ?: JSONArray()
                val playlistUrls = linkedSetOf<String>()
                val maxRepositories = minOf(repositories.length(), 12)
                for (i in 0 until maxRepositories) {
                    val repo = repositories.optJSONObject(i) ?: continue
                    val fullName = repo.optString("full_name")
                    val branch = repo.optString("default_branch", "main")
                    if (fullName.isBlank() || branch.isBlank()) continue

                    val treeUrl = "https://api.github.com/repos/" + fullName +
                        "/git/trees/" + URLEncoder.encode(branch, "UTF-8") + "?recursive=1"
                    val tree = org.json.JSONObject(getText(treeUrl)).optJSONArray("tree")
                        ?: continue
                    for (j in 0 until tree.length()) {
                        val item = tree.optJSONObject(j) ?: continue
                        if (item.optString("type") != "blob") continue
                        val path = item.optString("path")
                        val lower = path.lowercase()
                        if (!(lower.endsWith(".m3u") || lower.endsWith(".m3u8"))) continue
                        if (listOf("test", "mock", "sample", "adult", "xxx", "premium",
                                "private", "password", "credential", "account").any { lower.contains(it) }) continue
                        val encodedPath = path.split("/").joinToString("/") { android.net.Uri.encode(it) }
                        playlistUrls.add("https://raw.githubusercontent.com/$fullName/$branch/$encodedPath")
                        if (playlistUrls.size >= 20) break
                    }
                    if (playlistUrls.size >= 20) break
                }

                if (playlistUrls.isEmpty()) {
                    throw IllegalStateException("لم يُعثر على ملفات M3U مطابقة في نتائج البحث الحالية.")
                }

                val combined = mutableListOf<Channel>()
                var failedLists = 0
                for (address in playlistUrls) {
                    try {
                        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000
                            readTimeout = 15000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "IPTVFinder/1.0")
                        }
                        val body = try {
                            if (connection.responseCode !in 200..299) throw IllegalStateException("Playlist unavailable")
                            connection.inputStream.bufferedReader().use { it.readText() }
                        } finally {
                            connection.disconnect()
                        }
                        var name = "قناة بدون اسم"
                        body.lineSequence().forEach { raw ->
                            val line = raw.trim()
                            if (line.startsWith("#EXTINF", true)) {
                                name = line.substringAfterLast(",", "قناة بدون اسم").trim()
                                    .ifBlank { "قناة بدون اسم" }
                            } else if (line.startsWith("http://") || line.startsWith("https://")) {
                                combined.add(Channel(name, line))
                                name = "قناة بدون اسم"
                            }
                        }
                    } catch (_: Exception) {
                        failedLists++
                    }
                }

                val unique = combined.distinctBy { it.url }
                runOnUiThread {
                    if (unique.isEmpty()) {
                        status.text = "عُثر على \${playlistUrls.size} قائمة لكن تعذر استخراج قنوات صالحة."
                    } else {
                        showChannels(unique, "GitHub (\${playlistUrls.size} قوائم، تعذر \${failedLists})")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر اكتشاف قوائم GitHub: \${e.localizedMessage ?: "خطأ اتصال"}"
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
                this, android.R.layout.simple_list_item_1, visibleChannels.map { it.name }
            )
            channelList.adapter = channelAdapter
            status.text = "مصدر $source: تم العثور على ${channels.size} قناة."
            channelList.setOnItemClickListener { _, _, position, _ ->
                if (position in visibleChannels.indices) playChannel(visibleChannels[position])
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
            channelAdapter.addAll(visibleChannels.map { it.name })
            channelAdapter.notifyDataSetChanged()
        }
        status.text = if (normalized.isBlank()) {
            "عدد القنوات: ${channels.size}"
        } else {
            "نتائج البحث: ${visibleChannels.size} من ${channels.size}"
        }
    }

    private fun playChannel(channel: Channel) {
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
