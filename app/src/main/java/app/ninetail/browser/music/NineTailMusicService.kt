/*
 * 9tail online music playback service.
 *
 * Playback resolver adapted from Velune by Nikhil Vishwakarma:
 * https://github.com/nikhilvishwakarma00/Velune
 * Upstream project is licensed under GPL-3.0. Preserve attribution and this
 * notice in redistributions. This file contains 9tail-specific adaptations.
 *
 * Online streaming only. No offline downloads or audio export.
 */
package app.ninetail.browser.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.net.ConnectivityManager
import com.nikhil.yt.constants.AudioQuality
import com.nikhil.yt.constants.PlayerStreamClient
import com.nikhil.yt.innertube.YouTube
import com.nikhil.yt.innertube.models.YouTubeLocale
import com.nikhil.yt.utils.StreamClientUtils
import com.nikhil.yt.utils.YTPlayerUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as OkRequest
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import java.net.Proxy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import app.ninetail.browser.BrowserActivity
import app.ninetail.browser.R

class NineTailMusicService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val resolver = Executors.newSingleThreadExecutor()
    private val streamClientByUrl = ConcurrentHashMap<String, StreamClient>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val streamHttp by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.toString()
                val resolvedClient = streamClientByUrl[url]
                val rawClient = resolvedClient?.name ?: request.url.queryParameter("c").orEmpty()
                val client = rawClient.takeIf { it in setOf("ANDROID_VR", "ANDROID", "ANDROID_MUSIC", "IOS", "IOS_MUSIC", "WEB", "WEB_REMIX", "MWEB", "TVHTML5") } ?: "ANDROID_VR"
                val userAgent = resolvedClient?.userAgent ?: runCatching { StreamClientUtils.resolveUserAgent(client) }.getOrDefault(ANDROID_VR_UA)
                val builder = request.newBuilder()
                builder.header("User-Agent", userAgent)
                builder.header("Accept", "*/*")
                val originReferer = StreamClientUtils.resolveOriginReferer(client)
                originReferer.origin?.let { builder.header("Origin", it) }
                originReferer.referer?.let { builder.header("Referer", it) }
                chain.proceed(builder.build())
            }.build()
    }
    private val queue = mutableListOf<JSONObject>()
    private val playedIndices = mutableListOf<Int>()
    private var queueIndex = 0
    private var shuffleEnabled = false
    // 0 = off, 1 = repeat queue, 2 = repeat current track.
    private var repeatMode = 0
    @Volatile private var requestToken = 0

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "9tail music playback",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Playback controls and current track information"
                    setShowBadge(false)
                }
            )
        }

        val sourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(OkHttpDataSource.Factory(streamHttp))
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sourceFactory)
            .build().apply {
                setHandleAudioBecomingNoisy(true)
                repeatMode = Player.REPEAT_MODE_OFF
            }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, BrowserActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()

        // Port the notification-provider setup used by Velune. Media3 keeps
        // the notification synchronized with MediaSession/Player metadata
        // and exposes the standard lock-screen, shade and Bluetooth controls.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(
                this,
                { NOTIFICATION_ID },
                CHANNEL_ID,
                R.string.music_player
            ).apply {
                setSmallIcon(R.drawable.ic_music_notification)
            }
        )
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e(TAG, "Media3 playback failed: ${error.errorCodeName}", error)
                mainHandler.post {
                    publishPlaybackState(error = error.errorCodeName)
                    Toast.makeText(
                        this@NineTailMusicService,
                        "Audio stream failed: ${error.errorCodeName}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishPlaybackState()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                publishPlaybackState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                Log.i(TAG, "Media3 playback state=$playbackState isPlaying=${player.isPlaying}")
                publishPlaybackState()
                if (playbackState == Player.STATE_ENDED) {
                    moveToNext()
                }
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> {
                val parsed = runCatching {
                    JSONArray(intent.getStringExtra(EXTRA_QUEUE) ?: "[]")
                }.getOrDefault(JSONArray())
                synchronized(queue) {
                    queue.clear()
                    for (i in 0 until parsed.length()) parsed.optJSONObject(i)?.let(queue::add)
                    queueIndex = intent.getIntExtra(EXTRA_INDEX, 0)
                        .coerceIn(0, (queue.size - 1).coerceAtLeast(0))
                    playedIndices.clear()
                    playedIndices.add(queueIndex)
                    shuffleEnabled = false
                }
                persistQueue()
                if (synchronized(queue) { queue.isEmpty() }) showPlaybackError("No playable songs were found in this queue.")
                else playCurrent()
            }
            ACTION_NEXT -> moveToNext()
            ACTION_PREVIOUS -> moveToPrevious()
            ACTION_SHUFFLE -> {
                synchronized(queue) { shuffleEnabled = !shuffleEnabled }
                publishPlaybackState()
            }
            ACTION_REPEAT -> {
                synchronized(queue) { repeatMode = (repeatMode + 1) % 3 }
                publishPlaybackState()
            }
            ACTION_TOGGLE -> if (::player.isInitialized) {
                if (player.currentMediaItem == null) {
                    restoreQueueIfNeeded()
                    if (synchronized(queue) { queue.isNotEmpty() }) playCurrent()
                    else showPlaybackError("Choose a song before pressing play.")
                } else if (player.isPlaying) player.pause() else player.play()
            }
            ACTION_STOP -> {
                if (::player.isInitialized) player.stop()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun moveToNext() {
        val next = synchronized(queue) {
            when {
                queue.isEmpty() -> null
                repeatMode == 2 -> queueIndex
                shuffleEnabled && queue.size > 1 -> queue.indices.filter { it != queueIndex }.random()
                queueIndex + 1 < queue.size -> queueIndex + 1
                repeatMode == 1 -> 0
                else -> null
            }
        } ?: return
        synchronized(queue) {
            queueIndex = next
            playedIndices.add(next)
            if (playedIndices.size > 100) playedIndices.removeAt(0)
        }
        persistQueue()
        playCurrent()
    }

    private fun moveToPrevious() {
        val previous = synchronized(queue) {
            if (playedIndices.size > 1) {
                playedIndices.removeAt(playedIndices.lastIndex)
                playedIndices.last()
            } else if (queueIndex > 0) {
                queueIndex - 1
            } else null
        } ?: return
        synchronized(queue) { queueIndex = previous }
        persistQueue()
        playCurrent()
    }

    private fun playCurrent() {
        val item = synchronized(queue) {
            queue.getOrNull(queueIndex)?.let { JSONObject(it.toString()) }
        } ?: return
        val videoId = item.optString("id")
        if (videoId.isBlank()) {
            showPlaybackError("This result has no playable video ID", item)
            return
        }

        val token = ++requestToken
        player.pause()
        publishPlaybackState(pending = true, item = item)
        resolver.execute {
            try {
                val resolved = resolveAudio(videoId)
                val metadata = MediaMetadata.Builder()
                    .setTitle(item.optString("title", "Unknown track"))
                    .setArtist(item.optString("artist", ""))
                    .setArtworkUri(
                        item.optString("thumbnail")
                            .takeIf { it.startsWith("https://") }?.let(Uri::parse)
                    )
                    .build()

                mainHandler.post {
                    if (token != requestToken) return@post
                    val media = MediaItem.Builder()
                        .setMediaId(videoId)
                        .setUri(resolved.url)
                        .setMediaMetadata(metadata)
                        .build()
                    player.setMediaItem(media)
                    player.prepare()
                    player.playWhenReady = true
                    player.play()
                    publishPlaybackState(item = item)
                    Log.i(TAG, "Prepared $videoId via ${resolved.clientName}, itag=${resolved.itag}")
                }
            } catch (failure: Exception) {
                Log.e(TAG, "All playback clients failed for $videoId", failure)
                mainHandler.post {
                    if (token == requestToken) {
                        if (::player.isInitialized) {
                            player.pause()
                            player.clearMediaItems()
                        }
                        showPlaybackError(failure.message ?: "No supported audio stream was returned", item)
                    }
                }
            }
        }
    }

    private fun showPlaybackError(message: String, item: JSONObject? = null) {
        publishPlaybackState(error = message, item = item)
        Toast.makeText(this, "Couldn't play this track: $message", Toast.LENGTH_LONG).show()
    }

    private fun persistQueue() {
        val snapshot = synchronized(queue) {
            val copy = JSONArray()
            queue.forEach { copy.put(JSONObject(it.toString())) }
            copy to queueIndex
        }
        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit()
            .putString(EXTRA_QUEUE, snapshot.first.toString())
            .putInt(EXTRA_INDEX, snapshot.second)
            .apply()
    }

    private fun restoreQueueIfNeeded() {
        if (synchronized(queue) { queue.isNotEmpty() }) return
        val prefs = getSharedPreferences(STATE_PREFS, MODE_PRIVATE)
        val saved = runCatching { JSONArray(prefs.getString(EXTRA_QUEUE, "[]") ?: "[]") }
            .getOrDefault(JSONArray())
        synchronized(queue) {
            if (queue.isEmpty()) {
                for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { queue.add(JSONObject(it.toString())) }
                queueIndex = prefs.getInt(EXTRA_INDEX, 0).coerceIn(0, (queue.size - 1).coerceAtLeast(0))
                playedIndices.clear()
                if (queue.isNotEmpty()) playedIndices.add(queueIndex)
            }
        }
    }

    private fun publishPlaybackState(error: String? = null, pending: Boolean = false, item: JSONObject? = null) {
        if (!::player.isInitialized) return
        val metadata = player.currentMediaItem?.mediaMetadata
        val title = item?.optString("title")?.takeIf { !it.isNullOrBlank() }
            ?: metadata?.title?.toString().orEmpty()
        val artist = item?.optString("artist")?.takeIf { !it.isNullOrBlank() }
            ?: metadata?.artist?.toString().orEmpty()
        val artwork = item?.optString("thumbnail")?.takeIf { it.startsWith("http") }
            ?: metadata?.artworkUri?.toString().orEmpty()
        val id = item?.optString("id")?.takeIf { !it.isNullOrBlank() }
            ?: player.currentMediaItem?.mediaId.orEmpty()
        val buffering = pending || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit()
            .putString(EXTRA_TRACK_ID, id)
            .putString(EXTRA_TITLE, title)
            .putString(EXTRA_ARTIST, artist)
            .putString(EXTRA_ARTWORK, artwork)
            .putBoolean(EXTRA_IS_PLAYING, player.isPlaying)
            .putBoolean(EXTRA_PENDING, buffering)
            .putString(EXTRA_ERROR, error.orEmpty())
            .apply()
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName).apply {
            putExtra(EXTRA_TRACK_ID, id)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_ARTIST, artist)
            putExtra(EXTRA_ARTWORK, artwork)
            putExtra(EXTRA_IS_PLAYING, player.isPlaying)
            putExtra(EXTRA_PENDING, buffering)
            putExtra(EXTRA_ERROR, error.orEmpty())
        })
    }

    private data class ResolvedStream(
        val url: String,
        val clientName: String,
        val itag: Int
    )

    private data class StreamClient(
        val name: String,
        val version: String,
        val id: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: String? = null,
        val signatureTimestamp: Boolean = false,
        val embedded: Boolean = false,
        val loginRequired: Boolean = false
    )

    /*
     * Velune's YTPlayerUtils keeps WEB_REMIX as the metadata client, then
     * searches a broad, ordered fallback set for a playable audio stream.
     * A player response from one client is not assumed to be playable merely
     * because it contains streamingData.
     */
    /**
     * Playback is resolved by the pinned upstream Velune implementation.
     * This replaces 9tail's hand-built InnerTube request, client list,
     * token generation and signature/URL deciphering path.
     */
    private fun resolveAudio(videoId: String): ResolvedStream {
        val deviceLocale = java.util.Locale.getDefault()
        YouTube.locale = YouTubeLocale(
            gl = deviceLocale.country.ifBlank { "US" },
            hl = deviceLocale.language.ifBlank { "en" }
        )
        YouTube.authState = YouTube.authState.copy(
            visitorData = MusicVisitorData.value,
            webClientPoTokenEnabled = true
        )

        val connectivity = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val playback = runBlocking(Dispatchers.IO) {
            YTPlayerUtils.playerResponseForPlayback(
                videoId = videoId,
                audioQuality = AudioQuality.AUTO,
                connectivityManager = connectivity,
                preferredStreamClient = PlayerStreamClient.ANDROID_VR
            ).getOrThrow()
        }

        val rawClient = Uri.parse(playback.streamUrl).getQueryParameter("c").orEmpty()
        val clientName = rawClient.takeIf { it in setOf("ANDROID_VR", "ANDROID", "ANDROID_MUSIC", "IOS", "IOS_MUSIC", "WEB", "WEB_REMIX", "MWEB", "TVHTML5") } ?: "ANDROID_VR"
        val resolvedUserAgent = runCatching { StreamClientUtils.resolveUserAgent(clientName) }.getOrDefault(ANDROID_VR_UA)
        streamClientByUrl[playback.streamUrl] = StreamClient(
            name = clientName,
            version = "1.37",
            id = "28",
            userAgent = resolvedUserAgent,
            osName = "Android",
            osVersion = "12",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32"
        )
        Log.i(
            TAG,
            "Velune resolved video=${videoId} client=${clientName} itag=${playback.format.itag} " +
                "mime=${playback.format.mimeType} bitrate=${playback.format.bitrate}"
        )
        return ResolvedStream(
            url = playback.streamUrl,
            clientName = clientName,
            itag = playback.format.itag
        )
    }

    private fun requestPlayer(
        videoId: String,
        client: StreamClient,
        signatureTimestamp: Int?,
        poToken: String?
    ): JSONObject {
        val visitorData = MusicVisitorData.value
        // Velune builds locale from the Android device locale rather than
        // hard-coding en/IN. Keep the player context identical to its
        // YouTubeClient.toContext(locale, visitorData, dataSyncId).
        val locale = java.util.Locale.getDefault()
        val clientContext = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
            .put("hl", locale.toLanguageTag())
            .put("gl", locale.country.ifBlank { "US" })
        if (!visitorData.isNullOrBlank()) {
            clientContext.put("visitorData", visitorData)
        }

        client.osName?.let { clientContext.put("osName", it) }
        client.osVersion?.let { clientContext.put("osVersion", it) }
        client.deviceMake?.let { clientContext.put("deviceMake", it) }
        client.deviceModel?.let { clientContext.put("deviceModel", it) }
        client.androidSdkVersion?.let { clientContext.put("androidSdkVersion", it) }

        val context = JSONObject()
            .put("client", clientContext)
            .put("request", JSONObject()
                .put("internalExperimentFlags", JSONArray())
                .put("useSsl", true))
            .put("user", JSONObject().put("lockedSafetyMode", false))

        if (client.embedded) {
            context.put("thirdParty", JSONObject()
                .put("embedUrl", "https://www.youtube.com/watch?v=$videoId"))
        }

        val body = JSONObject()
            .put("context", context)
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)

        // Velune sends a service-integrity content token for clients that
        // require it; omitting this field can produce URLs that immediately
        // fail media validation even though player API returned formats.
        if (!poToken.isNullOrBlank()) {
            body.put("serviceIntegrityDimensions", JSONObject().put("poToken", poToken))
        }

        if (client.signatureTimestamp && signatureTimestamp != null) {
            body.put("playbackContext", JSONObject().put(
                "contentPlaybackContext",
                JSONObject().put("signatureTimestamp", signatureTimestamp)
            ))
        }

        val request = OkRequest.Builder()
            .url("$MUSIC_ORIGIN/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("Content-Type", "application/json")
            .header("X-Goog-Api-Format-Version", "1")
            .header("X-YouTube-Client-Name", client.id)
            .header("X-YouTube-Client-Version", client.version)
            .header("X-Origin", MUSIC_ORIGIN)
            .apply { if (!visitorData.isNullOrBlank()) header("X-Goog-Visitor-Id", visitorData) }
            // InnerTube's upstream Velune client sends X-Origin + Referer;
            // it does not add a browser Origin header to /player requests.
            .header("Referer", "$MUSIC_ORIGIN/")
            .header("User-Agent", client.userAgent)
            .build()

        streamHttp.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiError = runCatching {
                    val error = JSONObject(raw).optJSONObject("error")
                    val status = error?.optString("status").orEmpty()
                    val message = error?.optString("message").orEmpty()
                    listOf(status, message).filter { it.isNotBlank() }.joinToString(": ")
                }.getOrNull().orEmpty()
                Log.e(TAG, "Player API rejected ${client.name}: HTTP ${response.code}; body=$raw")
                throw IllegalStateException(
                    "Player API HTTP ${response.code}: " +
                        (apiError.ifBlank { raw.take(500) })
                )
            }
            return JSONObject(raw)
        }
    }

    private fun resolveFormatUrl(
        format: JSONObject,
        videoId: String,
        client: StreamClient,
        poToken: String?
    ): String? {
        val direct = format.optString("url").takeIf { it.isNotBlank() && it != "null" }
        val rawUrl = if (direct != null) {
            direct
        } else {
            val cipher = format.optString("signatureCipher")
                .ifBlank { format.optString("cipher") }
            if (cipher.isBlank()) return null
            val cipherUri = Uri.parse("https://cipher.invalid/?$cipher")
            val sourceUrl = cipherUri.getQueryParameter("url") ?: return null
            val signature = cipherUri.getQueryParameter("s") ?: return null
            val signatureKey = cipherUri.getQueryParameter("sp")
                .orEmpty().ifBlank { "signature" }
            val deciphered = YoutubeJavaScriptPlayerManager
                .deobfuscateSignature(videoId, signature)
            Uri.parse(sourceUrl).buildUpon()
                .appendQueryParameter(signatureKey, deciphered)
                .build().toString()
        }

        // Match Velune's NewPipeUtils: decipher the throttling parameter,
        // but do not reuse the player service-integrity token as a GVS token.
        // Velune only appends a GVS pot= value when a separate GVS token is
        // explicitly available in its playback-auth state.
        val decipheredUrl = runCatching {
            YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated(videoId, rawUrl)
        }.getOrElse { error ->
            Log.w(TAG, "Throttling parameter decipher failed; using signature-resolved URL", error)
            rawUrl
        }
        return patchClientVersion(decipheredUrl, client.version)
    }

    private fun patchClientVersion(url: String, clientVersion: String): String {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid resolved media URL")
        if (parsed.queryParameter("cver") == null) return url
        return parsed.newBuilder().setQueryParameter("cver", clientVersion).build().toString()
    }

    private fun validateStream(url: String, client: StreamClient): Boolean {
        return try {
            // Use the exact client that produced this URL. Do not infer a
            // fallback User-Agent from a missing c= parameter.
            val ranges = if (isWebClient(client.name)) {
                listOf("bytes=0-0", "bytes=262144-262145", "bytes=1048576-1048577")
            } else {
                listOf("bytes=0-0")
            }
            for (range in ranges) {
                val request = OkRequest.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", client.userAgent)
                    .header("Range", range)
                    .apply {
                        when {
                            isWebClient(client.name) -> {
                                header("Origin", MUSIC_ORIGIN)
                                header("Referer", "$MUSIC_ORIGIN/")
                            }
                            isTvClient(client.name) -> {
                                header("Origin", YOUTUBE_ORIGIN)
                                header("Referer", "$YOUTUBE_ORIGIN/tv")
                            }
                        }
                    }
                    .build()
                streamHttp.newCall(request).execute().use { response ->
                    if (response.code == 403 || (response.code !in 200..399 && response.code != 416)) {
                        Log.w(TAG, "Stream probe rejected ${client.name}: HTTP ${response.code}")
                        return false
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Stream validation failed for ${client.name}", e)
            false
        }
    }

    private fun playbackClients(): List<StreamClient> {
        // Ordered fallback strategy aligned with Velune's YTPlayerUtils.
        return listOf(
            StreamClient("IOS", "19.29.1", "5", IOS_UA, osVersion = "17.5.1.21F90"),
            StreamClient("ANDROID", "21.10.38", "3", ANDROID_UA, signatureTimestamp = true),
            StreamClient("ANDROID_MUSIC", "7.27.52", "21", ANDROID_MUSIC_UA,
                osName = "Android", osVersion = "15", deviceMake = "Google",
                deviceModel = "Pixel 9 Pro", androidSdkVersion = "35", signatureTimestamp = true),
            StreamClient("ANDROID_VR", "1.37", "28", ANDROID_VR_UA,
                osName = "Android", osVersion = "12", deviceMake = "Oculus",
                deviceModel = "Quest 3", androidSdkVersion = "32"),
            StreamClient("IOS_MUSIC", "7.27.0", "26", IOS_MUSIC_UA,
                osName = "iOS", osVersion = "17.5.1.21F90", deviceMake = "Apple",
                deviceModel = "iPhone16,2"),
            StreamClient("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", "85", TV_UA,
                signatureTimestamp = true, embedded = true, loginRequired = true),
            StreamClient("ANDROID_VR", "1.61.48", "28", ANDROID_VR_161_UA,
                osName = "Android", osVersion = "12", deviceMake = "Oculus",
                deviceModel = "Quest 3", androidSdkVersion = "32"),
            StreamClient("ANDROID_VR", "1.43.32", "28", ANDROID_VR_143_UA,
                osName = "Android", osVersion = "12", deviceMake = "Oculus",
                deviceModel = "Quest 3", androidSdkVersion = "32"),
            StreamClient("ANDROID_CREATOR", "23.47.101", "14", ANDROID_CREATOR_UA,
                osName = "Android", osVersion = "15", deviceMake = "Google",
                deviceModel = "Pixel 9 Pro Fold", androidSdkVersion = "35", signatureTimestamp = true),
            StreamClient("ANDROID_TESTSUITE", "1.9", "30", ANDROID_TESTSUITE_UA,
                osName = "Android", osVersion = "15", deviceMake = "Google",
                deviceModel = "Pixel 9 Pro", androidSdkVersion = "35"),
            StreamClient("ANDROID_UNPLUGGED", "8.49.0", "29", ANDROID_UNPLUGGED_UA,
                osName = "Android", osVersion = "15", deviceMake = "Google",
                deviceModel = "Pixel 9 Pro", androidSdkVersion = "35", signatureTimestamp = true),
            StreamClient("IOS", "19.22.3", "5", IPADOS_UA,
                osName = "iPadOS", osVersion = "17.7.10.21H450", deviceMake = "Apple",
                deviceModel = "iPad7,6"),
            StreamClient("VISIONOS", "0.1", "101", VISIONOS_UA,
                osName = "visionOS", osVersion = "1.3.21O771", deviceMake = "Apple",
                deviceModel = "RealityDevice14,1"),
            StreamClient("TVHTML5", "7.20260114.00.00", "7", TV_HTML5_UA,
                signatureTimestamp = true, loginRequired = true),
            StreamClient("MWEB", "2.20260114.00.00", "2", MWEB_UA),
            StreamClient("WEB", "2.20260114.00.00", "1", WEB_UA),
            StreamClient("WEB_CREATOR", "1.20260114.00.00", "62", WEB_UA,
                signatureTimestamp = true, loginRequired = true),
            StreamClient("WEB_REMIX", "1.20260114.01.00", "67", WEB_UA,
                signatureTimestamp = true)
        )
    }

    private fun serviceIntegrityToken(client: StreamClient, videoId: String): String? {
        val name = client.name.uppercase()
        val needsToken = name in setOf(
            "WEB", "WEB_REMIX", "WEB_CREATOR", "MWEB",
            "WEB_EMBEDDED_PLAYER", "TVHTML5",
            "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "TVHTML5_SIMPLY"
        )
        if (!needsToken) return null
        // Same cold-start fallback used by Velune when visitorData is not
        // available. The token is supplied both to player and GVS requests.
        // Velune uses the current InnerTube visitorData when available and
        // falls back to its documented cold-start identifier only before a
        // search/player response has supplied visitorData.
        val identifier = MusicVisitorData.value
            ?.takeIf { it.isNotBlank() }
            ?: "dummy_visitor_data_for_token"
        return NineTailPoToken.generateContentToken(identifier, videoId)
    }

    private fun isWebClient(client: String): Boolean =
        client.equals("WEB_REMIX", true) || client.equals("WEB", true) ||
            client.equals("WEB_CREATOR", true) || client.equals("MWEB", true) ||
            client.equals("WEB_EMBEDDED_PLAYER", true) ||
            client.startsWith("TVHTML5", true)

    private fun isTvClient(client: String): Boolean =
        client.startsWith("TVHTML5", true)

    private fun userAgentFor(client: String): String = when {
        client.equals("WEB_REMIX", true) || client.equals("WEB", true) ||
            client.equals("WEB_CREATOR", true) -> WEB_UA
        client.equals("IOS", true) -> IOS_UA
        client.equals("IOS_MUSIC", true) -> IOS_MUSIC_UA
        client.equals("ANDROID_MUSIC", true) -> ANDROID_MUSIC_UA
        client.equals("ANDROID_VR", true) -> ANDROID_VR_UA
        client.equals("ANDROID_UNPLUGGED", true) -> ANDROID_UNPLUGGED_UA
        client.equals("ANDROID_CREATOR", true) -> ANDROID_CREATOR_UA
        client.startsWith("ANDROID", true) -> ANDROID_UA
        client.equals("TVHTML5", true) -> TV_HTML5_UA
        client.startsWith("TVHTML5", true) -> TV_UA
        else -> WEB_UA
    }

    private fun initializeNewPipe() {
        if (newPipeInitialized) return
        synchronized(NineTailMusicService::class.java) {
            if (newPipeInitialized) return
            NewPipe.init(object : Downloader() {
                private val client = OkHttpClient.Builder()
                    .retryOnConnectionFailure(true)
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .callTimeout(45, TimeUnit.SECONDS)
                    .build()

                override fun execute(request: Request): Response {
                    val builder = OkRequest.Builder()
                        .url(request.url())
                        .method(request.httpMethod(), request.dataToSend()?.toRequestBody())

                    var hasUserAgent = false
                    request.headers().forEach { (name, values) ->
                        if (name.equals("User-Agent", true) && values.isNotEmpty()) hasUserAgent = true
                        if (values.size > 1) {
                            builder.removeHeader(name)
                            values.forEach { value -> builder.addHeader(name, value) }
                        } else if (values.size == 1) {
                            builder.header(name, values[0])
                        }
                    }
                    if (!hasUserAgent) builder.header("User-Agent", WEB_UA)

                    client.newCall(builder.build()).execute().use { response ->
                        if (response.code == 429) {
                            throw java.io.IOException("YouTube requested a temporary retry")
                        }
                        val body = response.body?.string().orEmpty()
                        return Response(
                            response.code,
                            response.message,
                            response.headers.toMultimap(),
                            body,
                            response.request.url.toString()
                        )
                    }
                }
            })
            newPipeInitialized = true
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.isPlaying) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        requestToken++
        session?.release()
        session = null
        if (::player.isInitialized) player.release()
        resolver.shutdownNow()
        streamClientByUrl.clear()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY_QUEUE = "app.ninetail.music.PLAY_QUEUE"
        const val ACTION_NEXT = "app.ninetail.music.NEXT"
        const val ACTION_PREVIOUS = "app.ninetail.music.PREVIOUS"
        const val ACTION_SHUFFLE = "app.ninetail.music.SHUFFLE"
        const val ACTION_REPEAT = "app.ninetail.music.REPEAT"
        const val ACTION_TOGGLE = "app.ninetail.music.TOGGLE"
        const val ACTION_STOP = "app.ninetail.music.STOP"
        const val ACTION_STATE_CHANGED = "app.ninetail.music.STATE_CHANGED"
        const val STATE_PREFS = "nine_tail_music_state"
        const val EXTRA_QUEUE = "queue_json"
        const val EXTRA_INDEX = "queue_index"
        const val EXTRA_TRACK_ID = "track_id"
        const val EXTRA_TITLE = "track_title"
        const val EXTRA_ARTIST = "track_artist"
        const val EXTRA_ARTWORK = "track_artwork"
        const val EXTRA_IS_PLAYING = "is_playing"
        const val EXTRA_PENDING = "playback_pending"
        const val EXTRA_ERROR = "playback_error"

        private const val TAG = "NineTailMusic"
        private const val NOTIFICATION_ID = 9107
        private const val CHANNEL_ID = "nine_tail_music_playback"
        private const val MUSIC_ORIGIN = "https://music.youtube.com"
        private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
        private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        private const val IOS_UA = "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"
        private const val IOS_MUSIC_UA = "com.google.ios.youtubemusic/7.27.0 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"
        private const val ANDROID_MUSIC_UA = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip"
        private const val ANDROID_UA = "com.google.android.youtube/21.10.38 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip"
        private const val ANDROID_VR_UA = "com.google.android.apps.youtube.vr.oculus/1.37 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)"
        private const val ANDROID_UNPLUGGED_UA = "com.google.android.apps.youtube.unplugged/8.49.0 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip"
        private const val ANDROID_CREATOR_UA = "com.google.android.apps.youtube.creator/23.47.101 (Linux; U; Android 15; en_US; Pixel 9 Pro Fold; Build/AP3A.241005.015.A2; Cronet/132.0.6779.0)"
        private const val ANDROID_VR_161_UA = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)"
        private const val ANDROID_VR_143_UA = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)"
        private const val ANDROID_TESTSUITE_UA = "com.google.android.youtube/1.9 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002) gzip"
        private const val IPADOS_UA = "com.google.ios.youtube/19.22.3 (iPad7,6; U; CPU iPadOS 17_7_10 like Mac OS X; en-US)"
        private const val VISIONOS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
        private const val MWEB_UA = "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"
        private const val TV_UA = "Mozilla/5.0 (PlayStation; PlayStation 4/12.02) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.4 Safari/605.1.15"
        private const val TV_HTML5_UA = "Mozilla/5.0(SMART-TV; Linux; Tizen 4.0.0.2) AppleWebkit/605.1.15 (KHTML, like Gecko) SamsungBrowser/9.2 TV Safari/605.1.15"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        @Volatile private var newPipeInitialized = false
    }
}
