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
 val ink = Color(0xFF101017)
 val muted = Color(0xFFB1ACBD)
 val surface = Color(0xFF1D1B27)
 val outline = Color(0xFF363340)
 val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
 Column(
  Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
  horizontalAlignment = Alignment.CenterHorizontally
 ) {
  Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
   Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
    TextButton(onClick = onClose, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 6.dp)) {
     Text("‹  Library", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
    Text("Now listening", color = muted, style = MaterialTheme.typography.labelLarge)
   }
   Spacer(Modifier.height(12.dp))
   Box(
    Modifier.widthIn(max = 340.dp).fillMaxWidth(0.92f).aspectRatio(1f)
     .clip(RoundedCornerShape(14.dp)).background(surface),
    contentAlignment = Alignment.Center
   ) {
    if (coverArt != null) Image(coverArt.asImageBitmap(), contentDescription = "Audiobook cover", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
     Text("GHOSTREADER", color = purple, fontSize = 24.sp, fontWeight = FontWeight.Bold)
     Spacer(Modifier.height(12.dp))
     Text("Audiobook", color = muted, style = MaterialTheme.typography.bodyMedium)
    }
   }
   Spacer(Modifier.height(23.dp))
   Text(displayTitle, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
   if (displayAuthor.isNotBlank() && displayAuthor != "YOUR AUDIOBOOK") {
    Spacer(Modifier.height(5.dp))
    Text(displayAuthor, color = muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
   }
   Spacer(Modifier.height(20.dp))
   if (failure != null) Text("Playback error: $failure", color = Color(0xFFFF9999))
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text("Progress", color = muted, style = MaterialTheme.typography.labelMedium)
    if (duration > 0) Text("${(fraction * 100).toInt()}% complete", color = purple, style = MaterialTheme.typography.labelMedium)
   }
   Slider(
    value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
    onValueChange = { position = it.toInt() },
    onValueChangeFinished = { player?.seekTo(position.toLong()); onProgress(position) },
    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
    enabled = player != null && duration > 0,
    colors = SliderDefaults.colors(thumbColor = purple, activeTrackColor = purple, inactiveTrackColor = outline),
    modifier = Modifier.fillMaxWidth()
   )
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(formatAudioTime(position), color = Color.White, style = MaterialTheme.typography.bodySmall)
    Text("-" + formatAudioTime((duration - position).coerceAtLeast(0)), color = muted, style = MaterialTheme.typography.bodySmall)
   }
   Spacer(Modifier.height(22.dp))
   Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
    OutlinedButton(
     modifier = Modifier.size(60.dp).semantics { contentDescription = "Replay 15 seconds" },
     shape = CircleShape, contentPadding = PaddingValues(0.dp),
     enabled = player != null,
     onClick = { player?.let { position = (it.currentPosition - 15000L).coerceAtLeast(0).toInt(); it.seekTo(position.toLong()); onProgress(position) } }
    ) { Text("↶ 15", color = Color.White, fontSize = 16.sp) }
    Button(
     enabled = player != null,
     modifier = Modifier.size(80.dp).semantics { contentDescription = if (playing) "Pause" else "Play" },
     shape = CircleShape, contentPadding = PaddingValues(0.dp),
     onClick = { player?.let { if (it.isPlaying) { it.pause(); playing = false; onProgress(it.currentPosition.toInt()) } else { it.play(); playing = true } } },
     colors = ButtonDefaults.buttonColors(containerColor = purple, contentColor = ink)
    ) { Text(if (playing) "Ⅱ" else "▶", fontSize = 30.sp, fontWeight = FontWeight.Bold) }
    OutlinedButton(
     modifier = Modifier.size(60.dp).semantics { contentDescription = "Forward 30 seconds" },
     shape = CircleShape, contentPadding = PaddingValues(0.dp),
     enabled = player != null,
     onClick = { player?.let { position = (it.currentPosition + 30000L).coerceAtMost(duration.toLong()).toInt(); it.seekTo(position.toLong()); onProgress(position) } }
    ) { Text("30 ↷", color = Color.White, fontSize = 16.sp) }
   }
   Spacer(Modifier.height(24.dp))
   HorizontalDivider(color = outline)
   Spacer(Modifier.height(12.dp))
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    TextButton(
     modifier = Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).background(surface),
     onClick = {
      speed = when (speed) { 0.75f -> 1f; 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 0.75f }
      runCatching { player?.setPlaybackSpeed(speed) }
     }
    ) {
     Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Text("${speed}×", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Text("Playback speed", color = muted, style = MaterialTheme.typography.labelSmall)
     }
    }
    TextButton(
     modifier = Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).background(surface),
     onClick = {
      sleepMinutes = when (sleepMinutes) { 0 -> 15; 15 -> 30; 30 -> 60; else -> 0 }
      sleepUntil = if (sleepMinutes == 0) 0L else System.currentTimeMillis() + sleepMinutes * 60_000L
     }
    ) {
     Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Text(if (sleepMinutes == 0) "Off" else "${sleepMinutes} min", color = if (sleepMinutes == 0) Color.White else purple, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Text("Sleep timer", color = muted, style = MaterialTheme.typography.labelSmall)
     }
    }
   }
   Spacer(Modifier.height(24.dp))
  }
 }
}

private fun formatAudioTime(ms: Int): String {
 val seconds = ms.coerceAtLeast(0) / 1000
 return "%d:%02d:%02d".format(seconds / 3600, (seconds / 60) % 60, seconds % 60)
}
