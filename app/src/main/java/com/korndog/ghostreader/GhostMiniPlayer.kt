package com.korndog.ghostreader

import android.content.ComponentName
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private data class GhostMiniState(val path: String, val title: String, val artist: String, val playing: Boolean, val progress: Float?)

/**
 * A view onto the existing MediaSession, only composed after an audiobook has been opened.
 * It does not set media items, seek, prepare, stop, or change progress storage.
 */
@Composable
internal fun GhostMiniPlayer(files: List<File>, onOpen: (File) -> Unit) {
    val context = LocalContext.current
    val p = ghostLook.palette
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var snapshot by remember { mutableStateOf<GhostMiniState?>(null) }
    DisposableEffect(context) {
        var disposed = false
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, GhostAudioService::class.java))).buildAsync()
        future.addListener({
            if (!disposed) runCatching { controller = future.get() }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            MediaController.releaseFuture(future)
        }
    }
    LaunchedEffect(controller) {
        val c = controller ?: return@LaunchedEffect
        while(true) {
            snapshot = runCatching {
                val uri = c.currentMediaItem?.localConfiguration?.uri
                val path = uri?.takeIf { it.scheme == "file" }?.path
                if (path.isNullOrBlank() || c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) null
                else GhostMiniState(path, c.mediaMetadata.title?.toString().orEmpty(),
                    c.mediaMetadata.artist?.toString().orEmpty(), c.isPlaying,
                    if (c.duration > 0L) (c.currentPosition.toFloat() / c.duration).coerceIn(0f,1f) else null)
            }.getOrNull()
            delay(800L)
        }
    }
    val now = snapshot ?: return
    val file = files.firstOrNull { it.absolutePath == now.path } ?: return
    val meta by produceState<android.graphics.Bitmap?>(null, file.absolutePath) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(("audio:" + file.absolutePath).toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                val manual = File(File(context.filesDir, "manual_covers"), "$digest.jpg")
                if (manual.isFile) android.graphics.BitmapFactory.decodeFile(manual.absolutePath,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = 3 }) ?: readShelfAudioMetadata(file).cover
                else readShelfAudioMetadata(file).cover
            }.getOrNull()
        }
    }
    val title = now.title.ifBlank { file.nameWithoutExtension.replace(Regex("^\\d+_"), "").replace('_', ' ') }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)
        .clip(RoundedCornerShape(12.dp)).background(p.raised)
        .border(1.dp, p.line, RoundedCornerShape(12.dp))) {
        if (now.progress != null) {
            LinearProgressIndicator(progress = { now.progress }, modifier = Modifier.fillMaxWidth().height(2.dp), color = p.accent, trackColor = p.line)
        }
        Row(Modifier.fillMaxWidth().padding(7.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(role = Role.Button) { onOpen(file) }, verticalAlignment = Alignment.CenterVertically) {
                ShelfCover(meta, title, now.artist, Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)), fit = true)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (now.playing) "Now listening" else "Paused", color = p.muted, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(48.dp).clip(CircleShape).background(p.accent)
                .semantics { contentDescription = if (now.playing) "Pause audiobook" else "Play audiobook" }
                .clickable(role = Role.Button) {
                    controller?.let { c -> runCatching { if (c.isPlaying) c.pause() else c.play() } }
                }, contentAlignment = Alignment.Center) {
                GhostIcon(if (now.playing) GhostGlyph.PAUSE else GhostGlyph.PLAY, p.onAccent, 21.dp)
            }
        }
    }
}
