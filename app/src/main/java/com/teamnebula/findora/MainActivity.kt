package com.teamnebula.findora
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    private val vm: VM by viewModels()
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent { App(vm) }
    }
}

@Composable fun App(vm: VM) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("findora", Context.MODE_PRIVATE) }
    var palName by remember { mutableStateOf(prefs.getString("theme", PALS[0].name) ?: PALS[0].name) }
    val pal = PALS.firstOrNull { it.name == palName } ?: PALS[0]
    fun setTheme(n: String) { palName = n; prefs.edit().putString("theme", n).apply() }
    val toggle = {
        if (pal.dark) setTheme(prefs.getString("light", PALS[0].name) ?: PALS[0].name)
        else { prefs.edit().putString("light", pal.name).apply(); setTheme("Obsidian") }
    }
    val view = LocalView.current
    SideEffect {
        val c = WindowCompat.getInsetsController((view.context as Activity).window, view)
        c.isAppearanceLightStatusBars = !pal.dark; c.isAppearanceLightNavigationBars = !pal.dark
    }
    val perms = remember {
        val l = arrayListOf<String>()
        when {
            Build.VERSION.SDK_INT >= 34 -> { l.add(Manifest.permission.READ_MEDIA_IMAGES); l.add(Manifest.permission.READ_MEDIA_VIDEO); l.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) }
            Build.VERSION.SDK_INT >= 33 -> { l.add(Manifest.permission.READ_MEDIA_IMAGES); l.add(Manifest.permission.READ_MEDIA_VIDEO) }
            else -> l.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        l.toTypedArray()
    }
    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    fun ok(): Boolean = if (Build.VERSION.SDK_INT >= 33)
        (has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO)) || (Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    else has(Manifest.permission.READ_EXTERNAL_STORAGE)
    var granted by remember { mutableStateOf(ok()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = ok() }
    LaunchedEffect(granted) { if (granted) vm.start() }
    val scheme = if (pal.dark) darkColorScheme(primary = pal.accent, background = pal.bg, surface = pal.bg2, onBackground = pal.text, onSurface = pal.text)
                 else lightColorScheme(primary = pal.accent, background = pal.bg, surface = pal.bg2, onBackground = pal.text, onSurface = pal.text)
    MaterialTheme(colorScheme = scheme) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(pal.bg, pal.bg2)))) {
            ConstellationBackground(pal)
            if (granted) Main(vm, pal, { setTheme(it) }, toggle) else Gate(pal) { launcher.launch(perms) }
        }
    }
}

// ---------- Background: dot matrix + constellation (same motif as the Streamlit app) ----------
private val STAR_DOTS = listOf(Triple(30f, 40f, 2f), Triple(120f, 90f, 1.4f), Triple(210f, 30f, 2.2f), Triple(300f, 110f, 1.5f), Triple(380f, 60f, 1.8f),
    Triple(60f, 190f, 1.6f), Triple(170f, 230f, 2.4f), Triple(260f, 180f, 1.4f), Triple(350f, 250f, 2f), Triple(90f, 330f, 1.8f),
    Triple(200f, 360f, 1.5f), Triple(310f, 340f, 2.2f), Triple(400f, 390f, 1.4f), Triple(20f, 270f, 1.3f))
private val STAR_LINES = listOf(listOf(30f, 40f, 120f, 90f), listOf(120f, 90f, 210f, 30f), listOf(210f, 30f, 300f, 110f), listOf(300f, 110f, 380f, 60f),
    listOf(60f, 190f, 170f, 230f), listOf(170f, 230f, 260f, 180f), listOf(260f, 180f, 350f, 250f),
    listOf(90f, 330f, 200f, 360f), listOf(200f, 360f, 310f, 340f), listOf(310f, 340f, 400f, 390f))

