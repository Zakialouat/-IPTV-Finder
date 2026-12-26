package com.iptvfinder

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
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

data class Channel(val name: String, val url: String)
data class XtreamSource(val name: String, val server: String, val username: String, val password: String)

class MainActivity : Activity() {
    companion object {
        private const val PUBLIC_PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.m3u"
        private val PUBLIC_SOURCES = listOf(
            "كل القنوات" to "https://iptv-org.github.io/iptv/index.m3u",
            "قنوات المغرب" to "https://iptv-org.github.io/iptv/countries/ma.m3u",
            "قنوات الأخبار" to "https://iptv-org.github.io/iptv/categories/news.m3u",
            "قنوات الرياضة" to "https://iptv-org.github.io/iptv/categories/sports.m3u"
        )
        private const val DEFAULT_XTREAM_SERVER = "https://nexonic-iptv.shahrukhalid.workers.dev"
        private const val DEFAULT_XTREAM_USERNAME = "nexonic"
        private const val DEFAULT_XTREAM_PASSWORD = "free"
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var playlistInput: EditText
    private lateinit var serverInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var channelList: ListView
    private lateinit var status: TextView
    private lateinit var serverCheckStatus: TextView
    private val channels = mutableListOf<Channel>()
    private var currentSourceIndex = 0
    private val savedXtreamSources = mutableListOf<XtreamSource>()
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
                        status.text = "تعذر تشغيل هذه القناة: ${error.errorCodeName}. جرّب قناة أخرى أو تحقق من رابط البث."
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
        loadXtream(DEFAULT_XTREAM_SERVER, DEFAULT_XTREAM_USERNAME, DEFAULT_XTREAM_PASSWORD)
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
            text = "🔄 سيرفر محفوظ"
            setOnClickListener { switchNextXtreamSource() }
        }
        val xtreamSourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(saveXtreamButton, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(switchXtreamButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        val m3uButton = Button(this).apply {
            text = "تحديث القنوات المفتوحة"
            setOnClickListener { loadPlaylist(playlistInput.text.toString().trim().ifBlank { PUBLIC_PLAYLIST_URL }) }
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
            text = "يتم تحميل القنوات المجانية تلقائياً من Nexonic؛ ويمكنك استعمال مصادر تملك حق الوصول إليها."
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
        root.addView(heading)
        root.addView(serverRow)
        root.addView(serverCheckStatus)
        root.addView(usernameInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(passwordInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(xtreamButton)
        root.addView(xtreamSourceRow)
        root.addView(playlistInput, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(sourceRow)
        root.addView(status)
        root.addView(playerView)
        root.addView(channelList, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }


    private fun loadSavedXtreamSources() {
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
                if (source.server.isNotBlank() && source.username.isNotBlank()) {
                    savedXtreamSources.add(source)
                }
            }
        } catch (_: Exception) { savedXtreamSources.clear() }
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
            status.text = "لا توجد سيرفرات محفوظة. أدخل بيانات سيرفر تملك حق استخدامه ثم اضغط حفظ السيرفر."
            return
        }
        currentXtreamIndex = (currentXtreamIndex + 1) % savedXtreamSources.size
        val source = savedXtreamSources[currentXtreamIndex]
        serverInput.setText(source.server)
        usernameInput.setText(source.username)
        passwordInput.setText(source.password)
        serverCheckStatus.text = "تم اختيار ${source.name} — افحصه قبل التشغيل."
        serverCheckStatus.setTextColor(Color.YELLOW)
        status.text = "السيرفر المحفوظ ${currentXtreamIndex + 1} من ${savedXtreamSources.size}"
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
                        parsed.add(Channel(name, "$base/live/$user/$pass/$id.ts"))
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
            channelList.adapter = ArrayAdapter(
                this, android.R.layout.simple_list_item_1, channels.map { it.name }
            )
            status.text = "مصدر $source: تم العثور على ${channels.size} قناة."
            channelList.setOnItemClickListener { _, _, position, _ ->
                playChannel(channels[position])
            }
        }
    }

    private fun playChannel(channel: Channel) {
        status.text = "جارٍ تشغيل: ${channel.name}"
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
