package com.extv.player

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.ParsingLoadable
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.InputStream
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.extv.player.data.ChannelRepository
import com.extv.player.model.Channel
import com.extv.player.security.AppShield
import com.extv.player.ui.QuickChannelAdapter

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CHANNEL_ID = "extra_channel_id"
        const val EXTRA_CATEGORY = "extra_category"
        private const val OSD_TIMEOUT_MS = 4000L
        private const val DEFAULT_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
    }

    private lateinit var repo: ChannelRepository
    private lateinit var playerView: PlayerView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorOverlay: View
    private lateinit var tvError: TextView
    private lateinit var osdBar: View
    private lateinit var tvOsdNumber: TextView
    private lateinit var tvOsdName: TextView
    private lateinit var tvOsdCategory: TextView
    private lateinit var channelSidebar: View
    private lateinit var rvQuickChannels: RecyclerView

    private var player: ExoPlayer? = null
    private var channels: List<Channel> = emptyList()
    private var currentIndex: Int = 0
    private var retryCount: Int = 0

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { osdBar.visibility = View.GONE }
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed && channels.isNotEmpty()) {
                repo.sendHeartbeat(channels[currentIndex].name)
                handler.postDelayed(this, 30_000L)
            }
        }
    }
    private val retryRunnable = Runnable {
        if (!isFinishing && !isDestroyed && channels.isNotEmpty()) {
            playChannelAt(currentIndex, resetRetries = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppShield.verifyOrExit(this)) return
        setContentView(R.layout.activity_player)

        repo = ChannelRepository(this)
        bindViews()
        loadChannels()
        setupSidebar()
        initPlayer()

        if (channels.isNotEmpty()) {
            playChannelAt(currentIndex)
        } else {
            finish()
        }
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)
        progressBar = findViewById(R.id.progressBar)
        errorOverlay = findViewById(R.id.errorOverlay)
        tvError = findViewById(R.id.tvError)
        osdBar = findViewById(R.id.osdBar)
        tvOsdNumber = findViewById(R.id.tvOsdNumber)
        tvOsdName = findViewById(R.id.tvOsdName)
        tvOsdCategory = findViewById(R.id.tvOsdCategory)
        channelSidebar = findViewById(R.id.channelSidebar)
        rvQuickChannels = findViewById(R.id.rvQuickChannels)
    }

    private fun loadChannels() {
        val all = repo.getAll()
        val category = intent.getStringExtra(EXTRA_CATEGORY) ?: "Semua"
        val filtered = when (category) {
            "Semua" -> all
            "★ Favorit" -> all.filter { it.isFavorite }
            else -> all.filter { it.category.equals(category, ignoreCase = true) }
        }
        channels = filtered.ifEmpty { all }

        val targetId = intent.getStringExtra(EXTRA_CHANNEL_ID) ?: repo.getLastChannelId()
        val idx = channels.indexOfFirst { it.id == targetId }
        currentIndex = if (idx >= 0) idx else 0
    }

    private fun setupSidebar() {
        val adapter = QuickChannelAdapter { index ->
            closeSidebar()
            playChannelAt(index)
        }
        rvQuickChannels.layoutManager = LinearLayoutManager(this)
        rvQuickChannels.adapter = adapter
        adapter.submitList(channels)
    }

    @OptIn(UnstableApi::class)
    private fun initPlayer() {
        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setMaxVideoSize(1920, 1080)
                .build()
        }

        val bandwidthMeter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(this)
            .setInitialBitrateEstimate(1_000_000L)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4_000, 20_000, 1_000, 2_000)
            .build()

        player = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(bandwidthMeter)
            .setLoadControl(loadControl)
            .build().also { exo ->
                playerView.player = exo
                exo.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                progressBar.visibility = View.VISIBLE
                                errorOverlay.visibility = View.GONE
                            }
                            Player.STATE_READY -> {
                                retryCount = 0
                                progressBar.visibility = View.GONE
                                errorOverlay.visibility = View.GONE
                            }
                            Player.STATE_ENDED -> {
                                progressBar.visibility = View.GONE
                            }
                            Player.STATE_IDLE -> Unit
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                            progressBar.visibility = View.VISIBLE
                            errorOverlay.visibility = View.GONE
                            exo.seekToDefaultPosition()
                            exo.prepare()
                            exo.playWhenReady = true
                            return
                        }
                        if (retryCount < 3) {
                            retryCount++
                            progressBar.visibility = View.VISIBLE
                            errorOverlay.visibility = View.GONE
                            handler.removeCallbacks(retryRunnable)
                            handler.postDelayed(retryRunnable, 2000L)
                            return
                        }
                        progressBar.visibility = View.GONE
                        errorOverlay.visibility = View.VISIBLE
                        tvError.text = "Gagal memutar saluran:\n${error.localizedMessage ?: error.errorCodeName}"
                    }
                })
            }
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaSource(channel: Channel): MediaSource {
        val headers = HashMap<String, String>()
        if (channel.referer.isNotBlank()) {
            headers["Referer"] = channel.referer
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(channel.userAgent.ifBlank { DEFAULT_UA })
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        if (headers.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(headers)
        }

        val mediaItem = MediaItem.fromUri(channel.streamUrl)
        val isDash = channel.streamUrl.contains(".mpd", ignoreCase = true)

        if (isDash) {
            val dashFactory = DashMediaSource.Factory(httpFactory)
            if (channel.clearKey.contains(":")) {
                val drmManager = buildClearKeyDrmManager(channel.clearKey)
                if (drmManager != null) {
                    dashFactory.setDrmSessionManagerProvider { drmManager }
                }
                val kidUuid = formatKidUuid(channel.clearKey.substringBefore(":").trim())
                if (kidUuid != null) {
                    dashFactory.setManifestParser(createClearKeyManifestParser(kidUuid))
                }
            }
            return dashFactory.createMediaSource(mediaItem)
        }

        if (channel.streamUrl.contains(".m3u8", ignoreCase = true)) {
            return HlsMediaSource.Factory(httpFactory).createMediaSource(mediaItem)
        }

        return DefaultMediaSourceFactory(this)
            .setDataSourceFactory(httpFactory)
            .createMediaSource(mediaItem)
    }

    private fun formatKidUuid(kidHex: String): String? {
        val clean = kidHex.replace("-", "").trim()
        if (clean.length != 32) return null
        return "${clean.substring(0, 8)}-${clean.substring(8, 12)}-${clean.substring(12, 16)}-${clean.substring(16, 20)}-${clean.substring(20, 32)}"
    }

    @OptIn(UnstableApi::class)
    private fun createClearKeyManifestParser(kidUuid: String): ParsingLoadable.Parser<DashManifest> {
        val delegate = DashManifestParser()
        return ParsingLoadable.Parser { uri: Uri, inputStream: InputStream ->
            var xml = inputStream.bufferedReader(Charsets.UTF_8).readText()
            if (xml.contains("urn:mpeg:dash:mp4protection:2011") && !xml.contains("default_KID")) {
                if (!xml.contains("xmlns:cenc=")) {
                    xml = xml.replace("<MPD ", "<MPD xmlns:cenc=\"urn:mpeg:cenc:2013\" ")
                }
                xml = xml.replace(
                    "schemeIdUri=\"urn:mpeg:dash:mp4protection:2011\"",
                    "schemeIdUri=\"urn:mpeg:dash:mp4protection:2011\" cenc:default_KID=\"$kidUuid\""
                )
            }
            delegate.parse(uri, ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildClearKeyDrmManager(clearKeyPair: String): DefaultDrmSessionManager? {
        return try {
            val parts = clearKeyPair.trim().split(":")
            if (parts.size != 2) return null
            val kidB64 = hexToBase64Url(parts[0].trim())
            val keyB64 = hexToBase64Url(parts[1].trim())
            val json = """{"keys":[{"kty":"oct","k":"$keyB64","kid":"$kidB64"}],"type":"temporary"}"""
            val callback = LocalMediaDrmCallback(json.toByteArray(Charsets.UTF_8))
            DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(callback)
        } catch (_: Exception) {
            null
        }
    }

    private fun hexToBase64Url(hex: String): String {
        val clean = hex.replace("-", "")
        val bytes = ByteArray(clean.length / 2)
        for (i in bytes.indices) {
            bytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
    }

    private fun playChannelAt(index: Int, resetRetries: Boolean = true) {
        if (channels.isEmpty()) return
        if (resetRetries) {
            retryCount = 0
        }
        handler.removeCallbacks(retryRunnable)
        currentIndex = ((index % channels.size) + channels.size) % channels.size
        val channel = channels[currentIndex]
        repo.setLastChannelId(channel.id)

        errorOverlay.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        showOsd(channel)
        handler.removeCallbacks(heartbeatRunnable)
        repo.sendHeartbeat(channel.name)
        handler.postDelayed(heartbeatRunnable, 30_000L)

        player?.apply {
            stop()
            setMediaSource(buildMediaSource(channel))
            prepare()
            playWhenReady = true
        }
    }

    private fun showOsd(channel: Channel) {
        tvOsdNumber.text = String.format("%02d", channel.number)
        tvOsdName.text = channel.name
        tvOsdCategory.text = channel.category
        osdBar.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsdRunnable)
        handler.postDelayed(hideOsdRunnable, OSD_TIMEOUT_MS)
    }

    private fun openSidebar() {
        channelSidebar.visibility = View.VISIBLE
        rvQuickChannels.scrollToPosition(currentIndex)
        rvQuickChannels.post {
            rvQuickChannels.findViewHolderForAdapterPosition(currentIndex)?.itemView?.requestFocus()
                ?: rvQuickChannels.requestFocus()
        }
    }

    private fun closeSidebar() {
        channelSidebar.visibility = View.GONE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (channelSidebar.visibility == View.VISIBLE) {
                if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    closeSidebar()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    playChannelAt(currentIndex + 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    playChannelAt(currentIndex - 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT -> {
                    openSidebar()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_INFO -> {
                    if (channels.isNotEmpty()) showOsd(channels[currentIndex])
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(hideOsdRunnable)
        handler.removeCallbacks(retryRunnable)
        player?.release()
        player = null
    }
}
