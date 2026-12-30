package com.korndog.ghostreader

import android.media.MediaMetadataRetriever
import android.content.ComponentName
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import java.io.File

private val purple = Color(0xFFB784FF)
private data class AudioMetadata(val title: String, val author: String, val cover: android.graphics.Bitmap?)
private fun audioMetadata(file: File): AudioMetadata {
 val reader = MediaMetadataRetriever()
 return try {
  reader.setDataSource(file.absolutePath)
  val name = file.nameWithoutExtension.replace(Regex("^\\d+_"), "").replace('_', ' ')
  val title = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: name
  val author = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
   ?: reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
   ?: "YOUR AUDIOBOOK"
  val cover = reader.embeddedPicture?.takeIf { it.size < 8_000_000 }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
  AudioMetadata(title, author, cover)
 } catch (_: Exception) {
  AudioMetadata(file.nameWithoutExtension.replace(Regex("^\\d+_"), "").replace('_', ' '), "YOUR AUDIOBOOK", null)
 } finally { runCatching { reader.release() } }
}

/** GhostReader listening room. Local playback with persistent position. */
@Composable
internal fun AudioBookPlayer(file: File, savedPosition: Int, onProgress: (Int) -> Unit, onClose: () -> Unit) {
 val meta = remember(file.absolutePath) { audioMetadata(file) }
 val shelfMeta = remember(file.absolutePath) { runCatching { readShelfAudioMetadata(file) }.getOrNull() }
 val displayTitle = shelfMeta?.title?.takeIf { it.isNotBlank() } ?: meta.title
 val displayAuthor = shelfMeta?.author?.takeIf { it.isNotBlank() } ?: meta.author
 val context = LocalContext.current
 androidx.activity.compose.BackHandler { onClose() }
 // Match the shelf's per-file manual artwork before embedded or online covers.
 val manualCover = remember(file.absolutePath) {
  val digest = java.security.MessageDigest.getInstance("SHA-256")
   .digest(("audio:" + file.absolutePath).toByteArray(Charsets.UTF_8))
   .joinToString("") { "%02x".format(it) }
  runCatching { BitmapFactory.decodeFile(File(File(context.filesDir, "manual_covers"), "$digest.jpg").absolutePath) }.getOrNull()
 }
 // Automatic artwork is only a fallback when neither manual nor embedded art exists.
 var fetchedCover by remember(file.absolutePath) { mutableStateOf<android.graphics.Bitmap?>(null) }
 LaunchedEffect(file.absolutePath) {
  if (manualCover == null && shelfMeta?.cover == null && meta.cover == null) fetchedCover = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { CoverStore.fetch(context, displayTitle, displayAuthor.takeUnless { it == "YOUR AUDIOBOOK" }.orEmpty()) }.getOrNull() }
 }
 val coverArt = manualCover ?: shelfMeta?.cover ?: meta.cover ?: fetchedCover
 var player by remember(file.absolutePath) { mutableStateOf<MediaController?>(null) }
 var playing by remember(file.absolutePath) { mutableStateOf(false) }
 var position by remember(file.absolutePath) { mutableIntStateOf(savedPosition) }
 var duration by remember(file.absolutePath) { mutableIntStateOf(0) }
 var failure by remember(file.absolutePath) { mutableStateOf<String?>(null) }
 var speed by remember(file.absolutePath) { mutableFloatStateOf(1f) }
 var sleepMinutes by remember(file.absolutePath) { mutableIntStateOf(0) }
 var sleepUntil by remember(file.absolutePath) { mutableLongStateOf(0L) }
 DisposableEffect(file.absolutePath) {
  val token = SessionToken(context, ComponentName(context, GhostAudioService::class.java))
  val future = MediaController.Builder(context, token).buildAsync()
  var disposed = false
  future.addListener({
   if (!disposed) {
    runCatching {
     val controller = future.get()
     val uri = android.net.Uri.fromFile(file)
     val sameFile = controller.currentMediaItem?.localConfiguration?.uri == uri
     if (!sameFile) {
      controller.setMediaItem(MediaItem.Builder().setUri(uri).setMediaMetadata(
       MediaMetadata.Builder().setTitle(displayTitle).setArtist(displayAuthor).build()
      ).build())
      controller.prepare()
      controller.seekTo(savedPosition.toLong().coerceAtLeast(0))
     } else if (!controller.isPlaying && Math.abs(controller.currentPosition - savedPosition) > 2000) {
      // The audio service already holds this book (paused) at a different place, for example 0:00 while a newer spot was
      // just picked up from the other device. Jump to the saved spot instead of ignoring it. A book that is playing is left alone.
      controller.seekTo(savedPosition.toLong().coerceAtLeast(0))
     }
     // The player can report an old place for a moment after connecting, so check once more and jump to the saved spot.
     Handler(Looper.getMainLooper()).postDelayed({
      runCatching { if (!disposed && !controller.isPlaying && Math.abs(controller.currentPosition - savedPosition) > 2000) controller.seekTo(savedPosition.toLong().coerceAtLeast(0)) }
     }, 1500)
     player = controller
     duration = controller.duration.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
     position = controller.currentPosition.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
     playing = controller.isPlaying
    }.onFailure { failure = it.message ?: "Cannot connect to audio service" }
   }
  }, ContextCompat.getMainExecutor(context))
  val handler = Handler(Looper.getMainLooper())
  val tick = object : Runnable {
   override fun run() {
    player?.let { p ->
     runCatching {
      position = p.currentPosition.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
      duration = p.duration.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
      playing = p.isPlaying
      if (p.isPlaying) onProgress(position)
      if (sleepUntil > 0 && System.currentTimeMillis() >= sleepUntil) {
       p.pause()
       playing = false
       sleepUntil = 0L
       sleepMinutes = 0
       onProgress(position)
      }
     }
    }
    handler.postDelayed(this, 1000)
   }
  }
  handler.post(tick)
  onDispose {
   disposed = true
   handler.removeCallbacks(tick)
   runCatching { player?.let { onProgress(it.currentPosition.toInt()) } }
   MediaController.releaseFuture(future)
   player = null
  }
 }
 val p = ghostLook.palette
 val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
 // One small sample of the actual cover provides a subtle ambient tint. No new image loads.
 val ambient = remember(coverArt, p.id) {
  runCatching {
   if (coverArt == null) p.raised else {
    val pixel = coverArt.getPixel(coverArt.width / 2, coverArt.height / 3)
    lerp(p.raised, Color(pixel), 0.16f)
   }
  }.getOrDefault(p.raised)
 }
 var detailsOpen by remember(file.absolutePath) { mutableStateOf(false) }
 var marksOpen by remember(file.absolutePath) { mutableStateOf(false) }
 val markPrefs = remember { context.getSharedPreferences("ghostreader_audio_bookmarks_v1", 0) }
 val markKey = remember(file.absolutePath) {
  java.security.MessageDigest.getInstance("SHA-256").digest(file.absolutePath.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
 }
 var marks by remember(markKey) {
  mutableStateOf(markPrefs.getString(markKey, "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.distinct().sorted())
 }
 fun saveMarks(values: List<Int>) {
  marks = values.distinct().sorted()
  markPrefs.edit().putString(markKey, marks.joinToString(",")).apply()
 }
 Column(
  Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.bg, ambient, p.bg, p.bg))).verticalScroll(rememberScrollState()),
  horizontalAlignment = Alignment.CenterHorizontally
 ) {
  Column(Modifier.widthIn(max = 510.dp).fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
   Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
    Row(Modifier.heightIn(min = 45.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClose).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
     GhostIcon(GhostGlyph.BACK, p.text, 21.dp)
     Spacer(Modifier.width(7.dp))
     Text("Library", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    Text("Now listening", color = p.accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
   }
   Spacer(Modifier.height(12.dp))
   Box(
    Modifier.widthIn(max = 345.dp).fillMaxWidth().aspectRatio(1f)
     .clip(RoundedCornerShape(13.dp)).background(p.surface)
     .border(1.dp, p.accent.copy(alpha = .65f), RoundedCornerShape(13.dp)),
    contentAlignment = Alignment.Center
   ) {
    if (coverArt != null) Image(coverArt.asImageBitmap(), contentDescription = "Audiobook cover", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
     GhostIcon(GhostGlyph.LIBRARY, p.accent, 54.dp, "audio")
     Spacer(Modifier.height(12.dp))
     Text("Audiobook", color = p.muted, style = MaterialTheme.typography.titleMedium)
    }
   }
   Spacer(Modifier.height(20.dp))
   Text(displayTitle, color = p.text, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
   if (displayAuthor.isNotBlank() && displayAuthor != "YOUR AUDIOBOOK") {
    Spacer(Modifier.height(5.dp))
    Text(displayAuthor, color = p.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
   }
   if (duration > 0) {
    Spacer(Modifier.height(11.dp))
    Text("${(fraction * 100).toInt()}% complete", color = p.accent, style = MaterialTheme.typography.labelLarge)
   }
   Spacer(Modifier.height(7.dp))
   if (failure != null) Text("Playback error: $failure", color = Color(0xFFFF9999))
   Slider(
    value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
    onValueChange = { position = it.toInt() },
    onValueChangeFinished = { player?.seekTo(position.toLong()); onProgress(position) },
    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
    enabled = player != null && duration > 0,
    colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.line),
    modifier = Modifier.fillMaxWidth()
   )
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(formatAudioTime(position), color = p.text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    Text("-" + formatAudioTime((duration - position).coerceAtLeast(0)), color = p.muted, style = MaterialTheme.typography.bodySmall)
   }
   Spacer(Modifier.height(18.dp))
   Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
    GhostSkipButton(15, true, player != null) { player?.let { position = (it.currentPosition - 15000L).coerceAtLeast(0).toInt(); it.seekTo(position.toLong()); onProgress(position) } }
    Box(
     Modifier.size(83.dp).clip(CircleShape)
      .background(Brush.linearGradient(listOf(p.accent, p.hot)))
      .border(1.5.dp, p.accent, CircleShape)
      .semantics { contentDescription = if (playing) "Pause" else "Play" }
      .clickable(enabled = player != null, role = Role.Button) { player?.let { if (it.isPlaying) { it.pause(); playing = false; onProgress(it.currentPosition.toInt()) } else { it.play(); playing = true } } },
     contentAlignment = Alignment.Center
    ) { GhostIcon(if (playing) GhostGlyph.PAUSE else GhostGlyph.PLAY, p.onAccent, 36.dp) }
    GhostSkipButton(30, false, player != null) { player?.let { position = (it.currentPosition + 30000L).coerceAtMost(duration.toLong()).toInt(); it.seekTo(position.toLong()); onProgress(position) } }
   }
   Spacer(Modifier.height(23.dp))
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    GhostPlayerTool(Modifier.weight(1f), "Speed", value = "${speed}×") {
     speed = when (speed) { 0.75f -> 1f; 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 0.75f }
     runCatching { player?.setPlaybackSpeed(speed) }
    }
    GhostPlayerTool(Modifier.weight(1f), "Details", glyph = GhostGlyph.LIBRARY) { detailsOpen = true }
    GhostPlayerTool(Modifier.weight(1f), if (sleepMinutes == 0) "Sleep" else "${sleepMinutes} min", glyph = GhostGlyph.MOON, active = sleepMinutes > 0) {
     sleepMinutes = when (sleepMinutes) { 0 -> 15; 15 -> 30; 30 -> 60; else -> 0 }
     sleepUntil = if (sleepMinutes == 0) 0L else System.currentTimeMillis() + sleepMinutes * 60_000L
    }
    GhostPlayerTool(Modifier.weight(1f), "Bookmark", glyph = GhostGlyph.BOOKMARK, active = marks.isNotEmpty()) { marksOpen = true }
   }
   Spacer(Modifier.height(20.dp))
  }
 }
 if (detailsOpen) {
  AlertDialog(onDismissRequest = { detailsOpen = false }, title = { Text(displayTitle) }, text = {
   Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (displayAuthor.isNotBlank() && displayAuthor != "YOUR AUDIOBOOK") Text(displayAuthor, color = p.muted)
    Text("Total duration: " + if (duration > 0) formatAudioTime(duration) else "Unavailable")
    Text("Current position: " + formatAudioTime(position))
    Text("File: " + file.extension.uppercase())
   }
  }, confirmButton = { TextButton(onClick = { detailsOpen = false }) { Text("Done") } })
 }
 if (marksOpen) {
  AlertDialog(onDismissRequest = { marksOpen = false }, title = { Text("Audiobook bookmarks") }, text = {
   Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (marks.isEmpty()) Text("Save a moment to return to later.", color = p.muted)
    else LazyColumn(Modifier.heightIn(max = 258.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
     items(marks, key = { it }) { mark ->
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
       TextButton(modifier = Modifier.weight(1f), enabled = player != null,
        onClick = { val target = if (duration > 0) mark.coerceAtMost(duration) else mark; position = target; player?.seekTo(target.toLong()); onProgress(target); marksOpen = false }) {
        Text(formatAudioTime(mark))
       }
       TextButton(onClick = { saveMarks(marks.filterNot { it == mark }) }) { Text("Remove") }
      }
     }
    }
   }
  }, confirmButton = {
   TextButton(enabled = player != null && duration > 0, onClick = {
    val target = player?.currentPosition?.coerceIn(0L, duration.toLong())?.toInt() ?: position
    saveMarks(marks + target)
    marksOpen = false
   }) { Text("Save current position") }
  }, dismissButton = { TextButton(onClick = { marksOpen = false }) { Text("Close") } })
 }
}

