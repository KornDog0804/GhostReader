package com.korndog.ghostreader

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.security.MessageDigest
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import java.util.zip.ZipFile
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val accent: Color
    @Composable get() = ghostLook.palette.accent
private val screenBg: Color
    @Composable get() = ghostLook.palette.bg
private val panel: Color
    @Composable get() = ghostLook.palette.surface
private val secondaryText: Color
    @Composable get() = ghostLook.palette.muted
private val subtleLine: Color
    @Composable get() = ghostLook.palette.line

/** One thing on the shelf: an ebook (or one book of an anthology) or an audiobook. */
internal data class ShelfEntry(
    val book: Book?,
    val audio: File?,
    val title: String,
    val author: String,
    val cover: Bitmap?,
    val durationMs: Long,
    val series: String,
    val pdf: File? = null,
    val comic: File? = null
)

/** Best guess at the series a book belongs to, from its title ("... Dungeon Crawler Carl Book 2"). */
internal fun seriesOf(title: String): String {
    Regex("[:\\-–]\\s*(.+?)\\s*,?\\s+(?:book|vol\\.?|volume|#)\\s*\\d+\\b", RegexOption.IGNORE_CASE).find(title)
        ?.let { return it.groupValues[1].trim() }
    Regex("^(.+?)\\s*(?:[,:\\-–]\\s*)?(?:book|vol\\.?|volume|#)?\\s*\\d+\\s*[:\\-–]", RegexOption.IGNORE_CASE).find(title)
        ?.let { return it.groupValues[1].trim().trimEnd(',', '-', ':') }
    Regex("^(.+?)\\s*[-–]\\s*\\d+\\s*$").find(title)?.let { return it.groupValues[1].trim() }
    return ""
}

/** Canonical series order. Other books keep their alphabetical order. */
private val dungeonCarlOrder = listOf(
    "Dungeon Crawler Carl",
    "Carl's Doomsday Scenario",
    "The Dungeon Anarchist's Cookbook",
    "The Gate of the Feral Gods",
    "The Butcher's Masquerade",
    "The Eye of the Bedlam Bride",
    "This Inevitable Ruin",
    "A Parade of Horribles"
)
private fun shelfOrder(entry: ShelfEntry): Pair<Int, String> {
    val title = entry.title.lowercase().replace('’', '\'')
    val index = dungeonCarlOrder.indexOfFirst { title == it.lowercase() || title.startsWith(it.lowercase() + ":") || title.startsWith(it.lowercase() + " ") || title.startsWith(it.lowercase() + ",") }
    return if (index >= 0) Pair(index, "") else Pair(100, title)
}
private fun orderedShelf(entries: List<ShelfEntry>) =
    entries.sortedWith(compareBy<ShelfEntry> { shelfOrder(it).first }.thenBy { shelfOrder(it).second })

// ---------------------------------------------------------------- home

