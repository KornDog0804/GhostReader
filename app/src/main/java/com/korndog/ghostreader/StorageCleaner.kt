package com.korndog.ghostreader

import android.content.Context
import java.io.File

/**
 * Removes only temporary and abandoned download data.
 * It never touches books, audiobooks, comics, PDFs, bookmarks, reading progress or sync settings.
 */
internal object StorageCleaner {
 private const val PREFS = "storage_settings"
 private const val KEY_LIMIT_MB = "temp_limit_mb"
 private const val DEFAULT_LIMIT_MB = 2000L
 private const val STALE_MS = 3L * 24 * 60 * 60 * 1000
 val limitOptionsMb = listOf(1000L, 2000L, 5000L, 10000L)
 // Work folders used by earlier versions; anything left here is an orphan from a run that was killed.
 private val orphanWorkDirs = listOf("ghostreader-audio-torrent", "ghostreader-comic-torrent", "ghostreader-torrent")

 data class Usage(val cacheBytes: Long, val incompleteBytes: Long, val libraryBytes: Long)

 fun limitMb(context: Context): Long =
  context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LIMIT_MB, DEFAULT_LIMIT_MB)

 fun nextLimit(context: Context): Long {
  val next = limitOptionsMb.firstOrNull { it > limitMb(context) } ?: limitOptionsMb.first()
  context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LIMIT_MB, next).apply()
  return next
 }

 fun sizeOf(file: File): Long = when {
  !file.exists() -> 0L
  file.isFile -> file.length()
  else -> file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
 }

 fun fmt(bytes: Long): String = if (bytes >= 1_000_000_000L) String.format(java.util.Locale.US, "%.2f GB", bytes / 1e9) else "${bytes / 1_000_000L} MB"

 private fun incomingRoot(context: Context) = File(context.filesDir, "incoming-torrents")
 private fun cacheRoots(context: Context) = listOfNotNull(context.cacheDir, context.externalCacheDir)

 fun usage(context: Context): Usage {
  val incomplete = sizeOf(incomingRoot(context))
  return Usage(cacheRoots(context).sumOf { sizeOf(it) }, incomplete, (sizeOf(context.filesDir) - incomplete).coerceAtLeast(0L))
 }

 /**
  * Automatic pass: orphaned work folders, abandoned unfinished downloads (3+ days idle), then the temp-storage limit.
  * The newest unfinished download is always kept so a failed import can be retried without downloading again.
  * Call only while no download is running (the download worker thread).
  */
 fun autoClean(context: Context): Long {
  var freed = 0L
  fun remove(file: File) { val size = sizeOf(file); if (file.deleteRecursively()) freed += size }
  val now = System.currentTimeMillis()
  orphanWorkDirs.map { File(context.cacheDir, it) }.filter { it.exists() }.forEach { remove(it) }
  context.cacheDir.listFiles()
   ?.filter { (it.name.startsWith("ghostreader-restore-") || it.name == "ghostreader-export.zip") && now - it.lastModified() > 10 * 60_000L }
   ?.forEach { remove(it) }
  incomingRoot(context).listFiles()?.filter { it.isDirectory && now - it.lastModified() > STALE_MS }?.forEach { remove(it) }
  val remaining = incomingRoot(context).listFiles()?.filter { it.isDirectory }?.sortedBy { it.lastModified() }?.toMutableList() ?: mutableListOf()
  var total = remaining.sumOf { sizeOf(it) } + cacheRoots(context).sumOf { sizeOf(it) }
  val limit = limitMb(context) * 1_000_000L
  while (total > limit && remaining.size > 1) {
   val oldest = remaining.removeAt(0)
   val size = sizeOf(oldest)
   if (oldest.deleteRecursively()) { total -= size; freed += size }
  }
  return freed
 }

 /** User-initiated: clear all temporary cache and every unfinished download. Library data is never touched. */
 fun cleanNow(context: Context): Long {
  var freed = 0L
  fun remove(file: File) { val size = sizeOf(file); if (file.deleteRecursively()) freed += size }
  cacheRoots(context).forEach { root -> root.listFiles()?.filter { it.name != "document_covers" }?.forEach { remove(it) } }
  incomingRoot(context).listFiles()?.forEach { remove(it) }
  return freed
 }
}