@Composable
private fun GhostSkipButton(seconds: Int, rewind: Boolean, enabled: Boolean, onClick: () -> Unit) {
 val p = ghostLook.palette
 Column(Modifier.size(61.dp).clip(CircleShape).border(1.dp, p.line, CircleShape)
  .semantics { contentDescription = if (rewind) "Replay $seconds seconds" else "Forward $seconds seconds" }
  .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
  horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
  GhostIcon(if (rewind) GhostGlyph.REPLAY else GhostGlyph.FORWARD, if(enabled) p.text else p.muted, 22.dp)
  Text(seconds.toString(), color = p.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
 }
}

@Composable
private fun GhostPlayerTool(modifier: Modifier, label: String, value: String? = null, glyph: GhostGlyph? = null, active: Boolean = false, onClick: () -> Unit) {
 val p = ghostLook.palette
 Column(modifier.heightIn(min = 65.dp).clip(RoundedCornerShape(10.dp)).background(p.surface)
  .border(1.dp, if (active) p.accent else p.line, RoundedCornerShape(10.dp))
  .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 3.dp, vertical = 10.dp),
  horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
  if (glyph != null) GhostIcon(glyph, if(active) p.accent else p.text, 24.dp, "classic")
  else if (value != null) Text(value, color = p.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
  Text(label, color = if(active) p.accent else p.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
 }
}

private fun formatAudioTime(ms: Int): String {
 val seconds = ms.coerceAtLeast(0) / 1000
 return "%d:%02d:%02d".format(seconds / 3600, (seconds / 60) % 60, seconds % 60)
}
