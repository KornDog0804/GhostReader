package com.korndog.ghostreader

import android.content.Context
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import java.io.File
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack
import java.net.Inet4Address
import java.net.NetworkInterface

private val fallbackTrackers = listOf(
 "udp://tracker.opentrackr.org:1337/announce",
 "udp://open.stealth.si:80/announce",
 "udp://tracker.torrent.eu.org:451/announce",
 "https://tracker.gbitt.info:443/announce"
)

/** Preserve any original trackers and add public fallback trackers for peer discovery. */
private fun withFallbackTrackers(magnet: String): String {
 val existing = magnet.substringAfter('?', "").split('&')
  .filter { it.startsWith("tr=", ignoreCase = true) }
  .map { java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
  .toSet()
 return magnet + fallbackTrackers.filterNot { it in existing }
  .joinToString("") { "&tr=" + android.net.Uri.encode(it) }
}

/** Reuses Race Lab's libtorrent4j 2.x engine, but downloads EPUB files instead of streaming video. */
class BookTorrentEngine(private val context: Context) {
 @Volatile private var cancelled = false
 @Volatile private var session: SessionManager? = null


        private val LISTEN_BIND_TIMEOUT_MS = 6_000L
        private val LISTEN_PORT_BASE = 30_000
        private val LISTEN_PORT_SPAN = 20_000
        private val DHT_BOOTSTRAP = "dht.libtorrent.org:25401,router.bittorrent.com:6881," +
 "router.utorrent.com:6881,dht.transmissionbt.com:6881"
    private fun startSession(session: SessionManager) {
        session.start()

        val name = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .firstOrNull { it.isUp && !it.isLoopback && it.inetAddresses.toList().any { a -> a is Inet4Address } }
                ?.name
        }.getOrNull()
        // The port is randomised per session because two Lumora installs (release + debug) can be
        // on the same device, and a fixed one would make whichever bound second fail.
        val port = LISTEN_PORT_BASE + (Math.random() * LISTEN_PORT_SPAN).toInt()
        val interfaces = "0.0.0.0:$port,[::]:$port"

        // Booleans go through setBoolean, not setInteger: libtorrent encodes the setting's type in
        // its name bits and silently discards the wrong setter. Without announce_to_all_*,
        // libtorrent announces to only one tracker per tier.
        session.applySettings(
            SettingsPack()
                .setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                .listenInterfaces(interfaces)
                .setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
                .setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
                .setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(), DHT_BOOTSTRAP)
                .setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                .setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                .setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
        )

        // Block until sockets actually bind. If the wildcard form binds nothing (it has, on some
        // devices), fall back to binding by interface name - a socket that still runs the DHT the
        // peer injection depends on.
        var fellBack = false
        val deadline = System.currentTimeMillis() + LISTEN_BIND_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!runCatching { session.listenEndpoints() }.getOrNull().isNullOrEmpty()) break
            if (!fellBack && name != null &&
                System.currentTimeMillis() > deadline - LISTEN_BIND_TIMEOUT_MS / 2
            ) {
                fellBack = true
                runCatching { session.applySettings(SettingsPack().listenInterfaces("$name:$port")) }
            }
            Thread.sleep(200)
        }
        runCatching { session.startDht() }
    }


 /** Distinguish a missing torrent handle from peer discovery and metadata transfer. */
 private fun metadataStatus(handle: TorrentHandle?): String {
  if (handle == null || !handle.isValid) return "waiting for torrent session to register magnet"
  return runCatching {
   val status=handle.status()
   "peers ${status.numPeers()}, metadata ${if(status.hasMetadata()) "received" else "pending"}, state ${status.state()}"
  }.getOrDefault("checking peer connections")
 }

 data class AudioOption(val index: Int, val name: String, val bytes: Long)

 /** A finished download that could not be imported. The download stays on disk; [report] is a copyable diagnostic. */
 class TorrentFinalizeException(message: String, val report: String, cause: Throwable? = null) : Exception(message, cause)

 /** Timestamped step log that ends up in the copyable error report. */
 private class Diag {
  private val lines = ArrayList<String>()
  fun add(s: String) { lines.add(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + s) }
  fun text(): String = lines.joinToString("\n")
 }

 /** One folder per torrent, outside the OS-clearable cache, so a failed import never costs the download and a retry resumes it. */
 private fun incomingDir(magnet: String): File {
  File(context.cacheDir, "ghostreader-audio-torrent").deleteRecursively() // legacy location
  val root = File(context.filesDir, "incoming-torrents").apply { mkdirs() }
  val hash = Regex("btih:([A-Za-z0-9]+)", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.get(1)?.lowercase()?.take(64) ?: "unknown"
  val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60_000L
  root.listFiles()?.filter { it.isDirectory && it.name != hash && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
  val dir = File(root, hash).apply { mkdirs() }
  dir.setLastModified(System.currentTimeMillis())
  return dir
 }

 private fun listDir(dir: File): String {
  val base = dir.absolutePath
  val entries = dir.walkTopDown().filter { it != dir }.take(60).map { (if (it.isDirectory) "[dir] " else "") + it.absolutePath.removePrefix(base) + (if (it.isFile) "  ${it.length()} bytes" else "") }.toList()
  return if (entries.isEmpty()) "(empty)" else entries.joinToString("\n")
 }

 private fun buildReport(work: File, diag: Diag, error: Throwable): String = buildString {
  val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
  appendLine("GhostReader audiobook download report")
  appendLine("App version: $version")
  appendLine("Time: ${java.util.Date()}")
  appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
  appendLine("Phase: finalizing and importing the finished download")
  appendLine("Error: ${error.javaClass.simpleName}: ${error.message}")
  appendLine("Downloaded data kept at: ${work.absolutePath}")
  appendLine("Free app storage: ${context.filesDir.usableSpace / 1_000_000} MB")
  appendLine("--- steps ---")
  appendLine(diag.text())
  appendLine("--- download folder contents ---")
  appendLine(listDir(work))
  appendLine("--- stack (top) ---")
  appendLine(android.util.Log.getStackTraceString(error).lines().take(14).joinToString("\n"))
 }

 /** Find the file libtorrent actually wrote: the expected path first, then (names can be sanitized on disk) an exact-size match. */
 private fun resolveDownloaded(work: File, relative: String, size: Long, diag: Diag): File? {
  val root = work.canonicalPath + File.separator
  val expected = File(work, relative)
  diag.add("expected: ${expected.absolutePath} exists=${expected.exists()} isFile=${expected.isFile} length=${if (expected.exists()) expected.length() else -1} (torrent size $size)")
  if (expected.isFile && expected.canonicalPath.startsWith(root)) return expected
  val ext = relative.substringAfterLast('.', "").lowercase()
  val base = File(relative).name
  val candidates = work.walkTopDown().filter { it.isFile && it.length() == size && it.extension.lowercase() == ext && it.canonicalPath.startsWith(root) }.toList()
  diag.add("no file at expected path; exact-size candidates: ${candidates.joinToString { it.absolutePath.removePrefix(work.absolutePath) }.ifBlank { "none" }}")
  return candidates.firstOrNull { it.name == base } ?: candidates.singleOrNull()
 }

 private fun verifyAudioFile(file: File, size: Long, diag: Diag) {
  if (file.length() != size) error("Downloaded file is ${file.length()} bytes but the torrent lists $size bytes")
  val head = ByteArray(4096)
  val n = file.inputStream().use { it.read(head) }
  if (n <= 0) error("Downloaded file is empty")
  if ((0 until n).all { head[it] == 0.toByte() }) error("Downloaded file begins with zero bytes, so the disk writes look incomplete")
  val ftyp = n >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
  diag.add("verified ${file.name}: ${file.length()} bytes, ftyp header=$ftyp")
 }

 /** Copy to a hidden temp name, verify, then rename, so the library never lists a partial file. */
 private fun placeFile(source: File, target: File, size: Long, diag: Diag) {
  val temp = File(target.parentFile, target.name + ".importing")
  temp.delete()
  try {
   if (target.parentFile!!.usableSpace > size + 50_000_000L) {
    source.copyTo(temp, overwrite = true)
   } else {
    diag.add("low storage: moving instead of copying ${source.name}")
    if (!source.renameTo(temp)) error("Not enough free storage to add the audiobook (about ${(size + 50_000_000L) / 1_000_000} MB needed)")
   }
   if (temp.length() != size) error("Imported copy is ${temp.length()} bytes, expected $size")
   if (!temp.renameTo(target)) error("Could not finish adding ${target.name} to the library")
   diag.add("imported ${target.name} (${target.length()} bytes)")
  } catch (e: Throwable) {
   temp.delete()
   throw e
  }
 }

 /**
  * After every piece is present: flush libtorrent's pending writes, stop the session (its shutdown completes queued disk jobs),
  * locate the files it wrote, verify sizes, and import them. On any failure the downloaded data is left in [work].
  */
 private fun finalizeAudio(sm: SessionManager, th: TorrentHandle, work: File, options: List<AudioOption>, shelf: File, diag: Diag, progress: (String) -> Unit): File {
  if (cancelled) error("Download cancelled")
  diag.add("all pieces received for ${options.size} file(s): " + options.joinToString { "${it.name} (${it.bytes})" })
  progress("Download complete. Finalizing: flushing disk writes...")
  runCatching { th.javaClass.getMethod("flushCache").invoke(th) }.onFailure { diag.add("flushCache unavailable: ${it.javaClass.simpleName}") }
  val waitEnd = System.currentTimeMillis() + 90_000L
  while (!cancelled && System.currentTimeMillis() < waitEnd && !options.all { o -> File(work, o.name).let { it.isFile && it.length() == o.bytes } }) Thread.sleep(500)
  diag.add("before closing session: " + options.joinToString { o -> File(work, o.name).let { "${it.name}=${if (it.isFile) it.length() else -1}" } })
  progress("Closing torrent session to complete disk writes...")
  runCatching { sm.stop() }.onFailure { diag.add("session stop: ${it.message}") }
  session = null
  if (cancelled) error("Download cancelled")
  val created = ArrayList<File>()
  try {
   val ordered = options.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name.replace(Regex("\\d+")) { m -> m.value.padStart(12, '0') } })
   val sources = ordered.map { opt ->
    val f = resolveDownloaded(work, opt.name, opt.bytes, diag) ?: error("Audiobook file not written to disk")
    verifyAudioFile(f, opt.bytes, diag)
    opt to f
   }
   val total = sources.sumOf { it.first.bytes }
   progress("Adding to your library...")
   val stamp = System.currentTimeMillis()
   if (sources.size == 1) {
    val (opt, src) = sources.single()
    val safe = File(opt.name).name.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(120)
    val target = File(shelf, "${stamp}_$safe")
    placeFile(src, target, opt.bytes, diag); created.add(target)
    progress("Audiobook added to your library")
    return target
   }
   val folder = options.first().name.substringBeforeLast('/', "Audiobook").substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(40).ifBlank { "Audiobook" }
   if (shelf.usableSpace < 50_000_000L) error("Not enough free storage to add the audiobook (total ${total / 1_000_000} MB)")
   sources.forEachIndexed { order, (opt, src) ->
    val safe = File(opt.name).name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").takeLast(100)
    val target = File(shelf, "${stamp}_${folder}_${order.toString().padStart(3, '0')}_$safe")
    placeFile(src, target, opt.bytes, diag); created.add(target)
   }
   progress("Complete audiobook downloaded: ${sources.size} tracks")
   return created.first()
  } catch (e: Throwable) {
   created.forEach { it.delete(); File(it.parentFile, it.name + ".importing").delete() }
   if (e is TorrentFinalizeException) throw e
   diag.add("FAILED: ${e.message}")
   throw TorrentFinalizeException(
    "Download finished, but adding it to your library failed: ${e.message}. The downloaded data was kept; start the same magnet again to retry without downloading again. Tap Copy error report for details.",
    buildReport(work, diag, e), e)
  }
 }

 /** Inspect magnet metadata, let the user select audiobook file(s), then download and import them. */
 fun downloadAudio(magnet: String, shelf: File, progress: (String) -> Unit, choose: (List<AudioOption>) -> Set<Int>): File {
  require(magnet.startsWith("magnet:?xt=urn:btih:", true)) { "Paste a valid magnet URI" }
  val diag = Diag()
  val work = incomingDir(magnet)
  val sm = SessionManager()
  session = sm
  cancelled = false
  var imported = false
  try {
   progress("Starting audiobook torrent with public tracker fallbacks...")
   startSession(sm)
   val hash = AddTorrentParams.parseMagnetUri(magnet).infoHashes.best
   sm.download(withFallbackTrackers(magnet), work, TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.UPDATE_SUBSCRIBE))
   var handle: TorrentHandle? = null
   val metadataDeadline = System.currentTimeMillis() + 120_000L
   while (!cancelled && System.currentTimeMillis() < metadataDeadline) {
    handle = sm.find(hash)
    if (handle != null && handle.isValid && handle.status().hasMetadata()) break
    progress("Audiobook metadata: "+metadataStatus(handle))
    Thread.sleep(1000)
   }
   if (cancelled) error("Download cancelled")
   val th = handle?.takeIf { it.isValid && it.status().hasMetadata() } ?: error("Could not fetch audiobook metadata after 120 seconds. No reachable peers, or DHT/trackers may be blocked.")
   val info = th.torrentFile() ?: error("Torrent metadata unavailable")
   val files = info.files()
   val options = (0 until info.numFiles()).filter {
    val path = files.filePath(it).lowercase()
    (path.endsWith(".m4b") || path.endsWith(".mp3") || path.endsWith(".m4a")) &&
     files.fileSize(it) in 1..2_000_000_000L
   }.map { AudioOption(it, files.filePath(it), files.fileSize(it)) }
   if (options.isEmpty()) error("No M4B, MP3, or M4A audiobook files found")
   progress("Choose an audiobook to download")
   val indices = choose(options)
   if (cancelled || indices.isEmpty()) error("Download cancelled")
   val selectedOptions = options.filter { it.index in indices }
   require(selectedOptions.size == indices.size) { "Invalid audiobook selection" }
   diag.add("torrent save path: ${work.absolutePath}; selected ${selectedOptions.size} of ${options.size} audio file(s)")
   if (selectedOptions.size > 1) {
    val result = downloadAudioBatchFromHandle(sm, th, info, files, selectedOptions, shelf, work, diag, progress)
    imported = true
    return result
   }
   val chosenIndex = selectedOptions.single().index
   val relative = files.filePath(chosenIndex)
   val safeName = File(relative).name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
   val size = files.fileSize(chosenIndex)
   val free = shelf.usableSpace
   if (free < size + 100_000_000L) error("Not enough phone storage: need ${size / 1_000_000} MB plus free space")
   th.prioritizeFiles(Array(info.numFiles()) { if (it == chosenIndex) org.libtorrent4j.Priority.DEFAULT else org.libtorrent4j.Priority.IGNORE })
   th.resume()
   val offset = files.fileOffset(chosenIndex)
   val pieceSize = info.pieceLength().toLong()
   val first = (offset / pieceSize).toInt()
   val last = ((offset + size - 1) / pieceSize).toInt()
   val deadline = System.currentTimeMillis() + 6 * 60 * 60_000L
   while (!cancelled && System.currentTimeMillis() < deadline) {
    var ready = 0
    for (piece in first..last) if (th.havePiece(piece)) ready++
    val total = last - first + 1
    progress("Downloading $safeName: ${ready * 100 / total}%")
    if (ready == total) break
    Thread.sleep(2000)
   }
   if (cancelled) error("Download cancelled")
   if (!(first..last).all { th.havePiece(it) }) error("Audiobook download timed out")
   val result = finalizeAudio(sm, th, work, listOf(selectedOptions.single()), shelf, diag, progress)
   imported = true
   return result
  } catch (e: TorrentFinalizeException) {
   throw e
  } catch (e: Exception) {
   if (e.message?.startsWith("Download cancelled") != true) diag.add("FAILED before import: ${e.message}")
   throw e
  } finally {
   runCatching { sm.stop() }
   session = null
   // Keep the downloaded data unless it was imported or the user cancelled; a retry of the same magnet resumes from it.
   if (imported || cancelled) work.deleteRecursively()
  }
 }

 /** Download every selected audio track, then import them as individually listed files that keep track order. */
 private fun downloadAudioBatchFromHandle(
  sm: SessionManager,
  th: TorrentHandle,
  info: org.libtorrent4j.TorrentInfo,
  files: org.libtorrent4j.FileStorage,
  options: List<AudioOption>,
  shelf: File,
  work: File,
  diag: Diag,
  progress: (String) -> Unit
 ): File {
  val totalBytes = options.sumOf { it.bytes }
  require(totalBytes <= 12_000_000_000L) { "Audiobook collection exceeds 12 GB safety limit" }
  require(shelf.usableSpace > totalBytes * 2 + 150_000_000L) { "Not enough storage for the complete audiobook and temporary download" }
  val selected = options.map { it.index }.toSet()
  th.prioritizeFiles(Array(info.numFiles()) { if (it in selected) org.libtorrent4j.Priority.DEFAULT else org.libtorrent4j.Priority.IGNORE })
  th.resume()
  val pieceSize = info.pieceLength().toLong()
  val pieces = options.flatMap { opt ->
   val first = (files.fileOffset(opt.index) / pieceSize).toInt()
   val last = ((files.fileOffset(opt.index) + opt.bytes - 1) / pieceSize).toInt()
   (first..last).toList()
  }.toSet()
  val deadline = System.currentTimeMillis() + 12 * 60 * 60_000L
  var lastReady = -1
  var lastProgress = System.currentTimeMillis()
  while (!cancelled && System.currentTimeMillis() < deadline) {
   val ready = pieces.count { th.havePiece(it) }
   if (ready > lastReady) { lastReady = ready; lastProgress = System.currentTimeMillis() }
   val stalled = (System.currentTimeMillis() - lastProgress) / 1000
   val status = th.status()
   progress("Downloading audiobook: ${ready * 100 / pieces.size}% (${options.size} tracks) • ${status.downloadRate() / 1024} KB/s • ${status.numPeers()} peers • ${status.numSeeds()} seeds" + if (stalled >= 60) " • No completed piece for ${stalled}s" else "")
   if (ready == pieces.size) break
   Thread.sleep(2000)
  }
  if (cancelled) error("Download cancelled")
  if (!pieces.all { th.havePiece(it) }) error("Complete audiobook download timed out")
  return finalizeAudio(sm, th, work, options, shelf, diag, progress)
 }

 /** Download one CBZ comic from an authorized torrent, without fetching unrelated files. */
 fun downloadComic(magnet:String, shelf:File, progress:(String)->Unit):File {
  require(magnet.startsWith("magnet:?xt=urn:btih:",true)) { "Paste a valid magnet URI" }
  val work=File(context.cacheDir,"ghostreader-comic-torrent").apply { mkdirs() }
  val sm=SessionManager()
  session=sm
  try {
   progress("Finding comic torrent metadata...")
   startSession(sm)
   val hash=AddTorrentParams.parseMagnetUri(magnet).infoHashes.best
   sm.download(withFallbackTrackers(magnet),work,TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.UPDATE_SUBSCRIBE))
   var handle:TorrentHandle?=null
   val deadline=System.currentTimeMillis()+120_000L
   while(!cancelled && System.currentTimeMillis()<deadline) {
    handle=sm.find(hash)
    if(handle!=null && handle.isValid && handle.status().hasMetadata()) break
    progress("Comic metadata: "+metadataStatus(handle))
    Thread.sleep(1000)
   }
   if(cancelled) error("Download cancelled")
   val th=handle?.takeIf { it.isValid && it.status().hasMetadata() } ?: error("No comic metadata after 120 seconds. No reachable peers or blocked trackers/DHT.")
   val info=th.torrentFile() ?: error("Comic metadata unavailable")
   val files=info.files()
   val matches=(0 until info.numFiles()).filter {
    files.filePath(it).endsWith(".cbz",true) && files.fileSize(it) in 1..1_500_000_000L
   }
   if(matches.isEmpty()) error("No CBZ comic found. CBR archives are not supported yet.")
   val index=matches.first()
   val relative=files.filePath(index)
   val size=files.fileSize(index)
   require(shelf.usableSpace>size*2+100_000_000L) { "Not enough storage for CBZ download" }
   th.prioritizeFiles(Array(info.numFiles()) { if(it==index) org.libtorrent4j.Priority.DEFAULT else org.libtorrent4j.Priority.IGNORE })
   th.resume()
   val pieceSize=info.pieceLength().toLong()
   val first=(files.fileOffset(index)/pieceSize).toInt()
   val last=((files.fileOffset(index)+size-1)/pieceSize).toInt()
   val end=System.currentTimeMillis()+6*60*60_000L
   while(!cancelled && System.currentTimeMillis()<end) {
    val ready=(first..last).count { th.havePiece(it) }
    progress("Downloading CBZ: ${ready*100/(last-first+1)}%")
    if(ready==last-first+1) break
    Thread.sleep(2000)
   }
   if(cancelled) error("Download cancelled")
   if(!(first..last).all { th.havePiece(it) }) error("CBZ download timed out")
   val source=File(work,relative)
   require(source.canonicalPath.startsWith(work.canonicalPath+File.separator) && source.isFile) { "Unsafe or missing CBZ file" }
   val safe=File(relative).name.replace(Regex("[^a-zA-Z0-9._-]"),"_")
   val target=File(shelf,"${System.currentTimeMillis()}_$safe")
   source.copyTo(target,overwrite=false)
   progress("Comic downloaded")
   return target
  } finally {
   runCatching { sm.stop() }
   session=null
   work.deleteRecursively()
  }
 }

 fun cancel() {
  cancelled = true
  runCatching { session?.stop() }
 }

 /** Blocking; caller must run off the UI thread. */
 fun download(magnet: String, shelf: File, progress: (String) -> Unit): File {
  require(magnet.startsWith("magnet:?xt=urn:btih:", true)) { "Paste a valid magnet URI" }
  val work = File(context.cacheDir, "ghostreader-torrent").apply { mkdirs() }
  val sm = SessionManager()
  session = sm
  cancelled = false
  try {
   progress("Starting torrent engine with public tracker fallbacks...")
   startSession(sm)
   val hash = AddTorrentParams.parseMagnetUri(magnet).infoHashes.best
   sm.download(withFallbackTrackers(magnet), work, TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.UPDATE_SUBSCRIBE))
   var handle: TorrentHandle? = null
   val metadataDeadline = System.currentTimeMillis() + 120_000L
   while (!cancelled && System.currentTimeMillis() < metadataDeadline) {
    handle = sm.find(hash)
    if (handle != null && handle.isValid && handle.status().hasMetadata()) break
    progress("EPUB metadata: "+metadataStatus(handle))
    Thread.sleep(1000)
   }
   if (cancelled) error("Download cancelled")
   val th = handle?.takeIf { it.isValid && it.status().hasMetadata() }
    ?: error("No torrent metadata after 120 seconds. Trackers and DHT may be blocked, or no reachable peers have the metadata. Try another well-seeded, authorized torrent or a different network.")
   val info = th.torrentFile() ?: error("Torrent metadata unavailable despite peer discovery")
   val files = info.files()
   val matches = (0 until info.numFiles()).filter {
    files.filePath(it).endsWith(".epub", ignoreCase = true) &&
     files.fileSize(it) in 1..30_000_000L
   }
   if (matches.isEmpty()) error("No supported EPUB under 30 MB in this torrent. Comics (CBZ/CBR) and PDF downloads require a separate file picker and reader support; this EPUB button cannot import them.")
   val index = matches.first()
   val relative = files.filePath(index)
   val safeName = File(relative).name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
   progress("Downloading $safeName...")
   // Select EPUB only; unrelated torrent files should not be downloaded.
   th.prioritizeFiles(Array(info.numFiles()) { if (it == index) org.libtorrent4j.Priority.DEFAULT else org.libtorrent4j.Priority.IGNORE })
   th.resume()
   val deadline = System.currentTimeMillis() + 20 * 60_000L
   val offset = files.fileOffset(index)
   val size = files.fileSize(index)
   val pieceSize = info.pieceLength().toLong()
   val first = (offset / pieceSize).toInt()
   val last = ((offset + size - 1) / pieceSize).toInt()
   while (!cancelled && System.currentTimeMillis() < deadline) {
    val ready = (first..last).count { th.havePiece(it) }
    val total = last - first + 1
    progress("Downloading $safeName: ${ready * 100 / total}%")
    if (ready == total) break
    Thread.sleep(1500)
   }
   if (cancelled) error("Download cancelled")
   if (!(first..last).all { th.havePiece(it) }) error("Torrent download timed out")
   val source = File(work, relative)
   if (!source.canonicalPath.startsWith(work.canonicalPath + File.separator)) error("Unsafe torrent path")
   if (!source.isFile) error("EPUB file not written to disk")
   val target = File(shelf, "${System.currentTimeMillis()}_$safeName")
   source.copyTo(target, overwrite = false)
   return target
  } finally {
   runCatching { sm.stop() }
   session = null
   work.deleteRecursively()
  }
 }
}