@Composable fun ConstellationBackground(pal: Pal) {
    val star = if (pal.dark) Color.White else pal.accent
    Canvas(Modifier.fillMaxSize()) {
        val sp = 24.dp.toPx(); val r = 1.dp.toPx()
        val dot = pal.accent.copy(alpha = if (pal.dark) 0.14f else 0.16f)
        var y = sp / 2
        while (y < size.height) { var x = sp / 2; while (x < size.width) { drawCircle(dot, r, Offset(x, y)); x += sp }; y += sp }
        val band = size.height * 0.30f
        fun px(x: Float) = x / 420f * size.width
        fun py(yv: Float, top: Boolean) = if (top) yv / 420f * band else size.height - yv / 420f * band
        for (top in listOf(true, false)) {
            for (l in STAR_LINES) drawLine(star.copy(alpha = 0.2f), Offset(px(l[0]), py(l[1], top)), Offset(px(l[2]), py(l[3], top)), strokeWidth = 1.dp.toPx())
            for ((x, yv, rr) in STAR_DOTS) {
                val c = Offset(px(x), py(yv, top))
                drawCircle(star.copy(alpha = 0.08f), rr * 4.dp.toPx(), c)
                drawCircle(star.copy(alpha = 0.55f), rr * 1.1.dp.toPx(), c)
            }
        }
    }
}

@Composable fun ThemeIcon(dark: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2); val m = size.minDimension
        if (dark) {
            drawCircle(color, m * 0.2f, c)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0); val r1 = m * 0.32f; val r2 = m * 0.46f
                drawLine(color, Offset(c.x + (r1 * cos(a)).toFloat(), c.y + (r1 * sin(a)).toFloat()),
                    Offset(c.x + (r2 * cos(a)).toFloat(), c.y + (r2 * sin(a)).toFloat()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
        } else {
            val p1 = Path().apply { addOval(Rect(c, m * 0.36f)) }
            val p2 = Path().apply { addOval(Rect(Offset(c.x + m * 0.16f, c.y - m * 0.1f), m * 0.32f)) }
            drawPath(Path.combine(PathOperation.Difference, p1, p2), color)
        }
    }
}

@Composable fun Gate(pal: Pal, onAllow: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)))
        Spacer(Modifier.height(20.dp)); Text("Findora", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = pal.text)
        Spacer(Modifier.height(12.dp))
        Text("Find any memory. Just describe it.\n\nFindora needs access to your photos and videos to index them. Everything stays on this phone. Choose \"Allow all\" so the whole gallery is searchable.", color = pal.muted)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAllow, colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = Color.White)) { Text("Allow gallery access") }
    }
}

