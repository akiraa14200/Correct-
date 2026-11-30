/*
 * Native 9tail music interface.
 * Playback/search integration uses the existing Velune-backed engine.
 * Upstream playback attribution and GPL-3.0 notices are retained in the service.
 */
package app.ninetail.browser

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

data class VeluneTrack(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String,
    val kind: String
)

fun interface VeluneSearchListener { fun onSearch(query: String) }
fun interface VeluneTrackListener { fun onTrack(track: VeluneTrack) }
fun interface VeluneActionListener { fun onAction() }
fun interface VelunePlaylistListener { fun onPlaylist(name: String) }
fun interface VeluneQueueListener { fun onQueue(tracks: List<VeluneTrack>, startIndex: Int) }

class VeluneMusicPanelView(context: Context) : AbstractComposeView(context) {
    var searchListener: VeluneSearchListener? = null
    var playListener: VeluneTrackListener? = null
    var likeListener: VeluneTrackListener? = null
    var addListener: VeluneTrackListener? = null
    var playPauseListener: VeluneActionListener? = null
    var closeListener: VeluneActionListener? = null
    var playlistListener: VelunePlaylistListener? = null
    var queueListener: VeluneQueueListener? = null
    var createPlaylistListener: VeluneActionListener? = null
    var shuffleListener: VeluneActionListener? = null
    var repeatListener: VeluneActionListener? = null
    var nextListener: VeluneActionListener? = null
    var previousListener: VeluneActionListener? = null

    private var results by mutableStateOf<List<VeluneTrack>>(emptyList())
    private var liked by mutableStateOf<List<VeluneTrack>>(emptyList())
    private var playlists by mutableStateOf<List<String>>(emptyList())
    private var openedPlaylist by mutableStateOf<String?>(null)
    private var openedPlaylistTracks by mutableStateOf<List<VeluneTrack>>(emptyList())
    private var currentTrack by mutableStateOf<VeluneTrack?>(null)
    private var isPlaying by mutableStateOf(false)
    private var playbackPending by mutableStateOf(false)
    private var playbackError by mutableStateOf("")
    private var loading by mutableStateOf(false)
    private var errorText by mutableStateOf("")
    private var activeTab by mutableIntStateOf(0)
    private var expandedPlayer by mutableStateOf(false)

    fun updateResults(value: List<VeluneTrack>) { results = value; loading = false; errorText = "" }
    fun updateLiked(value: List<VeluneTrack>) { liked = value }
    fun updatePlaylists(value: List<String>) { playlists = value }
    fun showPlaylistDetails(name: String, tracks: List<VeluneTrack>) { openedPlaylist = name; openedPlaylistTracks = tracks; activeTab = 3 }
    fun closePlaylistDetails() { openedPlaylist = null; openedPlaylistTracks = emptyList() }
    fun updateCurrentTrack(value: VeluneTrack?) { currentTrack = value }
    fun updatePlaying(value: Boolean) { isPlaying = value; playbackPending = false; if (value) playbackError = "" }
    fun updatePlaybackPending(value: Boolean) { playbackPending = value; if (value) playbackError = "" }
    fun updatePlaybackError(value: String) { playbackError = value; playbackPending = false; isPlaying = false }
    fun updateLoading(value: Boolean) { loading = value; if (value) errorText = "" }
    fun setError(value: String) { loading = false; errorText = value }

