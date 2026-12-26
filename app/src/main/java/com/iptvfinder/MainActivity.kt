package com.iptvfinder

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class Channel(val name: String, val url: String)

class MainActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var playlistInput: EditText
    private lateinit var channelList: ListView
    private lateinit var status: TextView
    private val channels = mutableListOf<Channel>()
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        player = ExoPlayer.Builder(this).build().also {
            playerView.player = it
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 8)
            setBackgroundColor(Color.rgb(18, 22, 30))
        }
        val heading = TextView(this).apply {
            text = "IPTV Finder"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 14)
        }
        playlistInput = EditText(this).apply {
            hint = "رابط قائمة M3U المصرّح باستعمالها"
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(12, 8, 12, 8)
        }
        val loadButton = Button(this).apply {
            text = "تحميل القائمة"
            setOnClickListener { loadPlaylist(playlistInput.text.toString().trim()) }
        }
        status = TextView(this).apply {
            text = "أدخل رابط قائمة M3U تملك حق استخدامها."
            setTextColor(Color.LTGRAY)
            textSize = 13f
            setPadding(4, 8, 4, 8)
        }
        playerView = PlayerView(this).apply {
            useController = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(210)
            )
        }
        channelList = ListView(this).apply {
            setBackgroundColor(Color.rgb(28, 34, 44))
        }
        root.addView(heading)
        root.addView(playlistInput, LinearLayout.LayoutParams(-1, dp(52)))
        root.addView(loadButton)
        root.addView(status)
        root.addView(playerView)
        root.addView(channelList, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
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
                runOnUiThread {
                    channels.clear()
                    channels.addAll(parsed)
                    channelList.adapter = ArrayAdapter(
                        this, android.R.layout.simple_list_item_1,
                        channels.map { it.name }
                    )
                    status.text = "تم العثور على ${channels.size} قناة."
                    channelList.setOnItemClickListener { _, _, position, _ ->
                        playChannel(channels[position])
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "تعذر تحميل القائمة: ${e.localizedMessage ?: "خطأ في الاتصال"}"
                }
            }
        }
    }

    private fun playChannel(channel: Channel) {
        status.text = "تشغيل: ${channel.name}"
        player?.apply {
            setMediaItem(MediaItem.fromUri(channel.url))
            prepare()
            play()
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