private fun fmtK(n: Int) = if (n >= 1000) "%.1fk".format(n / 1000.0) else "$n"
private fun fmtT(ms: Long) = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalTextApi::class)
@Composable fun Main(vm: VM, pal: Pal, onTheme: (String) -> Unit, onToggle: () -> Unit) {
    val s by vm.ui.collectAsState(); val eng by Engine.state.collectAsState()
    val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current
    val loader = remember { ImageLoader.Builder(ctx).components { add(VideoFrameDecoder.Factory()) }.build() }
    var menu by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Hit?>(null) }
    val grad = Brush.horizontalGradient(listOf(pal.accent2, pal.accent))
    val pill = RoundedCornerShape(50)
    val status = when {
        eng.error != null || s.error != null -> "Needs attention"
        !eng.ready -> "Loading AI…"
        eng.total > 0 && eng.done < eng.total -> "${fmtK(eng.done)} / ${fmtK(eng.total)} indexed"
        else -> "AI Ready"
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)))
            Spacer(Modifier.width(8.dp)); Text("Findora", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = pal.text)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                Row(Modifier.clip(pill).background(pal.card).border(1.dp, pal.stroke, pill).padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (eng.ready) Color(0xFF10B981) else pal.accent2))
                    Spacer(Modifier.width(6.dp)); Text(status, fontSize = 11.sp, color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            ThemeIcon(pal.dark, pal.accent, Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onToggle).padding(4.dp))
            Spacer(Modifier.width(6.dp))
            Box {
                Text("Theme ▾", fontSize = 12.sp, color = pal.accent, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(pill).border(1.dp, pal.accent, pill).clickable { menu = true }.padding(horizontal = 10.dp, vertical = 6.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    PALS.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { onTheme(p.name); menu = false }) }
                }
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(110.dp), modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {

            if (s.upd.available) item(key = "update", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(grad).clickable { vm.installUpdate(ctx) }.padding(14.dp)) {
                    Text("New Design Update Ready — Tap to Install", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    val note = when { s.upd.busy -> "Downloading… ${s.upd.progress.coerceAtLeast(0)}%"; s.upd.note != null -> s.upd.note; else -> "Your indexed photos stay as they are." }
                    Text(note ?: "", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                }
            }

            item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(buildAnnotatedString {
                        append("Search your ")
                        withStyle(SpanStyle(brush = grad)) { append("memories") }
                    }, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = pal.text, textAlign = TextAlign.Center, lineHeight = 36.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Describe a photo the way you remember it. No filenames, no endless scrolling.", fontSize = 14.sp, color = pal.muted, textAlign = TextAlign.Center)
                }
            }

            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp).shadow(10.dp, pill, ambientColor = pal.accent, spotColor = pal.accent)
                    .clip(pill).background(pal.field).border(1.5.dp, pal.stroke, pill).padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(value = s.query, onValueChange = vm::setQuery, singleLine = true, modifier = Modifier.weight(1f),
                        textStyle = TextStyle(color = pal.text, fontSize = 15.sp), cursorBrush = SolidColor(pal.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.search() }),
                        decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (s.query.isEmpty()) Text("A magenta flower on...", color = pal.muted, fontSize = 15.sp); inner() } })
                    if (s.query.isNotEmpty() || s.similarOf != null) Text("✕", color = pal.muted, fontSize = 16.sp,
                        modifier = Modifier.clip(CircleShape).clickable { vm.runQuery("") }.padding(8.dp))
                    Box(Modifier.clip(pill).background(grad).clickable { vm.search() }.padding(horizontal = 16.dp, vertical = 11.dp)) {
                        Text("→ Search", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }

            item(key = "vibe", span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("✨ Vibe Check", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                        modifier = Modifier.clip(pill).background(grad).clickable { haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.vibe() }.padding(horizontal = 14.dp, vertical = 8.dp))
                    listOf(-1 to "All", 0 to "Photos", 1 to "Videos").forEach { (f, l) ->
                        FilterChip(selected = s.filter == f, onClick = { vm.setFilter(f) }, label = { Text(l, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(labelColor = pal.text, selectedLabelColor = pal.text, selectedContainerColor = pal.accent.copy(alpha = 0.22f)))
                    }
                }
            }

            item(key = "moods", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(MOODS.size) { i ->
                        val sel = s.mood == i
                        Text(MOODS[i].first, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else pal.text,
                            modifier = Modifier.clip(pill).then(if (sel) Modifier.background(grad) else Modifier.background(pal.card).border(1.dp, pal.stroke, pill))
                                .clickable { vm.mood(i) }.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }

            if (s.error != null || eng.error != null) item(key = "err", span = { GridItemSpan(maxLineSpan) }) {
                Text(s.error ?: eng.error ?: "", color = Color(0xFFDC2626), fontSize = 13.sp)
            }
            item(key = "msg", span = { GridItemSpan(maxLineSpan) }) {
                Text(s.msg, fontSize = 13.sp, color = pal.muted)
            }

            if (s.query.isBlank() && s.similarOf == null) {
                item(key = "suggest", span = { GridItemSpan(maxLineSpan) }) {
                    val colors = listOf(pal.accent, pal.accent2, Color(0xFFF59E0B), Color(0xFFEC4899), Color(0xFF10B981), Color(0xFFF97316))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SUGGESTIONS.chunked(2).forEachIndexed { r, row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEachIndexed { c, t ->
                                    val col = colors[r * 2 + c]
                                    Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text, textAlign = TextAlign.Center,
                                        modifier = Modifier.weight(1f).clip(pill).background(pal.card).border(2.dp, col, pill).clickable { vm.runQuery(t) }.padding(vertical = 10.dp))
                                }
                            }
                        }
                    }
                }
                if (s.spotlight.isNotEmpty()) item(key = "rediscover", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text("Rediscover Your Camera Roll", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = pal.text, modifier = Modifier.padding(bottom = 8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(s.spotlight, key = { it.mediaId }) { sp ->
                                Box(Modifier.size(132.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, pal.stroke, RoundedCornerShape(18.dp)).background(pal.card)
                                    .clickable { preview = Hit(sp.mediaId, sp.type, sp.tMs, 0f) }) {
                                    AsyncImage(model = ImageRequest.Builder(ctx).data(uriOf(sp.mediaId, sp.type)).videoFrameMillis(sp.tMs).crossfade(true).build(),
                                        imageLoader = loader, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    if (sp.date.isNotEmpty()) Text(sp.date, fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                                        .clip(RoundedCornerShape(10.dp)).background(Color(0x66FFFFFF)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                                }
                            }
                        }
                    }
                }
            }

            items(s.results, key = { "${it.mediaId}_${it.tMs}" }) { h ->
                Tile(h, loader, pal, s.pinned.contains(h.mediaId), Modifier.animateItemPlacement()) { preview = h }
            }
        }
    }
    preview?.let { h ->
        Preview(h, loader, pal, s.pinned.contains(h.mediaId), onPin = { vm.togglePin(h.mediaId) }, onSimilar = { preview = null; vm.similar(h) }, onClose = { preview = null })
    }
}

@Composable fun Tile(h: Hit, loader: ImageLoader, pal: Pal, pinned: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    val badge = Modifier.background(Color(0xCC090A0F), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
    Box(modifier.aspectRatio(1f).alpha(if (h.score > 0f && h.score < WEAK_SCORE) 0.55f else 1f).clip(shape).border(1.dp, pal.stroke, shape).background(pal.card).clickable(onClick = onClick)) {
        AsyncImage(model = ImageRequest.Builder(ctx).data(uriOf(h.mediaId, h.type)).videoFrameMillis(h.tMs).crossfade(true).build(),
            imageLoader = loader, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (h.score > 0f) Text("%.2f".format(h.score), fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(6.dp).then(badge))
        if (pinned) Text("★", fontSize = 12.sp, color = Color(0xFFFBBF24), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
        if (h.type == 1) Text("▶ " + fmtT(h.tMs), fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).then(badge))
    }
}

@Composable fun Preview(h: Hit, loader: ImageLoader, pal: Pal, pinned: Boolean, onPin: () -> Unit, onSimilar: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(24.dp)
    val grad = Brush.horizontalGradient(listOf(pal.accent2, pal.accent))
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xCC000000)).clickable(onClick = onClose).padding(16.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.clip(shape).background(if (pal.dark) Color(0xEE1A1B26) else Color(0xEEFFFFFF)).border(1.dp, pal.stroke, shape)
                .pointerInput(Unit) { detectTapGestures { } }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AsyncImage(model = ImageRequest.Builder(ctx).data(uriOf(h.mediaId, h.type)).videoFrameMillis(h.tMs).crossfade(true).build(),
                    imageLoader = loader, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(16.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (h.type == 1) "Video · ${fmtT(h.tMs)}" else "Photo", fontSize = 12.sp, color = pal.text,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(pal.accent.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp))
                    if (h.score > 0f) Text("match %.2f".format(h.score), fontSize = 12.sp, color = pal.text,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(pal.accent2.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { share(ctx, h) }, modifier = Modifier.weight(1f)) { Text("Share", fontSize = 13.sp, color = pal.text) }
                    OutlinedButton(onClick = { openIn(ctx, h) }, modifier = Modifier.weight(1f)) { Text("Open in Gallery", fontSize = 13.sp, color = pal.text, maxLines = 1) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(grad).clickable(onClick = onSimilar).padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("✨ Find Similar Vibe", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = onPin) { Text(if (pinned) "★ Pinned" else "☆ Pin", fontSize = 13.sp, color = pal.text) }
                }
            }
        }
    }
}

private fun openIn(ctx: Context, h: Hit) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(h.mediaId, h.type), if (h.type == 1) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) { }
}

private fun share(ctx: Context, h: Hit) {
    try {
        val i = Intent(Intent.ACTION_SEND).setType(if (h.type == 1) "video/*" else "image/*")
            .putExtra(Intent.EXTRA_STREAM, uriOf(h.mediaId, h.type)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) { }
}