    @Composable
    override fun Content() {
        val bg = Color(0xFF0B0C0F)
        val surface = Color(0xFF15171C)
        val raised = Color(0xFF20232A)
        val text = Color(0xFFF4F2ED)
        val muted = Color(0xFF999DA7)
        val accent = Color(0xFFEF5350)
        val active = currentTrack
        val currentLiked = active != null && liked.any { it.id == active.id }

        MaterialTheme(colorScheme = darkColorScheme(
            background = bg,
            surface = surface,
            surfaceVariant = raised,
            primary = accent,
            onPrimary = Color(0xFFFFFFFF),
            onSurface = text,
            onSurfaceVariant = muted
        )) {
            Column(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(26.dp))
                    .background(bg)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(raised),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.GraphicEq, null, tint = accent, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("9tail", color = text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("MUSIC", color = muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    }
                    IconButton(onClick = { closeListener?.onAction() }) {
                        Icon(Icons.Default.Close, "Close music", tint = muted)
                    }
                }

                Spacer(Modifier.height(16.dp))

                if (expandedPlayer && active != null) {
                    NowPlayingScreen(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        track = active,
                        liked = currentLiked,
                        playing = isPlaying,
                        pending = playbackPending,
                        error = playbackError,
                        onClose = { expandedPlayer = false },
                        onLike = { likeListener?.onTrack(active) },
                        onToggle = { playPauseListener?.onAction() },
                        onPrevious = { previousListener?.onAction() },
                        onNext = { nextListener?.onAction() },
                        onShuffle = { shuffleListener?.onAction() },
                        onRepeat = { repeatListener?.onAction() },
                        accent = accent,
                        text = text,
                        muted = muted,
                        surface = surface,
                        raised = raised
                    )
                } else {
                    when (activeTab) {
                        0 -> HomeScreen(
                            Modifier.weight(1f).fillMaxWidth(), results, liked, loading, errorText,
                            onSearch = { activeTab = 1 },
                            onPlay = ::playTrack,
                            onLike = ::toggleLike,
                            onAdd = { addListener?.onTrack(it) },
                            accent = accent, text = text, muted = muted, surface = surface, raised = raised
                        )
                        1 -> SearchScreen(
                            Modifier.weight(1f).fillMaxWidth(), results, loading, errorText,
                            onSearch = { query -> loading = true; errorText = ""; searchListener?.onSearch(query) },
                            onPlay = ::playTrack,
                            onLike = ::toggleLike,
                            onAdd = { addListener?.onTrack(it) },
                            accent = accent, text = text, muted = muted, surface = surface, raised = raised
                        )
                        2 -> LibraryScreen(
                            Modifier.weight(1f).fillMaxWidth(), liked,
                            onPlay = ::playTrack, onLike = ::toggleLike,
                            onAdd = { addListener?.onTrack(it) },
                            accent = accent, text = text, muted = muted, surface = surface, raised = raised
                        )
                        else -> {
                            val playlistName = openedPlaylist
                            if (playlistName == null) {
                                PlaylistScreen(
                                    Modifier.weight(1f).fillMaxWidth(), playlists,
                                    onOpen = { playlistListener?.onPlaylist(it) },
                                    onCreate = { createPlaylistListener?.onAction() },
                                    accent = accent, text = text, muted = muted, surface = surface, raised = raised
                                )
                            } else {
                                PlaylistDetailScreen(
                                    Modifier.weight(1f).fillMaxWidth(),
                                    playlistName,
                                    openedPlaylistTracks,
                                    onBack = { closePlaylistDetails() },
                                    onPlayAll = { tracks -> if (tracks.isNotEmpty()) queueListener?.onQueue(tracks, 0) },
                                    onPlay = { track -> queueListener?.onQueue(openedPlaylistTracks, openedPlaylistTracks.indexOf(track).coerceAtLeast(0)) },
                                    onLike = ::toggleLike,
                                    onAdd = { addListener?.onTrack(it) },
                                    liked = liked,
                                    accent = accent, text = text, muted = muted, surface = surface, raised = raised
                                )
                            }
                        }
                    }
                }

                if (!expandedPlayer) {
                    Spacer(Modifier.height(12.dp))
                    MiniPlayer(
                        track = active,
                        playing = isPlaying,
                        liked = currentLiked,
                        onOpen = { if (active != null) expandedPlayer = true },
                        onToggle = { if (active != null) playPauseListener?.onAction() },
                        onLike = { active?.let { likeListener?.onTrack(it) } },
                        text = text, muted = muted, surface = surface, raised = raised, accent = accent
                    )
                }

                Spacer(Modifier.height(9.dp))
                MusicNavigation(
                    selected = activeTab,
                    onSelect = { activeTab = it; expandedPlayer = false },
                    text = text, muted = muted, surface = surface, raised = raised, accent = accent
                )
            }
        }
    }

    private fun playTrack(track: VeluneTrack) {
        if (!"SONG".equals(track.kind, ignoreCase = true)) return
        currentTrack = track
        expandedPlayer = true
        playbackPending = true
        playbackError = ""
        isPlaying = false
        playListener?.onTrack(track)
    }

    private fun toggleLike(track: VeluneTrack) {
        likeListener?.onTrack(track)
    }
}

