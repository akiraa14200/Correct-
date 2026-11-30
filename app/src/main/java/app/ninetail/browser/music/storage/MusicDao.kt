package app.ninetail.browser.music.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MusicDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTrack(track: MusicTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTracks(tracks: List<MusicTrackEntity>)

    @Query("DELETE FROM music_tracks WHERE trackId = :trackId AND collectionType = 'liked'")
    suspend fun removeLike(trackId: String)

    @Query("SELECT * FROM music_tracks WHERE collectionType = 'liked' ORDER BY addedAt DESC")
    fun observeLiked(): Flow<List<MusicTrackEntity>>

    @Query("SELECT * FROM music_tracks WHERE collectionType = 'playlist' AND collectionName = :name ORDER BY position ASC")
    fun observePlaylist(name: String): Flow<List<MusicTrackEntity>>

    @Query("SELECT DISTINCT collectionName FROM music_tracks WHERE collectionType = 'playlist' ORDER BY collectionName COLLATE NOCASE")
    fun observePlaylistNames(): Flow<List<String>>

    @Query("DELETE FROM music_tracks WHERE collectionType = 'playlist' AND collectionName = :name")
    suspend fun deletePlaylist(name: String)

    @Query("DELETE FROM music_tracks WHERE collectionType = 'playlist' AND collectionName = :name AND trackId = :trackId")
    suspend fun removeFromPlaylist(name: String, trackId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM music_tracks WHERE collectionType = 'liked' AND trackId = :trackId)")
    suspend fun isLiked(trackId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM music_tracks WHERE collectionType = 'playlist' AND collectionName = :name AND trackId = :trackId)")
    suspend fun isInPlaylist(name: String, trackId: String): Boolean
}
