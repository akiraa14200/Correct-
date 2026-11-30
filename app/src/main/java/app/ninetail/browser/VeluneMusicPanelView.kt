/*
 * Velune-inspired embedded music panel for 9tail.
 * UI components adapted from Velune by Nikhil Vishwakarma.
 * Upstream: https://github.com/nikhilvishwakarma00/Velune
 * License: GPL-3.0. Preserve this notice in redistributed builds.
 */
package app.ninetail.browser

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.AbstractComposeView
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
        val bg = Color(0xF21A202D)
        val surface = Color(0xD92B3445)
        val accent = Color(0xFF9CC8FF)
        MaterialTheme(
            colorScheme = darkColorScheme(
                background = Color(0xFF111722),
                surface = Color(0xFF202A39),
                surfaceVariant = Color(0xFF2B3445),
                primary = accent,
                onPrimary = Color(0xFF102033),
                onSurface = Color(0xFFF4F6FA),
                onSurfaceVariant = Color(0xFFADB9CB)
            )
        ) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xF5283448), bg, Color(0xF2141B27))))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                    .heightIn(max = if (expandedPlayer) 820.dp else 535.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MusicNote, null, tint = accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Velune", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { closeListener?.onAction() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, "Close", tint = Color.White.copy(alpha = .8f))
                    }
                }

                // Port of Velune's GlassMiniPlayer / NewMiniPlayerContent geometry:
                // 64dp glass pill, circular play control, animated track labels and like action.
                val activeTrack = currentTrack
                val currentLiked = activeTrack != null && liked.any { it.id == activeTrack.id }
                Row(
                    Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(32.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xCC34445B), Color(0xCC202A39))))
                        .border(1.dp, accent.copy(alpha = .48f), RoundedCornerShape(32.dp))
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(48.dp).border(2.dp, accent.copy(alpha = .42f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(Color.White.copy(alpha = .075f))
                                .clickable {
                                    isPlaying = !isPlaying
                                    playPauseListener?.onAction()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (isPlaying) "Pause" else "Play",
                                tint = Color.White, modifier = Modifier.size(25.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                        Text(activeTrack?.title ?: "Nothing playing", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(activeTrack?.subtitle ?: "Search and play online music", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFFADB9CB), fontSize = 11.sp)
                    }
                    IconButton(
                        onClick = {
                            activeTrack?.let { track ->
                                likeListener?.onTrack(track)
                            }
                        },
                        modifier = Modifier.size(44.dp),
                        enabled = activeTrack != null
                    ) {
                        Icon(
                            if (currentLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            if (currentLiked) "Unlike" else "Like",
                            tint = if (currentLiked) Color(0xFFFF7893) else Color(0xFFADB9CB),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { expandedPlayer = !expandedPlayer }) {
                        Text(if (expandedPlayer) "Collapse player" else "Open full player", color = accent)
                        Icon(if (expandedPlayer) Icons.Default.ExpandMore else Icons.Default.ExpandLess, null, tint = accent)
                    }
                }
                if (expandedPlayer) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { shuffleListener?.onAction() }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = accent) }
                        IconButton(onClick = { previousListener?.onAction() }) { Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(30.dp)) }
                        IconButton(onClick = { playPauseListener?.onAction() }) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = accent, modifier = Modifier.size(38.dp))
                        }
                        IconButton(onClick = { nextListener?.onAction() }) { Icon(Icons.Default.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(30.dp)) }
                        IconButton(onClick = { repeatListener?.onAction() }) { Icon(Icons.Default.Repeat, "Repeat", tint = accent) }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = .055f)).padding(4.dp)) {
                    listOf("Search", "Liked", "Playlists").forEachIndexed { index, label ->
                        val selected = activeTab == index
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (selected) Color(0xFF34465F) else Color.Transparent)
                                .clickable { activeTab = index }.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                when (index) { 0 -> Icons.Default.Search; 1 -> Icons.Default.Favorite; else -> Icons.Default.PlaylistPlay },
                                null, tint = if (selected) accent else Color(0xFFADB9CB), modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(label, fontSize = 12.sp, color = if (selected) Color.White else Color(0xFFADB9CB), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                when (activeTab) {
                    0 -> SearchContent(
                        results = results, loading = loading, errorText = errorText,
                        onSearch = { query -> loading = true; errorText = ""; searchListener?.onSearch(query) },
                        onPlay = { playListener?.onTrack(it); currentTrack = it },
                        onLike = { likeListener?.onTrack(it); liked = if (liked.any { row -> row.id == it.id }) liked.filterNot { row -> row.id == it.id } else liked + it },
                        onAdd = { addListener?.onTrack(it) }
                    )
                    1 -> TrackList(liked, accent, onPlay = { playListener?.onTrack(it); currentTrack = it }, onLike = { likeListener?.onTrack(it); liked = liked.filterNot { row -> row.id == it.id } })
                    else -> {
                        if (playlists.isEmpty()) EmptyState("Your playlists will appear here")
                        else LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(playlists) { name ->
                                Row(Modifier.fillMaxWidth().clickable { playlistListener?.onPlaylist(name) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.LibraryMusic, null, tint = accent)
                                    Spacer(Modifier.width(12.dp))
                                    Text(name, color = Color.White, fontSize = 14.sp)
                                }
                                HorizontalDivider(color = Color.White.copy(alpha = .07f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchContent(
    results: List<VeluneTrack>, loading: Boolean, errorText: String,
    onSearch: (String) -> Unit, onPlay: (VeluneTrack) -> Unit,
    onLike: (VeluneTrack) -> Unit, onAdd: (VeluneTrack) -> Unit
) {
    var query by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f),
            placeholder = { Text("Songs, artists, albums") }, singleLine = true,
            shape = RoundedCornerShape(16.dp), textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query.trim()) }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFF9CC8FF), unfocusedBorderColor = Color.White.copy(alpha = .14f),
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedPlaceholderColor = Color(0xFFADB9CB), unfocusedPlaceholderColor = Color(0xFFADB9CB)
            )
        )
        Spacer(Modifier.width(7.dp))
        FilledIconButton(onClick = { if (query.isNotBlank()) onSearch(query.trim()) }, enabled = query.isNotBlank()) {
            Icon(Icons.Default.Search, "Search")
        }
    }
    Spacer(Modifier.height(8.dp))
    when {
        loading -> Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFF9CC8FF)) }
        errorText.isNotBlank() -> EmptyState(errorText)
        results.isEmpty() -> EmptyState("Search the online music catalogue")
        else -> TrackList(results, Color(0xFF9CC8FF), onPlay, onLike, onAdd)
    }
}

