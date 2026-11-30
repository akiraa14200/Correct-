/*
 * 9tail local music library schema.
 * GPL-3.0 attribution for the playback integration remains in the service.
 */
package app.ninetail.browser.music.storage

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "music_tracks",
    primaryKeys = ["trackId", "collectionType", "collectionName"],
    indices = [Index(value = ["collectionType", "collectionName", "position"])]
)
data class MusicTrackEntity(
    val trackId: String,
    val collectionType: String,
    val collectionName: String = "",
    val title: String,
    val artist: String,
    val thumbnail: String,
    val kind: String = "SONG",
    val position: Int = 0,
    val addedAt: Long = System.currentTimeMillis()
)