@Composable
private fun HomeScreen(
    modifier: Modifier,
    results: List<VeluneTrack>,
    liked: List<VeluneTrack>,
    loading: Boolean,
    error: String,
    onSearch: () -> Unit,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 8.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("YOUR MUSIC SPACE", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
            Text("Find your next\nfavourite track.", color = text, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Text("Search, save and keep your music together.", color = muted, fontSize = 13.sp)
            Spacer(Modifier.height(17.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(surface)
                    .clickable(onClick = onSearch).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, null, tint = accent)
                Spacer(Modifier.width(10.dp))
                Text("Search songs, artists and albums", color = muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ArrowForward, null, tint = muted)
            }
            Spacer(Modifier.height(22.dp))
            SectionHeading("Your liked music", "LIBRARY", text, muted)
        }
        if (liked.isNotEmpty()) {
            items(liked.take(6), key = { "liked_" + it.id }) { track ->
                TrackRow(track, true, onPlay, onLike, onAdd, text, muted, surface, raised, accent)
            }
        } else {
            item { EmptyMessage("Songs you like will show up here.", muted, surface) }
        }
        item {
            Spacer(Modifier.height(20.dp))
            SectionHeading("Recently discovered", "DISCOVER", text, muted)
        }
        if (results.isNotEmpty()) {
            items(results.take(8), key = { "result_" + it.id }) { track ->
                TrackRow(track, liked.any { l -> l.id == track.id }, onPlay, onLike, onAdd, text, muted, surface, raised, accent)
            }
        } else {
            item { EmptyMessage(if (loading) "Finding music…" else if (error.isNotBlank()) error else "Search for a song to start building your music space.", muted, surface) }
        }
    }
}

@Composable
private fun SearchScreen(
    modifier: Modifier,
    results: List<VeluneTrack>,
    loading: Boolean,
    error: String,
    onSearch: (String) -> Unit,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    var query by remember { mutableStateOf("") }
    Column(modifier) {
        Text("Search", color = text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Find songs from the online catalogue.", color = muted, fontSize = 13.sp)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Song or artist name") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query.trim()) }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = raised,
                focusedTextColor = text,
                unfocusedTextColor = text,
                focusedPlaceholderColor = muted,
                unfocusedPlaceholderColor = muted,
                cursorColor = accent
            ),
            trailingIcon = {
                IconButton(onClick = { if (query.isNotBlank()) onSearch(query.trim()) }, enabled = query.isNotBlank()) {
                    Icon(Icons.Default.Search, "Search", tint = accent)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
            error.isNotBlank() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyMessage(error, muted, surface)
            }
            results.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyMessage("Your search results will appear here.", muted, surface)
            }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                item { SectionHeading("Songs", "${results.size} RESULTS", text, muted) }
                items(results, key = { it.id }) { track ->
                    TrackRow(track, false, onPlay, onLike, onAdd, text, muted, surface, raised, accent)
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    modifier: Modifier,
    liked: List<VeluneTrack>,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    Column(modifier) {
        Text("Your library", color = text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("${liked.size} liked tracks", color = muted, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        if (liked.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyMessage("Tap the heart on any song to save it here.", muted, surface)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                items(liked, key = { it.id }) { track ->
                    TrackRow(track, true, onPlay, onLike, onAdd, text, muted, surface, raised, accent)
                }
            }
        }
    }
}

@Composable
private fun PlaylistScreen(
    modifier: Modifier,
    playlists: List<String>,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Playlists", color = text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Your music, arranged your way.", color = muted, fontSize = 13.sp)
            }
            FilledTonalButton(onClick = onCreate, colors = ButtonDefaults.filledTonalButtonColors(containerColor = raised, contentColor = accent)) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(4.dp))
                Text("Create")
            }
        }
        Spacer(Modifier.height(12.dp))
        if (playlists.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyMessage("Create a playlist to collect your favourite songs.", muted, surface)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(playlists, key = { it }) { name ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(surface)
                            .clickable { onOpen(name) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).background(raised), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.QueueMusic, null, tint = accent, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(name, color = text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.ChevronRight, null, tint = muted)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailScreen(
    modifier: Modifier,
    name: String,
    tracks: List<VeluneTrack>,
    onBack: () -> Unit,
    onPlayAll: (List<VeluneTrack>) -> Unit,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit,
    liked: List<VeluneTrack>,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = text) }
            Column(Modifier.weight(1f)) {
                Text(name, color = text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${tracks.size} songs", color = muted, fontSize = 12.sp)
            }
            FilledIconButton(
                onClick = { onPlayAll(tracks) },
                enabled = tracks.isNotEmpty(),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = Color.White)
            ) { Icon(Icons.Default.PlayArrow, "Play playlist") }
        }
        Spacer(Modifier.height(12.dp))
        if (tracks.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyMessage("This playlist is empty. Add songs from Search or Home.", muted, surface)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(tracks, key = { index, track -> track.id + "_" + index }) { _, track ->
                    TrackRow(
                        track = track,
                        liked = liked.any { it.id == track.id },
                        onPlay = onPlay,
                        onLike = onLike,
                        onAdd = onAdd,
                        text = text, muted = muted, surface = surface, raised = raised, accent = accent
                    )
                }
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    modifier: Modifier,
    track: VeluneTrack,
    liked: Boolean,
    playing: Boolean,
    pending: Boolean,
    error: String,
    onClose: () -> Unit,
    onLike: () -> Unit,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    accent: Color, text: Color, muted: Color, surface: Color, raised: Color
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("NOW PLAYING", color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Done", color = accent) }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp).clip(RoundedCornerShape(24.dp)).background(raised),
            contentAlignment = Alignment.Center
        ) {
            if (track.thumbnail.startsWith("http")) {
                AsyncImage(track.thumbnail, "Cover art for ${track.title}", modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.Album, null, tint = muted, modifier = Modifier.size(76.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(track.title, color = text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.subtitle, color = muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onLike) {
                Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like track", tint = if (liked) Color(0xFFFF7085) else accent)
            }
        }
        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFFF8B8B), fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
        } else if (pending) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Connecting to audio stream…", color = muted, fontSize = 12.sp)
            }
        } else {
            Text(if (playing) "Streaming" else "Ready to play", color = muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onShuffle) { Icon(Icons.Default.Shuffle, "Shuffle", tint = muted) }
            IconButton(onClick = onPrevious) { Icon(Icons.Default.SkipPrevious, "Previous", tint = text, modifier = Modifier.size(31.dp)) }
            FilledIconButton(
                onClick = onToggle,
                modifier = Modifier.size(62.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = Color(0xFF17140E))
            ) {
                if (pending) CircularProgressIndicator(Modifier.size(25.dp), color = Color(0xFF17140E), strokeWidth = 2.dp)
                else Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "Next", tint = text, modifier = Modifier.size(31.dp)) }
            IconButton(onClick = onRepeat) { Icon(Icons.Default.Repeat, "Repeat", tint = muted) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MiniPlayer(
    track: VeluneTrack?,
    playing: Boolean,
    liked: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onLike: () -> Unit,
    text: Color, muted: Color, surface: Color, raised: Color, accent: Color
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(surface)
            .clickable(onClick = onOpen).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(raised), contentAlignment = Alignment.Center) {
            if (track?.thumbnail?.startsWith("http") == true) {
                AsyncImage(track.thumbnail, "Current track artwork", modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.MusicNote, null, tint = muted)
            }
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(track?.title ?: "Nothing playing", color = text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track?.subtitle ?: "Choose a song to begin", color = muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onLike, enabled = track != null) {
            Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like current track", tint = if (liked) Color(0xFFFF7085) else muted)
        }
        IconButton(onClick = onToggle, enabled = track != null) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = accent, modifier = Modifier.size(27.dp))
        }
    }
}

