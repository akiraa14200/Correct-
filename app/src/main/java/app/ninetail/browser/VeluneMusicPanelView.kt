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

class VeluneMusicPanelView(context: Context) : AbstractComposeView(context) {
    var searchListener: VeluneSearchListener? = null
    var playListener: VeluneTrackListener? = null
    var likeListener: VeluneTrackListener? = null
    var addListener: VeluneTrackListener? = null
    var playPauseListener: VeluneActionListener? = null
    var closeListener: VeluneActionListener? = null
    var playlistListener: VelunePlaylistListener? = null
    var createPlaylistListener: VeluneActionListener? = null
    var shuffleListener: VeluneActionListener? = null
    var repeatListener: VeluneActionListener? = null
    var nextListener: VeluneActionListener? = null
    var previousListener: VeluneActionListener? = null

    private var results by mutableStateOf<List<VeluneTrack>>(emptyList())
    private var liked by mutableStateOf<List<VeluneTrack>>(emptyList())
    private var playlists by mutableStateOf<List<String>>(emptyList())
    private var currentTrack by mutableStateOf<VeluneTrack?>(null)
    private var isPlaying by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var errorText by mutableStateOf("")
    private var activeTab by mutableIntStateOf(0)
    private var expandedPlayer by mutableStateOf(false)

    fun updateResults(value: List<VeluneTrack>) { results = value; loading = false }
    fun updateLiked(value: List<VeluneTrack>) { liked = value }
    fun updatePlaylists(value: List<String>) { playlists = value }
    fun updateCurrentTrack(value: VeluneTrack?) { currentTrack = value }
    fun updatePlaying(value: Boolean) { isPlaying = value }
    fun updateLoading(value: Boolean) { loading = value; if (value) errorText = "" }
    fun setError(value: String) { loading = false; errorText = value }

