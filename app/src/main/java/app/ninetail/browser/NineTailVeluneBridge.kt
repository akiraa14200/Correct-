/*
 * 9tail integration bridge for Velune's original InnerTube search and Media3 service.
 * Upstream implementation: https://github.com/nikhilvishwakarma00/Velune
 * Licensed under GPL-3.0; retain the upstream license and attribution.
 */
package app.ninetail.browser

import android.content.ComponentName
import android.content.Context
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.Player
import com.google.common.util.concurrent.MoreExecutors
import com.nikhil.yt.extensions.toMediaItem
import com.nikhil.yt.innertube.YouTube
import com.nikhil.yt.innertube.models.SongItem
import com.nikhil.yt.db.MusicDatabase
import com.nikhil.yt.db.entities.PlaylistEntity
import com.nikhil.yt.models.toMediaMetadata
import com.nikhil.yt.extensions.toMediaItem
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import com.nikhil.yt.playback.MusicService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer

data class NineTailPlaybackState(
    val track: VeluneTrack?,
    val isPlaying: Boolean,
    val isBuffering: Boolean
)

/**
 * Uses Velune's own InnerTube client/auth state, SongItem conversion and MediaLibraryService.
 * No duplicate client version, cookie, visitor-data or PoToken is created here.
 */
object NineTailVeluneBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mediaItems = ConcurrentHashMap<String, androidx.media3.common.MediaItem>()
    private val songItems = ConcurrentHashMap<String, SongItem>()
    @Volatile private var controller: MediaController? = null
    @Volatile private var controllerContext: Context? = null
    @Volatile private var playbackListener: Consumer<NineTailPlaybackState>? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = publishState()
        override fun onPlaybackStateChanged(playbackState: Int) = publishState()
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = publishState()
    }

    @JvmStatic
    fun setPlaybackListener(listener: Consumer<NineTailPlaybackState>?) {
        playbackListener = listener
        publishState()
    }

    private fun publishState() {
        val player = controller ?: return
        val item = player.currentMediaItem
        val metadata = item?.mediaMetadata
        val track = if (item == null) null else VeluneTrack(
            item.mediaId,
            metadata?.title?.toString().orEmpty(),
            metadata?.artist?.toString() ?: metadata?.subtitle?.toString().orEmpty(),
            metadata?.artworkUri?.toString().orEmpty(),
            "SONG"
        )
        playbackListener?.accept(NineTailPlaybackState(
            track,
            player.isPlaying,
            player.playbackState == Player.STATE_BUFFERING
        ))
    }

    @JvmStatic
    fun search(
        context: Context,
        query: String,
        onResult: Consumer<List<VeluneTrack>>,
        onError: Consumer<String>
    ) {
        scope.launch {
            try {
                val page = YouTube.searchSummary(query).getOrThrow()
                val songs = page.summaries.flatMap { it.items }.filterIsInstance<SongItem>()
                    .distinctBy { it.id }.take(40)
                val display = songs.map { song ->
                    mediaItems[song.id] = song.toMediaItem()
                    songItems[song.id] = song
                    VeluneTrack(
                        song.id,
                        song.title,
                        song.artists.joinToString(" • ") { it.name },
                        song.thumbnail,
                        "SONG"
                    )
                }
                onResult.accept(display)
            } catch (error: Throwable) {
                onError.accept(error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
            }
        }
    }

    @JvmStatic
    fun play(
        context: Context,
        tracks: List<VeluneTrack>,
        selectedIndex: Int,
        onError: Consumer<String>
    ) {
        if (tracks.isEmpty()) {
            onError.accept("There are no tracks to play.")
            return
        }
        scope.launch {
            try {
                val db = database(context)
                val now = LocalDateTime.now()
                tracks.forEach { track ->
                    val existing = db.getSongById(track.id)
                    if (existing == null) {
                        val source = songItems[track.id]
                            ?: throw IllegalStateException("This song has expired from search. Search again and retry.")
                        db.insert(source.toMediaMetadata()) { it.copy(inLibrary = now) }
                    } else if (existing.song.inLibrary == null) {
                        db.update(existing.song.copy(inLibrary = now))
                    }
                }

                // Velune's MediaLibrarySession callback expects "song/{videoId}".
                // A bare video ID is rejected by its onSetMediaItems implementation.
                val items = tracks.mapNotNull { track ->
                    db.getSongById(track.id)?.toMediaItem()?.buildUpon()
                        ?.setMediaId("${MusicService.SONG}/${track.id}")
                        ?.build()
                }
                if (items.isEmpty()) throw IllegalStateException("Couldn't prepare this queue for playback.")
                val requestedId = tracks.getOrNull(selectedIndex)?.id
                val startIndex = items.indexOfFirst {
                    it.mediaId.endsWith("/" + requestedId)
                }.coerceAtLeast(0)
                val appContext = context.applicationContext
                val existingController = controller
                if (existingController != null && controllerContext === appContext && existingController.isConnected) {
                    startQueue(existingController, items, startIndex, onError)
                } else {
                    val token = SessionToken(appContext, ComponentName(appContext, MusicService::class.java))
                    val future = MediaController.Builder(appContext, token).buildAsync()
                    future.addListener({
                        try {
                            val connected = future.get()
                            controller = connected
                            controllerContext = appContext
                            connected.removeListener(playerListener)
                            connected.addListener(playerListener)
                            startQueue(connected, items, startIndex, onError)
                        } catch (error: Throwable) {
                            onError.accept(error.cause?.message ?: error.message ?: "Could not connect to the music player.")
                        }
                    }, MoreExecutors.directExecutor())
                }
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not prepare playback.")
            }
        }
    }

    private fun startQueue(
        player: MediaController,
        items: List<androidx.media3.common.MediaItem>,
        startIndex: Int,
        onError: Consumer<String>
    ) {
        try {
            player.setMediaItems(items, startIndex, 0L)
            player.prepare()
            player.play()
            publishState()
        } catch (error: Throwable) {
            onError.accept(error.message ?: "Could not start playback.")
        }
    }


    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DatabaseEntryPoint {
        fun musicDatabase(): MusicDatabase
    }

    private fun database(context: Context): MusicDatabase =
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            DatabaseEntryPoint::class.java
        ).musicDatabase()

    @JvmStatic
    fun loadLibrary(
        context: Context,
        onLiked: Consumer<List<VeluneTrack>>,
        onPlaylists: Consumer<List<String>>,
        onError: Consumer<String>
    ) {
        scope.launch {
            try {
                val db = database(context)
                val liked = db.likedSongsByCreateDateAsc().first().map { song ->
                    mediaItems[song.id] = song.toMediaItem()
                    VeluneTrack(
                        song.id,
                        song.title,
                        song.artists.joinToString(" • ") { it.name },
                        song.thumbnailUrl.orEmpty(),
                        "SONG"
                    )
                }
                val playlists = db.playlistsByCreateDateAsc().first().map { it.playlist.name }
                onLiked.accept(liked)
                onPlaylists.accept(playlists)
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not load your music library.")
            }
        }
    }

    @JvmStatic
    fun toggleLike(context: Context, track: VeluneTrack, onChanged: Runnable, onError: Consumer<String>) {
        scope.launch {
            try {
                val db = database(context)
                val existing = db.getSongById(track.id)
                if (existing != null) {
                    val liked = !existing.song.liked
                    db.update(existing.song.copy(
                        liked = liked,
                        likedDate = if (liked) LocalDateTime.now() else null,
                        inLibrary = if (liked) existing.song.inLibrary ?: LocalDateTime.now() else existing.song.inLibrary
                    ))
                } else {
                    val item = songItems[track.id] ?: throw IllegalStateException("Search for this song again before liking it.")
                    val now = LocalDateTime.now()
                    db.insert(item.toMediaMetadata()) { it.copy(liked = true, likedDate = now, inLibrary = now) }
                }
                onChanged.run()
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not update liked songs.")
            }
        }
    }

    @JvmStatic
    fun createPlaylist(context: Context, name: String, onChanged: Runnable, onError: Consumer<String>) {
        scope.launch {
            try {
                database(context).insert(
                    PlaylistEntity(name = name, bookmarkedAt = LocalDateTime.now(), isLocal = true)
                )
                onChanged.run()
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not create playlist.")
            }
        }
    }

    @JvmStatic
    fun addToPlaylist(
        context: Context,
        playlistName: String,
        track: VeluneTrack,
        onChanged: Runnable,
        onError: Consumer<String>
    ) {
        scope.launch {
            try {
                val db = database(context)
                val existing = db.getSongById(track.id)
                if (existing == null) {
                    val item = songItems[track.id] ?: throw IllegalStateException("Search for this song again before adding it.")
                    db.insert(item.toMediaMetadata())
                }
                val playlist = db.playlistsByNameAsc().first()
                    .firstOrNull { it.playlist.name == playlistName }
                    ?: throw IllegalStateException("Playlist not found.")
                if (db.checkInPlaylist(playlist.id, track.id) == 0) {
                    db.addSongToPlaylist(playlist, listOf(track.id))
                }
                onChanged.run()
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not add this song to the playlist.")
            }
        }
    }


    @JvmStatic
    fun loadPlaylistTracks(
        context: Context,
        playlistName: String,
        onResult: Consumer<List<VeluneTrack>>,
        onError: Consumer<String>
    ) {
        scope.launch {
            try {
                val db = database(context)
                val playlist = db.playlistsByNameAsc().first()
                    .firstOrNull { it.playlist.name == playlistName }
                    ?: throw IllegalStateException("Playlist not found.")
                val tracks = db.playlistSongs(playlist.id).first().map { entry ->
                    val song = entry.song
                    mediaItems[song.id] = song.toMediaItem()
                    VeluneTrack(
                        song.id,
                        song.title,
                        song.artists.joinToString(" • ") { it.name },
                        song.thumbnailUrl.orEmpty(),
                        "SONG"
                    )
                }
                onResult.accept(tracks)
            } catch (error: Throwable) {
                onError.accept(error.message ?: "Could not load this playlist.")
            }
        }
    }

    @JvmStatic
    fun toggle(context: Context, onError: Consumer<String>) {
        val player = controller
        if (player != null) {
            if (player.isPlaying) player.pause() else player.play()
        } else {
            onError.accept("Play a song first.")
        }
    }

    @JvmStatic fun next() { controller?.seekToNextMediaItem(); controller?.play() }
    @JvmStatic fun previous() { controller?.seekToPreviousMediaItem(); controller?.play() }
    @JvmStatic fun shuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    @JvmStatic fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                androidx.media3.common.Player.REPEAT_MODE_OFF -> androidx.media3.common.Player.REPEAT_MODE_ALL
                androidx.media3.common.Player.REPEAT_MODE_ALL -> androidx.media3.common.Player.REPEAT_MODE_ONE
                else -> androidx.media3.common.Player.REPEAT_MODE_OFF
            }
        }
    }
}
