package app.spine.player.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** A picture the user put behind a song or a whole album on Now playing. */
data class Backdrop(val file: File, val forAlbum: Boolean, val dim: Float)

/**
 * The user's own pictures behind songs and albums. Each chosen picture is copied into the
 * app's own storage, made no larger than a screen needs, so it stays even if the original
 * is deleted, and never leaves the phone.
 */
class Backdrops private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("backdrops", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "backdrops")

    private val _changes = MutableStateFlow(0)

    /** Goes up on every change, so whatever shows a picture looks again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** The picture for this song: its own if it has one, else its album's. */
    fun find(songId: Long?, albumId: Long?): Backdrop? {
        songId?.let { id -> load(songKey(id), forAlbum = false)?.let { return it } }
        albumId?.let { id -> load(albumKey(id), forAlbum = true)?.let { return it } }
        return null
    }

    private fun load(key: String, forAlbum: Boolean): Backdrop? {
        val name = prefs.getString(key, null) ?: return null
        val file = File(folder, name)
        if (!file.exists()) return null
        return Backdrop(file, forAlbum, prefs.getFloat("$key:dim", DEFAULT_DIM))
    }

    /** Copies the picture at [uri] in and puts it behind the song, or its whole album. */
    suspend fun choose(context: Context, uri: Uri, songId: Long, albumId: Long?, forAlbum: Boolean): Boolean {
        val name = withContext(Dispatchers.IO) {
            runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val longest = max(info.size.width, info.size.height)
                    if (longest > MAX_SIDE) {
                        val scale = MAX_SIDE.toFloat() / longest
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                folder.mkdirs()
                val name = "${UUID.randomUUID()}.jpg"
                File(folder, name).outputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
                }
                bitmap.recycle()
                name
            }.getOrNull()
        } ?: return false
        val key = if (forAlbum && albumId != null) albumKey(albumId) else songKey(songId)
        val dim = prefs.getFloat("$key:dim", DEFAULT_DIM)
        drop(key)
        prefs.edit { putString(key, name).putFloat("$key:dim", dim) }
        _changes.value++
        return true
    }

    /** Moves the picture showing for this song between the song alone and its whole album. */
    fun setForAlbum(songId: Long, albumId: Long?, forAlbum: Boolean) {
        val current = find(songId, albumId) ?: return
        if (albumId == null || current.forAlbum == forAlbum) return
        val from = if (current.forAlbum) albumKey(albumId) else songKey(songId)
        val to = if (forAlbum) albumKey(albumId) else songKey(songId)
        drop(to)
        prefs.edit {
            putString(to, current.file.name).putFloat("$to:dim", current.dim)
            remove(from).remove("$from:dim")
        }
        _changes.value++
    }

    fun setDim(songId: Long, albumId: Long?, dim: Float) {
        val current = find(songId, albumId) ?: return
        val key = if (current.forAlbum && albumId != null) albumKey(albumId) else songKey(songId)
        prefs.edit { putFloat("$key:dim", dim) }
        _changes.value++
    }

    /** Takes away the picture showing for this song, and deletes the copy. */
    fun remove(songId: Long, albumId: Long?) {
        val current = find(songId, albumId) ?: return
        val key = if (current.forAlbum && albumId != null) albumKey(albumId) else songKey(songId)
        drop(key)
        _changes.value++
    }

    private fun drop(key: String) {
        prefs.getString(key, null)?.let { File(folder, it).delete() }
        prefs.edit { remove(key).remove("$key:dim") }
    }

    private fun songKey(id: Long) = "song:$id"
    private fun albumKey(id: Long) = "album:$id"

    companion object {
        const val DEFAULT_DIM = 0.45f

        /** Big enough for the sharpest phone screens, small enough to load at once. */
        private const val MAX_SIDE = 2400

        @Volatile
        private var instance: Backdrops? = null

        fun get(context: Context): Backdrops =
            instance ?: synchronized(this) {
                instance ?: Backdrops(context.applicationContext).also { instance = it }
            }
    }
}

/** The picture in [file], loaded off the main thread; null until it is ready, or with no file. */
@Composable
fun rememberBackdropImage(file: File?): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, file) {
        value = if (file == null) null else withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
        }
    }

/** Draws [image] over the whole area, cut to fill it, then darkens it by [dim]. */
fun DrawScope.drawBackdrop(image: ImageBitmap, dim: Float) {
    val scale = max(size.width / image.width, size.height / image.height)
    val shownWidth = (size.width / scale).roundToInt().coerceAtMost(image.width)
    val shownHeight = (size.height / scale).roundToInt().coerceAtMost(image.height)
    drawImage(
        image = image,
        srcOffset = IntOffset((image.width - shownWidth) / 2, (image.height - shownHeight) / 2),
        srcSize = IntSize(shownWidth, shownHeight),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    )
    drawRect(Color.Black.copy(alpha = dim), Offset.Zero, size)
}