    @Composable
    override fun Content() {
        val background = Color(0xFF101114)
        val surface = Color(0xFF1C1D22)
        val raised = Color(0xFF25262C)
        val primaryText = Color(0xFFF5F5F6)
        val secondaryText = Color(0xFFA3A4AC)
        val activeTrack = currentTrack
        val currentLiked = activeTrack != null && liked.any { it.id == activeTrack.id }

        MaterialTheme(colorScheme = darkColorScheme(
            background = background,
            surface = surface,
            surfaceVariant = raised,
            primary = Color.White,
            onPrimary = Color(0xFF111114),
            onSurface = primaryText,
            onSurfaceVariant = secondaryText
        )) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(background)
                    .heightIn(min = 420.dp, max = 760.dp)
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("9tail Music", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText)
                        Text(
                            when (activeTab) { 0 -> "Discover music"; 1 -> "Find something to play"; 2 -> "Your saved tracks"; else -> "Your collections" },
                            fontSize = 12.sp, color = secondaryText
                        )
                    }
                    IconButton(onClick = { closeListener?.onAction() }) {
                        Icon(Icons.Default.Close, "Close music", tint = secondaryText)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (expandedPlayer && activeTrack != null) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false)
                            .clip(RoundedCornerShape(20.dp)).background(surface).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { expandedPlayer = false }) {
                                Text("Close player", color = secondaryText)
                            }
                        }
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp)).background(raised),
                            contentAlignment = Alignment.Center
                        ) {
                            if (activeTrack.thumbnail.isNotBlank()) {
                                AsyncImage(
                                    model = activeTrack.thumbnail,
                                    contentDescription = "Album artwork",
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.MusicNote, null, tint = secondaryText, modifier = Modifier.size(64.dp))
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(activeTrack.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(activeTrack.subtitle, fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { likeListener?.onTrack(activeTrack) }) {
                                Icon(
                                    if (currentLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    if (currentLiked) "Unlike" else "Like",
                                    tint = if (currentLiked) Color(0xFFFF6B83) else primaryText
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { shuffleListener?.onAction() }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = secondaryText) }
                            IconButton(onClick = { previousListener?.onAction() }) { Icon(Icons.Default.SkipPrevious, "Previous", modifier = Modifier.size(32.dp)) }
                            FilledIconButton(
                                onClick = { playPauseListener?.onAction() },
                                modifier = Modifier.size(58.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)
                            ) {
                                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", modifier = Modifier.size(32.dp))
                            }
                            IconButton(onClick = { nextListener?.onAction() }) { Icon(Icons.Default.SkipNext, "Next", modifier = Modifier.size(32.dp)) }
                            IconButton(onClick = { repeatListener?.onAction() }) { Icon(Icons.Default.Repeat, "Repeat", tint = secondaryText) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                } else {
                    when (activeTab) {
                        0 -> HomeContent(results, liked, loading, errorText,
                            onSearchOpen = { activeTab = 1 },
                            onPlay = ::playTrack,
                            onLike = ::toggleLike,
                            onAdd = { addListener?.onTrack(it) })
                        1 -> SearchContent(results, loading, errorText,
                            onSearch = { query -> loading = true; errorText = ""; searchListener?.onSearch(query) },
                            onPlay = ::playTrack, onLike = ::toggleLike,
                            onAdd = { addListener?.onTrack(it) })
                        2 -> TrackList(
                            tracks = liked, liked = liked, onPlay = ::playTrack,
                            onLike = ::toggleLike, onAdd = { addListener?.onTrack(it) },
                            emptyMessage = "Tracks you like will appear here"
                        )
                        else -> PlaylistContent(
                            playlists = playlists,
                            onOpen = { playlistListener?.onPlaylist(it) },
                            onCreate = { createPlaylistListener?.onAction() }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Persistent mini-player sits above the music-only bottom navigation.
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(surface).clickable { if (currentTrack != null) expandedPlayer = true }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(9.dp)).background(raised), contentAlignment = Alignment.Center) {
                        if (activeTrack?.thumbnail?.isNotBlank() == true) {
                            AsyncImage(activeTrack.thumbnail, "Current album artwork", modifier = Modifier.fillMaxSize())
                        } else {
                            Icon(Icons.Default.MusicNote, null, tint = secondaryText)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(activeTrack?.title ?: "Nothing playing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(activeTrack?.subtitle ?: "Choose a song to start listening", fontSize = 11.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(
                        onClick = { playPauseListener?.onAction() },
                        enabled = activeTrack != null,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause")
                    }
                    IconButton(
                        onClick = { activeTrack?.let { likeListener?.onTrack(it) } },
                        enabled = activeTrack != null,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            if (currentLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            "Like current track",
                            tint = if (currentLiked) Color(0xFFFF6B83) else secondaryText
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(surface).padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    listOf(
                        Triple("Home", Icons.Default.Home, 0),
                        Triple("Search", Icons.Default.Search, 1),
                        Triple("Library", Icons.Default.LibraryMusic, 2),
                        Triple("Playlists", Icons.Default.QueueMusic, 3)
                    ).forEach { (label, icon, index) ->
                        val selected = activeTab == index
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                                .background(if (selected) raised else Color.Transparent)
                                .clickable { activeTab = index }.padding(vertical = 7.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(icon, null, tint = if (selected) primaryText else secondaryText, modifier = Modifier.size(20.dp))
                            Text(label, fontSize = 10.sp, color = if (selected) primaryText else secondaryText)
                        }
                    }
                }
            }
        }
    }

    private fun playTrack(track: VeluneTrack) {
        currentTrack = track
        expandedPlayer = true
        playListener?.onTrack(track)
    }

    private fun toggleLike(track: VeluneTrack) {
        val wasLiked = liked.any { it.id == track.id }
        likeListener?.onTrack(track)
        liked = if (wasLiked) liked.filterNot { it.id == track.id } else liked + track
    }
}

@Composable
private fun HomeContent(
    results: List<VeluneTrack>,
    liked: List<VeluneTrack>,
    loading: Boolean,
    errorText: String,
    onSearchOpen: () -> Unit,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit
) {
    Column(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Made for your listening", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onSearchOpen) { Text("Search") }
        }
        if (liked.isNotEmpty()) {
            Text("Liked recently", fontSize = 12.sp, color = Color(0xFFA3A4AC))
            TrackList(liked.take(4), liked, onPlay, onLike, onAdd, "Your liked tracks will appear here")
        } else if (results.isNotEmpty()) {
            Text("Recent results", fontSize = 12.sp, color = Color(0xFFA3A4AC))
            TrackList(results.take(5), liked, onPlay, onLike, onAdd, "Search for music to get started")
        } else {
            EmptyState(if (loading) "Loading music…" else if (errorText.isNotBlank()) errorText else "Search for a song, artist or album to get started")
        }
    }
}

@Composable
private fun SearchContent(
    results: List<VeluneTrack>,
    loading: Boolean,
    errorText: String,
    onSearch: (String) -> Unit,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: (VeluneTrack) -> Unit
) {
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Songs, artists, albums") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query.trim()) }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.White,
                unfocusedBorderColor = Color(0xFF393A40),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedPlaceholderColor = Color(0xFFA3A4AC),
                unfocusedPlaceholderColor = Color(0xFFA3A4AC)
            ),
            trailingIcon = {
                IconButton(onClick = { if (query.isNotBlank()) onSearch(query.trim()) }, enabled = query.isNotBlank()) {
                    Icon(Icons.Default.Search, "Search")
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        when {
            loading -> Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
            errorText.isNotBlank() -> EmptyState(errorText)
            results.isEmpty() -> EmptyState("Search the online music catalogue")
            else -> TrackList(results, emptyList(), onPlay, onLike, onAdd, "No tracks found")
        }
    }
}

@Composable
private fun PlaylistContent(
    playlists: List<String>,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit
) {
    Column(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your playlists", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onCreate) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(4.dp))
                Text("New")
            }
        }
        if (playlists.isEmpty()) {
            EmptyState("Create a playlist to organize your music")
        } else {
            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(playlists, key = { it }) { name ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(name) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF25262C)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.QueueMusic, null, tint = Color(0xFFA3A4AC))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(name, modifier = Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Icon(Icons.Default.ChevronRight, null, tint = Color(0xFFA3A4AC))
                    }
                    HorizontalDivider(color = Color(0xFF292A30))
                }
            }
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<VeluneTrack>,
    liked: List<VeluneTrack>,
    onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit,
    onAdd: ((VeluneTrack) -> Unit)? = null,
    emptyMessage: String = "No tracks yet"
) {
    if (tracks.isEmpty()) {
        EmptyState(emptyMessage)
        return
    }
    LazyColumn(Modifier.heightIn(max = 340.dp)) {
        items(tracks, key = { it.id }) { track ->
            val isLiked = liked.any { it.id == track.id }
            Row(
                Modifier.fillMaxWidth().clickable { onPlay(track) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF25262C)), contentAlignment = Alignment.Center) {
                    if (track.thumbnail.isNotBlank()) {
                        AsyncImage(track.thumbnail, "Album artwork", modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Default.MusicNote, null, tint = Color(0xFFA3A4AC))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.subtitle.ifBlank { track.kind }, fontSize = 11.sp, color = Color(0xFFA3A4AC), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onLike(track) }, modifier = Modifier.size(38.dp)) {
                    Icon(if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (isLiked) Color(0xFFFF6B83) else Color(0xFFA3A4AC), modifier = Modifier.size(19.dp))
                }
                if (onAdd != null) IconButton(onClick = { onAdd(track) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.PlaylistAdd, "Add to playlist", tint = Color(0xFFA3A4AC), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onPlay(track) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.PlayArrow, "Play", tint = Color.White)
                }
            }
            HorizontalDivider(color = Color(0xFF292A30))
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 90.dp).padding(14.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Color(0xFFA3A4AC), fontSize = 12.sp)
    }
}
