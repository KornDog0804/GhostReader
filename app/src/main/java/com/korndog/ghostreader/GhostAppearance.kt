package com.korndog.ghostreader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Presentation preferences are deliberately isolated from reading, audio and backup keys. */
internal data class GhostPalette(
    val id: String, val name: String, val note: String,
    val bg: Color, val surface: Color, val raised: Color, val line: Color,
    val accent: Color, val hot: Color, val onAccent: Color, val text: Color, val muted: Color
)

internal val ghostPalettes = listOf(
    GhostPalette("purple", "KornDog Purple", "Signature neon", Color(0xFF090710), Color(0xFF15101F), Color(0xFF231633), Color(0xFF4C345D),
        Color(0xFFDC83FF), Color(0xFFA74DF1), Color(0xFF170421), Color(0xFFF7F3FB), Color(0xFFBDB3CC)),
    GhostPalette("green", "Radioactive Green", "High-voltage green", Color(0xFF080D08), Color(0xFF111B12), Color(0xFF1E2E16), Color(0xFF38562B),
        Color(0xFFB5F75D), Color(0xFF72BB2D), Color(0xFF111B06), Color(0xFFF2F8ED), Color(0xFFB3C4AD)),
    GhostPalette("noir", "Vinyl Noir", "Midnight monochrome", Color(0xFF09090B), Color(0xFF161619), Color(0xFF242428), Color(0xFF44444A),
        Color(0xFFE4E1E9), Color(0xFFB7B3C2), Color(0xFF141417), Color(0xFFF5F4F7), Color(0xFFB5B3BD))
)

internal data class GhostLook(
    val palette: GhostPalette, val coverWall: Boolean, val iconStyle: String,
    val selectTheme: (String) -> Unit = {},
    val selectWall: (Boolean) -> Unit = {},
    val selectIcons: (String) -> Unit = {}
)
private val LocalGhostLook = staticCompositionLocalOf { GhostLook(ghostPalettes[0], false, "modern") }
internal val ghostLook: GhostLook
    @Composable get() = LocalGhostLook.current

@Composable
internal fun GhostAppearance(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ghostreader_appearance_v1", 0) }
    var theme by remember { mutableStateOf(prefs.getString("palette", "purple") ?: "purple") }
    var wall by remember { mutableStateOf(prefs.getBoolean("cover_wall", false)) }
    var icons by remember { mutableStateOf(prefs.getString("icon_style", "modern") ?: "modern") }
    val p = ghostPalettes.firstOrNull { it.id == theme } ?: ghostPalettes.first()
    val look = GhostLook(p, wall, icons,
        selectTheme = { id -> if (ghostPalettes.any { it.id == id }) { theme = id; prefs.edit().putString("palette", id).apply() } },
        selectWall = { value -> wall = value; prefs.edit().putBoolean("cover_wall", value).apply() },
        selectIcons = { id -> if (id in listOf("classic", "audio", "modern")) { icons = id; prefs.edit().putString("icon_style", id).apply() } })
    CompositionLocalProvider(LocalGhostLook provides look) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.raised, onPrimaryContainer = p.text,
                secondary = p.accent, onSecondary = p.onAccent, secondaryContainer = p.raised, onSecondaryContainer = p.text,
                background = p.bg, onBackground = p.text, surface = p.surface, onSurface = p.text,
                surfaceVariant = p.raised, onSurfaceVariant = p.muted, outline = p.line, outlineVariant = p.line,
                surfaceContainer = p.surface, surfaceContainerHigh = p.raised
            ),
            content = content
        )
    }
}

internal enum class GhostGlyph { LIBRARY, DOWNLOAD, SEARCH, SETTINGS, PLAY, PAUSE, PLUS, BACK, GRID, BOOKMARK, MOON, REPLAY, FORWARD, CHECK }