@Composable
private fun MusicNavigation(
    selected: Int,
    onSelect: (Int) -> Unit,
    text: Color, muted: Color, surface: Color, raised: Color, accent: Color
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(surface).padding(4.dp),
        horizontalArrangement = Arrangement.SpaceAround
    ) {
        val entries = listOf(
            Triple("Home", Icons.Default.Home, 0),
            Triple("Search", Icons.Default.Search, 1),
            Triple("Library", Icons.Default.Favorite, 2),
            Triple("Playlists", Icons.Default.QueueMusic, 3)
        )
        entries.forEach { (label, icon, index) ->
            val active = selected == index
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .background(if (active) raised else Color.Transparent)
                    .clickable { onSelect(index) }.padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(icon, null, tint = if (active) accent else muted, modifier = Modifier.size(19.dp))
                Text(label, color = if (active) text else muted, fontSize = 10.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: VeluneTrack,
    liked: Boolean,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit,
    text: Color, muted: Color, surface: Color, raised: Color, accent: Color
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).clickable { onPlay(track) }
            .padding(vertical = 7.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(raised), contentAlignment = Alignment.Center) {
            if (track.thumbnail.startsWith("http")) {
                AsyncImage(track.thumbnail, "Artwork for ${track.title}", modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.MusicNote, null, tint = muted)
            }
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, color = text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.subtitle, color = muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { onLike(track) }) {
            Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (liked) Color(0xFFFF7085) else muted, modifier = Modifier.size(19.dp))
        }
        IconButton(onClick = { onAdd(track) }) {
            Icon(Icons.Default.Add, "Add to playlist", tint = accent, modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = { onPlay(track) }) {
            Icon(Icons.Default.PlayArrow, "Play", tint = text, modifier = Modifier.size(22.dp))
        }
    }
    HorizontalDivider(color = Color(0xFF24262C), thickness = 0.7.dp)
}

@Composable
private fun SectionHeading(title: String, label: String, text: Color, muted: Color) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(label, color = muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun EmptyMessage(message: String, muted: Color, surface: Color) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(surface).padding(18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(message, color = muted, fontSize = 13.sp)
    }
}