@Composable
private fun TrackList(
    tracks: List<VeluneTrack>, accent: Color,
    onPlay: (VeluneTrack) -> Unit, onLike: (VeluneTrack) -> Unit,
    onAdd: ((VeluneTrack) -> Unit)? = null
) {
    LazyColumn(Modifier.heightIn(max = 285.dp)) {
        items(tracks, key = { it.id }) { track ->
            Row(
                Modifier.fillMaxWidth().clickable { onPlay(track) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2B3445)), contentAlignment = Alignment.Center) {
                    if (track.thumbnail.isNotBlank()) AsyncImage(track.thumbnail, null, modifier = Modifier.fillMaxSize())
                    else Icon(Icons.Default.MusicNote, null, tint = accent)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.subtitle.ifBlank { track.kind }, color = Color(0xFFADB9CB), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onLike(track) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.FavoriteBorder, "Like", tint = Color(0xFFADB9CB), modifier = Modifier.size(19.dp))
                }
                if (onAdd != null) IconButton(onClick = { onAdd(track) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.PlaylistPlay, "Add to playlist", tint = Color(0xFFADB9CB), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onPlay(track) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.PlayArrow, "Play", tint = accent)
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = .06f))
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(12.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Color(0xFFADB9CB), fontSize = 12.sp)
    }
}