/** The original GhostReader artwork remains the focal point of the home screen. */
@Composable
internal fun HomeSplash(
    onLibrary: () -> Unit,
    onAddBooks: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
    continueLabel: String?,
    onContinue: () -> Unit
) {
    val p = ghostLook.palette
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.bg, p.raised, p.bg)))
            .statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val heroHeight = (maxHeight * 0.46f).coerceIn(170.dp, 390.dp)
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.fillMaxWidth().height(heroHeight), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ghost_logo), contentDescription = "GhostReader",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(6.dp))
            if (continueLabel != null) {
                HomeButton(continueLabel, GhostGlyph.PLAY, filled = true, onClick = onContinue)
                Spacer(Modifier.height(10.dp))
            }
            HomeButton("My Library", GhostGlyph.LIBRARY, filled = continueLabel == null, onClick = onLibrary)
            Spacer(Modifier.height(10.dp))
            HomeButton("Add Books", GhostGlyph.PLUS, filled = false, onClick = onAddBooks)
            Spacer(Modifier.height(10.dp))
            HomeButton("Downloads", GhostGlyph.DOWNLOAD, filled = false, onClick = onDownloads)
            Spacer(Modifier.height(10.dp))
            HomeButton("Settings", GhostGlyph.SETTINGS, filled = false, onClick = onSettings)
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun HomeButton(label: String, glyph: GhostGlyph, filled: Boolean, onClick: () -> Unit) {
    val p = ghostLook.palette
    Row(
        Modifier.fillMaxWidth().heightIn(min = 53.dp).clip(RoundedCornerShape(13.dp))
            .background(Brush.horizontalGradient(if (filled) listOf(p.hot, p.accent) else listOf(p.surface, p.raised)))
            .border(1.dp, if (filled) p.accent else p.line, RoundedCornerShape(13.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val foreground = if (filled) p.onAccent else p.text
        GhostIcon(glyph, if (filled) foreground else p.accent, 23.dp, ghostLook.iconStyle)
        Spacer(Modifier.width(14.dp))
        Text(label, color = foreground, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text("›", color = foreground, fontSize = 22.sp)
    }
}

// ---------------------------------------------------------------- bottom bar

@Composable
internal fun ShellNav(selected: Int, onSelect: (Int) -> Unit) {
    val look = ghostLook
    val p = look.palette
    Column(Modifier.fillMaxWidth().background(p.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp)) {
            listOf(0 to "Library", 2 to "Discover", 1 to "Downloads", 3 to "Settings").forEach { (index, label) ->
                val chosen = selected == index
                val color = if (chosen) p.accent else p.muted
                Column(
                    Modifier.weight(1f).heightIn(min = 57.dp).clip(RoundedCornerShape(12.dp))
                        .selectable(selected = chosen, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.width(47.dp).height(29.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (chosen) p.raised else Color.Transparent), contentAlignment = Alignment.Center) {
                        val glyph = when(index) { 0 -> GhostGlyph.LIBRARY; 1 -> GhostGlyph.DOWNLOAD; 2 -> GhostGlyph.SEARCH; else -> GhostGlyph.SETTINGS }
                        GhostIcon(glyph, color, 22.dp, look.iconStyle)
                    }
                    Text(label, color = color, fontSize = 11.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- library

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverTile(entry: ShelfEntry, onOpen: () -> Unit, onLong: () -> Unit) {
    val context = LocalContext.current
    // Load document artwork only when a tile is visible. Never decode the entire
    // PDF/CBZ collection while opening My Library.
    val documentCover by produceState<Bitmap?>(null, entryId(entry), entry.cover) {
        value = entry.cover ?: withContext(Dispatchers.IO) {
            runCatching { cachedDocumentCover(context, entry) }.getOrNull()
        }
    }
    val displayEntry = if (documentCover != null && entry.cover == null) entry.copy(cover = documentCover) else entry
    val p = ghostLook.palette
    val wall = ghostLook.coverWall
    val reading = remember { context.getSharedPreferences("reading", 0) }
    val saved = entry.audio?.let { reading.getInt("audio_" + it.name, 0).toLong() } ?: 0L
    val fraction = if (entry.audio != null && entry.durationMs > 0L && saved > 0L)
        (saved.toFloat() / entry.durationMs).coerceIn(0f, 1f) else null
    val readingStarted = entry.book?.let { reading.getInt(it.progressKey, 0) > 0 || reading.getInt(it.progressKey + "_page", 0) > 0 } == true
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onLong)
            .padding(bottom = 4.dp)
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(if (entry.audio != null) 1f else 2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(panel)
                .border(1.dp, p.line.copy(alpha = .85f), RoundedCornerShape(10.dp))
        ) {
            ShelfCover(displayEntry.cover, entry.title, entry.author, Modifier.fillMaxSize(), fit = entry.audio != null)
            if (entry.comic != null) {
                Text("CBZ", color = Color.White, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(p.raised.copy(alpha = .95f), RoundedCornerShape(4.dp)).padding(horizontal=4.dp, vertical=2.dp))
            }
            if (entry.pdf != null) {
                Text("PDF", color = Color.White, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(p.raised.copy(alpha = .95f), RoundedCornerShape(4.dp)).padding(horizontal=4.dp, vertical=2.dp))
            }
            if (entry.audio != null) {
                Text(
                    "AUDIO",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                        .background(p.bg.copy(alpha = .92f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 5.dp, vertical = 3.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(entry.title, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = if (wall) 14.sp else 12.sp, lineHeight = if (wall) 18.sp else 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (entry.author.isNotBlank() && !entry.author.startsWith("Unknown")) {
            Text(entry.author, color = secondaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (fraction != null) {
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(3.dp)), color = p.accent, trackColor = p.line)
                Spacer(Modifier.width(5.dp))
                Text("${(fraction * 100).toInt()}%", color = p.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        } else if (readingStarted) {
            Text("In progress", color = p.accent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EntryGrid(entries: List<ShelfEntry>, onOpen: (ShelfEntry) -> Unit, onLong: (ShelfEntry) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (ghostLook.coverWall) 152.dp else 104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        items(entries, key = { entryId(it) }) { entry ->
            CoverTile(entry, onOpen = { onOpen(entry) }, onLong = { onLong(entry) })
        }
    }
}

@Composable
private fun GroupList(
    groups: List<Pair<String, List<ShelfEntry>>>,
    emptyText: String,
    onOpen: (ShelfEntry) -> Unit,
    onLong: (ShelfEntry) -> Unit
) {
    var open by remember { mutableStateOf<String?>(null) }
    val current = groups.firstOrNull { it.first == open }
    if (current != null) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().clickable { open = null }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", color = accent, fontSize = 22.sp)
                Spacer(Modifier.width(8.dp))
                Text(current.first, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${current.second.size}", color = secondaryText)
            }
            Box(Modifier.weight(1f)) { EntryGrid(orderedShelf(current.second), onOpen, onLong) }
        }
    } else if (groups.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(emptyText, color = secondaryText, textAlign = TextAlign.Center)
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(groups, key = { it.first }) { (name, list) ->
                Row(
                    Modifier.fillMaxWidth().clickable { open = name }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-18).dp)) {
                        list.take(3).forEach { e ->
                            ShelfCover(
                                e.cover, e.title, e.author,
                                Modifier.width(44.dp).height(64.dp).clip(RoundedCornerShape(5.dp)).border(1.dp, screenBg, RoundedCornerShape(5.dp))
                            )
                        }
                    }
                    Spacer(Modifier.width(if (list.size > 1) 30.dp else 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${list.size} ${if (list.size == 1) "title" else "titles"}", color = secondaryText, fontSize = 12.sp)
                    }
                    Text("›", color = secondaryText, fontSize = 20.sp)
                }
            }
        }
    }
}

private fun entryId(entry: ShelfEntry): String =
    entry.book?.let { "book:" + it.file.absolutePath + "#" + it.sectionPrefix }
        ?: entry.audio?.let { "audio:" + it.absolutePath }
        ?: entry.pdf?.let { "pdf:" + it.absolutePath }
        ?: "comic:" + entry.comic!!.absolutePath

private fun manualCoverFile(context: android.content.Context, entry: ShelfEntry): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(entryId(entry).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "manual_covers").apply { mkdirs() }, "$digest.jpg")
}

/**
 * Persistent, size-bounded document thumbnails. Manual covers always win.
 * Cache keys include file size and modification time so replaced documents
 * cannot silently keep old artwork.
 */
// Presentation-only cleanup. Keep original filenames and file paths untouched.
private fun readableDocumentTitle(file: File, comic: Boolean): String {
    // Display names only: never rename files or disturb reading progress.
    var title = file.nameWithoutExtension
        .replace(Regex("^\\d{10,17}_"), "")
        .replace('_', ' ')
        .replace(Regex("(?i)^(?:www\\.)?oceanofpdf(?:\\.com)?[\\s._-]*"), "")
        .replace(Regex("(?i)\\s*\\((?:digital|empire|kileko[- ]empire|scan|scanned|webrip|retail|20\\d{2})\\)"), " ")
        .replace(Regex("(?i)\\s*\\[(?:digital|scan|retail|20\\d{2})\\]"), " ")
        .replace(Regex("(?i)\\s+(?:digital|kileko[- ]empire|empire)\\b.*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '-', '.', '_')
    if (comic) {
        val issue = Regex("(?i)^(.+?)\\s+#?0*(\\d{1,4})(?:\\s*\\(?20\\d{2}\\)?)?$").matchEntire(title)
        if (issue != null) {
            title = "ISSUE_TITLE #ISSUE_NUMBER"
                .replace("ISSUE_TITLE", issue.groupValues[1].trim())
                .replace("ISSUE_NUMBER", issue.groupValues[2].toInt().toString())
        }
    }
    return title.trim().ifBlank { if (comic) "Comic" else "PDF Document" }
}

private fun cachedDocumentCover(context: android.content.Context, entry: ShelfEntry): Bitmap? {
    val file = entry.pdf ?: entry.comic ?: return null
    if (!file.isFile) return null
    val id = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
    val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        .joinToString("") { "%02x".format(it) }
    val folder = File(context.cacheDir, "document_covers").apply { mkdirs() }
    val target = File(folder, "$digest.jpg")
    fun decode(): Bitmap? = BitmapFactory.decodeFile(target.absolutePath)
    if (target.isFile) decode()?.let { return it }
    val image = if (entry.pdf != null) pdfCover(file) else comicFirstPageCover(file)
    if (image != null) {
        val temp = File(folder, "$digest.tmp")
        try {
            temp.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            if (!temp.renameTo(target)) temp.copyTo(target, overwrite = true)
        } finally { temp.delete() }
    }
    return image
}

private fun comicFirstPageCover(file: File): Bitmap? = ZipFile(file).use { zip ->
    val first = zip.entries().asSequence()
        .filter { !it.isDirectory && !it.name.startsWith("__MACOSX/") &&
            !it.name.split('/').any { part -> part.startsWith(".") } &&
            it.name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp") }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) {
            it.name.replace(Regex("\\d+")) { m -> m.value.padStart(12, '0') }
        }).firstOrNull() ?: return@use null
    if (first.size > 35_000_000L) return@use null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    zip.getInputStream(first).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
    var sample = 1
    while (bounds.outWidth / sample > 420 || bounds.outHeight / sample > 640) sample *= 2
    zip.getInputStream(first).use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }
}

/** Audiobooks with a saved spot, most recently listened first, so you can pick up where you left off. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueRow(entries: List<ShelfEntry>, onOpen: (ShelfEntry) -> Unit, accent: Color) {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("reading", android.content.Context.MODE_PRIVATE)
    // Bumped when a card is hidden so the row recomposes. Hiding only writes "audiohide_<name>"; the saved spot and sync keys are untouched.
    var hideTick by remember { mutableStateOf(0) }
    var confirmHide by remember { mutableStateOf<ShelfEntry?>(null) }
    val resumable = entries.filter { it.audio != null }
        .map { it to prefs.getInt("audio_" + it.audio!!.name, 0) }
        .filter { it.second > 10_000 }
        .filter { hideTick >= 0 && prefs.getLong("audiots_" + it.first.audio!!.name, 0L) > prefs.getLong("audiohide_" + it.first.audio!!.name, 0L) }
        .sortedByDescending { prefs.getLong("audiots_" + it.first.audio!!.name, 0L) }
        .take(4)
    confirmHide?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmHide = null },
            title = { Text("Remove from Continue listening?") },
            text = { Text("\"${e.title}\" stays in your library and keeps your place. It will show up here again if you listen to it.") },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().putLong("audiohide_" + e.audio!!.name, System.currentTimeMillis()).apply()
                    hideTick++
                    confirmHide = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmHide = null }) { Text("Cancel") } }
        )
    }
    if (resumable.isEmpty()) return
    val p = ghostLook.palette
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Continue listening", color = p.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if(resumable.size > 1) Text("${resumable.size} books", color = p.muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = (maxWidth - 32.dp).coerceIn(248.dp, 435.dp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                resumable.forEach { (entry, pos) ->
                    val progress = if (entry.durationMs > 0L) (pos.toFloat() / entry.durationMs).coerceIn(0f, 1f) else null
                    Row(
                        Modifier.width(cardWidth).clip(RoundedCornerShape(14.dp))
                            .background(Brush.horizontalGradient(listOf(p.surface, p.raised)))
                            .border(1.dp, p.accent.copy(alpha = .75f), RoundedCornerShape(14.dp))
                            .combinedClickable(onClick = { onOpen(entry) }, onLongClick = { confirmHide = entry })
                            .padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ShelfCover(entry.cover, entry.title, entry.author, Modifier.size(78.dp).clip(RoundedCornerShape(8.dp)), fit = true)
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(7.dp))
                            val t = pos / 1000
                            val remaining = (entry.durationMs - pos).coerceAtLeast(0L) / 60_000L
                            Text(if (progress != null) "${(progress*100).toInt()}%  ·  ${remaining/60}h ${remaining%60}m left" else "%d:%02d:%02d in".format(t / 3600, t / 60 % 60, t % 60),
                                color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (progress != null) {
                                Spacer(Modifier.height(7.dp))
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)), color = p.accent, trackColor = p.line)
                            }
                        }
                        Spacer(Modifier.width(9.dp))
                        Box(Modifier.size(38.dp).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
                            GhostIcon(GhostGlyph.PLAY, p.onAccent, 21.dp)
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

/** My Library: cover tiles with Books, Authors and Series tabs, and search. */
@Composable
internal fun LibraryScreen(
    books: List<Book>,
    audio: List<File>,
    pdfs: List<File>,
    comics: List<File>,
    imageBooks: List<ImageFolderBook>,
    onOpenImageBook: (ImageFolderBook) -> Unit,
    onRemoveImageBook: (ImageFolderBook) -> Unit,
    onOpenComic: (File) -> Unit,
    onDeleteComic: (File) -> Unit,
    onOpenPdf: (File) -> Unit,
    onDeletePdf: (File) -> Unit,
    onOpenBook: (Book) -> Unit,
    onDeleteBook: (Book) -> Unit,
    onOpenAudio: (File) -> Unit,
    onDeleteAudio: (File) -> Unit
) {
    val context = LocalContext.current
    val orderPrefs = remember { context.getSharedPreferences("ghostreader_shelf_order", android.content.Context.MODE_PRIVATE) }
    var manualOrder by remember { mutableStateOf(
        runCatching {
            val array = JSONArray(orderPrefs.getString("order", "[]"))
            (0 until array.length()).map { array.getString(it) }
        }.getOrDefault(emptyList())
    ) }
    var menuEntry by remember { mutableStateOf<ShelfEntry?>(null) }
    var exportSource by remember { mutableStateOf<File?>(null) }
    var cloudMsg by remember { mutableStateOf<String?>(null) }
    var cloudBusy by remember { mutableStateOf(false) }
    val cloudScope = androidx.compose.runtime.rememberCoroutineScope()
    var exportCover by remember { mutableStateOf<Bitmap?>(null) }
    val exportScope = androidx.compose.runtime.rememberCoroutineScope()
    val audioExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val source = exportSource
        exportSource = null
        if (uri != null && source != null) {
            exportScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        require(source.isFile && source.canRead()) { "Original audiobook file is unavailable" }
                        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            source.inputStream().buffered().use { input -> input.copyTo(output, 128 * 1024) }
                            output.flush()
                        } ?: error("Could not open destination")
                    }
                }
                android.widget.Toast.makeText(
                    context,
                    if (result.isSuccess) "Audiobook copy saved. Import it in GhostKernel." else "Export failed: ${result.exceptionOrNull()?.message}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val coverExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        val bitmap = exportCover
        exportCover = null
        if (uri != null && bitmap != null) {
            exportScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            require(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) { "Could not encode cover" }
                        } ?: error("Could not open destination")
                    }
                }
                android.widget.Toast.makeText(context,
                    if (result.isSuccess) "Cover saved. Choose it in GhostKernel's Change cover menu."
                    else "Cover export failed: ${result.exceptionOrNull()?.message}",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    var coverTarget by remember { mutableStateOf<ShelfEntry?>(null) }
    var artworkRevision by remember { mutableIntStateOf(0) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = coverTarget
        if (uri != null && target != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to read image")
                require(bytes.size <= 20_000_000) { "Image exceeds 20 MB" }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Invalid image")
                val destination = manualCoverFile(context, target)
                val temporary = File(destination.parentFile, destination.name + ".tmp")
                try {
                    temporary.outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) { "Image conversion failed" }
                    }
                    if (!temporary.renameTo(destination)) temporary.copyTo(destination, overwrite = true)
                } finally { temporary.delete() }
                artworkRevision++
            }.onFailure {
                android.widget.Toast.makeText(context, it.message ?: "Could not save cover", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        coverTarget = null
    }
    var tab by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    val loaded by produceState<List<ShelfEntry>?>(null, books, audio, pdfs, comics, artworkRevision) {
        value = withContext(Dispatchers.IO) {
            val ebooks = books.map { book ->
                val meta = runCatching { readVolumeMetadata(book) }.getOrNull()
                ShelfEntry(book, null, book.title, meta?.author.orEmpty(), meta?.cover, 0L, seriesOf(book.title))
            }
            val audios = audio.map { file ->
                val info = runCatching { readShelfAudioMetadata(file) }.getOrNull()
                val title = info?.title ?: file.nameWithoutExtension
                ShelfEntry(null, file, title, info?.author.orEmpty(), info?.cover, info?.durationMs ?: 0L, seriesOf(title))
            }
            val documents = pdfs.map { file ->
                val title = readableDocumentTitle(file, comic = false)
                val cover = null // Defer PDF thumbnail rendering; opening the shelf must not render every PDF
                ShelfEntry(null, null, title, "", cover, 0L, seriesOf(title), pdf=file)
            }
            val comicEntries = comics.map { file ->
                val title = readableDocumentTitle(file, comic = true)
                ShelfEntry(null, null, title, "", null, 0L, seriesOf(title), comic=file)
            }
            (audios + ebooks + documents + comicEntries).map { entry ->
                val coverFile = manualCoverFile(context, entry)
                val chosen = if (coverFile.exists()) runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(coverFile.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 360 || bounds.outHeight / sample > 540) sample *= 2
                    BitmapFactory.decodeFile(coverFile.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
                }.getOrNull() else null
                if (chosen != null) entry.copy(cover = chosen) else entry
            }
        }
    }

    var mediaFilter by remember { mutableStateOf("All") }
    val entries = loaded.orEmpty().filter {
        (mediaFilter=="All" || (mediaFilter=="Read" && (it.book!=null || it.pdf!=null)) || (mediaFilter=="Audio" && it.audio!=null) || (mediaFilter=="Comics" && it.comic!=null)) &&
        (query.isBlank() || it.title.contains(query, true) || it.author.contains(query, true))
    }
    val orderedEntries = remember(entries, manualOrder) {
        val byId = entries.associateBy(::entryId)
        val pinned = manualOrder.mapNotNull(byId::get)
        val pinnedIds = pinned.map(::entryId).toSet()
        pinned + orderedShelf(entries.filterNot { entryId(it) in pinnedIds })
    }
    fun moveEntry(entry: ShelfEntry, delta: Int) {
        // Capture the entire visible shelf order so one move cannot reshuffle the other titles.
        val ids = orderedEntries.map(::entryId).toMutableList()
        val old = ids.indexOf(entryId(entry))
        if (old < 0) return
        val next = (old + delta).coerceIn(0, ids.lastIndex)
        if (next == old) return
        ids.add(next, ids.removeAt(old))
        manualOrder = ids
        orderPrefs.edit().putString("order", JSONArray(ids).toString()).apply()
    }
    val open: (ShelfEntry) -> Unit = { e -> e.book?.let(onOpenBook) ?: e.audio?.let(onOpenAudio) ?: e.pdf?.let(onOpenPdf) ?: e.comic?.let(onOpenComic) }
    val long: (ShelfEntry) -> Unit = { e -> menuEntry = e }

    cloudMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { if (!cloudBusy) cloudMsg = null },
            title = { Text("Cloudflare") },
            text = { Text(msg + if (cloudBusy) "\n\nKeep this screen open until it finishes." else "") },
            confirmButton = { TextButton(onClick = { cloudMsg = null }, enabled = !cloudBusy) { Text("OK") } }
        )
    }
    menuEntry?.let { entry ->
        val position = orderedEntries.indexOfFirst { entryId(it) == entryId(entry) }
        AlertDialog(
            onDismissRequest = { menuEntry = null },
            title = { Text(entry.title) },
            text = {
                Column {
                    Text("Shelf position ${position + 1} of ${orderedEntries.size}. Arrange books your way.")
                    TextButton(onClick = {
                        coverTarget = entry
                        menuEntry = null
                        coverPicker.launch("image/*")
                    }) { Text("Change cover") }
                    if (manualCoverFile(context, entry).exists()) {
                        TextButton(onClick = {
                            manualCoverFile(context, entry).delete()
                            artworkRevision++
                            menuEntry = null
                        }) { Text("Reset cover to automatic") }
                    }
                    if (entry.audio != null) {
                        TextButton(onClick = {
                            exportSource = entry.audio
                            menuEntry = null
                            audioExport.launch(entry.title.replace(Regex("[^a-zA-Z0-9 .,'()!-]"), "").trim().ifBlank { "Audiobook" } + "." + entry.audio.extension.lowercase())
                        }) { Text("Export audiobook copy") }
                        TextButton(onClick = {
                            val file = entry.audio
                            val title = entry.title
                            val art = entry.cover
                            menuEntry = null
                            cloudBusy = true
                            cloudMsg = "Starting…"
                            val act = context as? android.app.Activity
                            act?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            cloudScope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { CloudSync.sendAudiobook(context, file, title, art) { m -> cloudMsg = m } }
                                }
                                act?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                cloudBusy = false
                                cloudMsg = res.getOrElse { "Didn't finish: " + (it.message ?: "connection problem") + ". Tap Send to Cloudflare again to resume." }
                            }
                        }) { Text("Send to Cloudflare") }
                        TextButton(onClick = {
                            val cover = entry.cover
                            if (cover == null) {
                                android.widget.Toast.makeText(context, "No cover available to export", android.widget.Toast.LENGTH_LONG).show()
                            } else {
                                exportCover = cover
                                menuEntry = null
                                coverExport.launch(entry.title.replace(Regex("[^a-zA-Z0-9 .,'()!-]"), "").trim() + " - cover.jpg")
                            }
                        }, enabled = entry.cover != null) { Text("Export cover for GhostKernel") }
                    }
                    TextButton(onClick = { moveEntry(entry, -1) }, enabled = position > 0) { Text("↑ Move up one") }
                    TextButton(onClick = { moveEntry(entry, 1) }, enabled = position in 0 until orderedEntries.lastIndex) { Text("↓ Move down one") }
                    TextButton(onClick = { moveEntry(entry, -position) }, enabled = position > 0) { Text("Move to beginning") }
                    TextButton(onClick = { moveEntry(entry, orderedEntries.lastIndex - position) }, enabled = position in 0 until orderedEntries.lastIndex) { Text("Move to end") }
                }
            },
            confirmButton = { TextButton(onClick = { menuEntry = null }) { Text("Done") } },
            dismissButton = {
                TextButton(onClick = {
                    menuEntry = null
                    entry.book?.let(onDeleteBook) ?: entry.audio?.let(onDeleteAudio) ?: entry.pdf?.let(onDeletePdf) ?: entry.comic?.let(onDeleteComic)
                }) { Text("Delete") }
            }
        )
    }
    val look = ghostLook
    val p = look.palette
    Column(Modifier.fillMaxSize().background(screenBg).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("My Library", color = p.text, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp)
                if (loaded != null) Text("${loaded.orEmpty().size + imageBooks.size} titles", color = p.muted, fontSize = 12.sp)
            }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(p.raised)
                .semantics { contentDescription = if (searching) "Close search" else "Search library" }
                .clickable { searching = !searching; if (!searching) query = "" }, contentAlignment = Alignment.Center) {
                if (searching) Text("×", color = p.accent, fontSize = 24.sp) else GhostIcon(GhostGlyph.SEARCH, p.accent, 21.dp)
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(p.raised)
                .border(1.dp, if (look.coverWall) p.accent else p.line, RoundedCornerShape(12.dp))
                .semantics { contentDescription = if (look.coverWall) "Switch to modern library" else "Switch to cover wall" }
                .clickable { look.selectWall(!look.coverWall) }, contentAlignment = Alignment.Center) {
                GhostIcon(if(look.coverWall) GhostGlyph.LIBRARY else GhostGlyph.GRID, p.accent, 21.dp)
            }
        }
        if (searching) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search titles and authors") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("All", "Read", "Audio", "Comics", "Image Books").forEach { kind ->
                FilterChip(
                    selected = mediaFilter == kind,
                    onClick = { mediaFilter = kind },
                    label = { Text(kind, fontSize = 12.sp, fontWeight = FontWeight.Medium) },
                    shape = RoundedCornerShape(24.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = panel, labelColor = secondaryText,
                        selectedContainerColor = p.accent, selectedLabelColor = p.onAccent
                    )
                )
            }
        }
        if (!look.coverWall && !searching && tab == 0 && (mediaFilter == "All" || mediaFilter == "Audio")) ContinueRow(entries, open, accent)
        if (mediaFilter != "Image Books") TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = accent) {
            listOf("Books", "Authors", "Series").forEachIndexed { index, label ->
                Tab(selected = tab == index, onClick = { tab = index }, text = {
                    Text(label, fontWeight = if (tab == index) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.sp)
                })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                mediaFilter=="Image Books" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ImageFolderShelf(imageBooks.filter { query.isBlank() || it.title.contains(query,true) },onOpenImageBook,onRemoveImageBook)
                }
                loaded == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = accent) }
                tab == 0 -> if (entries.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (query.isBlank()) "Your library is waiting. Open Downloads to add books." else "Nothing matches that search.",
                            color = secondaryText,
                            textAlign = TextAlign.Center
                        )
                    }
                } else EntryGrid(orderedEntries, open, long)

                tab == 1 -> GroupList(
                    groups = entries.groupBy { it.author.ifBlank { "Unknown author" } }
                        .toList().sortedBy { it.first.lowercase() },
                    emptyText = "No authors yet.",
                    onOpen = open, onLong = long
                )

                else -> GroupList(
                    groups = entries.filter { it.series.isNotBlank() }.groupBy { it.series }
                        .toList().sortedBy { it.first.lowercase() },
                    emptyText = "No series found yet. Books titled like \"Name Book 2\" are grouped automatically.",
                    onOpen = open, onLong = long
                )
            }
        }
    }
}