/** Small native canvas icons, without adding an icon-library dependency. */
@Composable
internal fun GhostIcon(glyph: GhostGlyph, color: Color, sizeDp: Dp = 24.dp, libraryStyle: String = "modern") {
    Canvas(Modifier.size(sizeDp)) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        fun pt(x: Float, y: Float) = Offset(x*u, y*u)
        fun seg(x: Float, y: Float, x2: Float, y2: Float) = drawLine(color, pt(x,y), pt(x2,y2), sw, cap = StrokeCap.Round)
        fun outline(points: List<Pair<Float,Float>>, closed: Boolean = false, filled: Boolean = false) {
            val path = Path().apply {
                moveTo(points.first().first*u, points.first().second*u)
                points.drop(1).forEach { (x,y) -> lineTo(x*u,y*u) }
                if (closed) close()
            }
            if (filled) drawPath(path, color) else drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round))
        }
        when(glyph) {
            GhostGlyph.LIBRARY -> when(libraryStyle) {
                "classic" -> {
                    outline(listOf(3f to 4f, 8f to 4f, 12f to 7f, 16f to 4f, 21f to 4f, 21f to 19f, 16f to 19f, 12f to 21f, 8f to 19f, 3f to 19f), true)
                    seg(12f,7f,12f,21f)
                }
                "audio" -> {
                    drawArc(color,180f,180f,false,pt(3f,3f),Size(18f*u,18f*u),style=Stroke(sw,cap=StrokeCap.Round))
                    drawRoundRect(color,pt(2f,11f),Size(5f*u,9f*u),CornerRadius(2f*u),style=Stroke(sw))
                    drawRoundRect(color,pt(17f,11f),Size(5f*u,9f*u),CornerRadius(2f*u),style=Stroke(sw))
                }
                else -> {
                    outline(listOf(12f to 3f,22f to 8f,12f to 13f,2f to 8f),true)
                    outline(listOf(2f to 12f,12f to 17f,22f to 12f))
                    outline(listOf(2f to 16f,12f to 21f,22f to 16f))
                }
            }
            GhostGlyph.DOWNLOAD -> { seg(12f,3f,12f,15f); seg(7f,10f,12f,15f); seg(17f,10f,12f,15f); outline(listOf(3f to 17f,3f to 21f,21f to 21f,21f to 17f)) }
            GhostGlyph.SEARCH -> { drawCircle(color,6.8f*u,pt(10f,10f),style=Stroke(sw)); seg(15f,15f,21f,21f) }
            GhostGlyph.SETTINGS -> {
                drawCircle(color,8f*u,pt(12f,12f),style=Stroke(sw)); drawCircle(color,3f*u,pt(12f,12f),style=Stroke(sw))
                for(i in 0 until 8) { val a = i*Math.PI/4; val x=kotlin.math.cos(a).toFloat(); val y=kotlin.math.sin(a).toFloat(); seg(12+8*x,12+8*y,12+11*x,12+11*y) }
            }
            GhostGlyph.PLAY -> outline(listOf(8f to 4f,20f to 12f,8f to 20f),true,true)
            GhostGlyph.PAUSE -> { drawRoundRect(color,pt(5f,4f),Size(5f*u,16f*u),CornerRadius(1f*u));drawRoundRect(color,pt(14f,4f),Size(5f*u,16f*u),CornerRadius(1f*u)) }
            GhostGlyph.PLUS -> { seg(12f,4f,12f,20f);seg(4f,12f,20f,12f) }
            GhostGlyph.BACK -> { seg(20f,12f,4f,12f);seg(4f,12f,11f,5f);seg(4f,12f,11f,19f) }
            GhostGlyph.GRID -> for(x in listOf(3f,13f)) for(y in listOf(3f,13f)) drawRoundRect(color,pt(x,y),Size(8f*u,8f*u),CornerRadius(1f*u),style=Stroke(sw))
            GhostGlyph.BOOKMARK -> outline(listOf(6f to 3f,18f to 3f,18f to 21f,12f to 16f,6f to 21f),true)
            GhostGlyph.MOON -> {
                val path = Path().apply { moveTo(15f*u,3f*u); cubicTo(3f*u,1f*u,0f*u,17f*u,11f*u,21f*u); cubicTo(18f*u,24f*u,22f*u,17f*u,22f*u,13f*u); cubicTo(14f*u,17f*u,9f*u,10f*u,15f*u,3f*u); close() }
                drawPath(path,color,style=Stroke(sw))
            }
            GhostGlyph.REPLAY -> { drawArc(color, -110f, -285f,false,pt(4f,4f),Size(16f*u,16f*u),style=Stroke(sw, cap=StrokeCap.Round));seg(4f,3f,4f,9f);seg(4f,9f,10f,9f) }
            GhostGlyph.FORWARD -> { drawArc(color,-70f,285f,false,pt(4f,4f),Size(16f*u,16f*u),style=Stroke(sw, cap=StrokeCap.Round));seg(20f,3f,20f,9f);seg(20f,9f,14f,9f) }
            GhostGlyph.CHECK -> { seg(5f,12f,10f,17f);seg(10f,17f,20f,7f) }
        }
    }
}

@Composable
internal fun GhostAppearancePanel() {
    val look = ghostLook
    val p = look.palette
    Text("Appearance", style = MaterialTheme.typography.titleLarge, color = p.text, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    ghostPalettes.forEach { option ->
        val selected = option.id == p.id
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.horizontalGradient(listOf(option.surface, option.raised, option.hot.copy(alpha = .24f))))
            .border(if (selected) 1.5.dp else 1.dp, if (selected) option.accent else option.line, RoundedCornerShape(14.dp))
            .selectable(selected = selected, role = Role.RadioButton) { look.selectTheme(option.id) }
            .padding(horizontal = 13.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(option.accent), contentAlignment = Alignment.Center) {
                if(selected) GhostIcon(GhostGlyph.CHECK, option.onAccent, 20.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(option.name, color = option.text, fontWeight = FontWeight.SemiBold)
                Text(option.note, color = option.muted, fontSize = 12.sp)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("Library layout", color = p.text, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "Modern library", true to "Cover wall").forEach { (wall,label) ->
            FilterChip(selected = look.coverWall == wall, onClick = { look.selectWall(wall) }, label = { Text(label, fontSize = 12.sp) }, modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("Navigation icons", color = p.text, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("classic" to "Classic", "audio" to "Audio", "modern" to "Modern").forEach { (id,label) ->
            val chosen = look.iconStyle == id
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(p.surface)
                .border(1.dp, if(chosen) p.accent else p.line, RoundedCornerShape(12.dp))
                .selectable(selected = chosen, role = Role.RadioButton) { look.selectIcons(id) }.padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                GhostIcon(GhostGlyph.LIBRARY, if(chosen) p.accent else p.muted, 27.dp, id)
                Text(label, color = if(chosen) p.accent else p.muted, fontSize = 12.sp)
            }
        }
    }
    Spacer(Modifier.height(24.dp))
    HorizontalDivider(color = p.line)
    Spacer(Modifier.height(22.dp))
}
