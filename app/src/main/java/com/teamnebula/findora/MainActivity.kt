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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis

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
    val view = LocalView.current
    SideEffect {
        val c = WindowCompat.getInsetsController((view.context as Activity).window, view)
        c.isAppearanceLightStatusBars = !pal.dark; c.isAppearanceLightNavigationBars = !pal.dark
    }
    val perms = remember {
        when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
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
            if (granted) Main(vm, pal) { palName = it; prefs.edit().putString("theme", it).apply() } else Gate(pal) { launcher.launch(perms) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Main(vm: VM, pal: Pal, onTheme: (String) -> Unit) {
    val s by vm.ui.collectAsState(); val ctx = LocalContext.current
    val loader = remember { ImageLoader.Builder(ctx).components { add(VideoFrameDecoder.Factory()) }.build() }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(10.dp)); Text("Findora", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = pal.accent)
            Spacer(Modifier.weight(1f))
            Box {
                TextButton(onClick = { menu = true }) { Text("Theme", color = pal.accent2) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    PALS.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { onTheme(p.name); menu = false }) }
                }
            }
        }
        OutlinedTextField(value = s.query, onValueChange = vm::setQuery, modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Describe a photo or video…", color = pal.muted) }, shape = RoundedCornerShape(30.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pal.accent, unfocusedBorderColor = pal.stroke,
                focusedTextColor = pal.text, unfocusedTextColor = pal.text, cursorColor = pal.accent,
                focusedContainerColor = pal.field, unfocusedContainerColor = pal.field),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.search() }))
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-1 to "All", 0 to "Photos", 1 to "Videos").forEach { (f, l) ->
                FilterChip(selected = s.filter == f, onClick = { vm.setFilter(f) }, label = { Text(l) },
                    colors = FilterChipDefaults.filterChipColors(labelColor = pal.text, selectedLabelColor = pal.text, selectedContainerColor = pal.accent.copy(alpha = 0.22f)))
            }
        }
        if (s.total > 0 && s.done < s.total) {
            LinearProgressIndicator(progress = { s.done / s.total.toFloat() }, modifier = Modifier.fillMaxWidth(), color = pal.accent, trackColor = pal.stroke)
            Text("Indexing ${s.done} of ${s.total} on this phone…", fontSize = 12.sp, color = pal.muted, modifier = Modifier.padding(top = 4.dp))
        }
        s.error?.let { Text(it, color = Color(0xFFDC2626), modifier = Modifier.padding(vertical = 8.dp)) }
        Text(s.msg, fontSize = 13.sp, color = pal.muted, modifier = Modifier.padding(vertical = 8.dp))
        LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = WindowInsets.navigationBars.asPaddingValues(),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(s.results, key = { "${it.mediaId}_${it.tMs}" }) { Tile(it, loader, pal) }
        }
    }
}

private fun fmt(ms: Long) = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)

@Composable fun Tile(h: Hit, loader: ImageLoader, pal: Pal) {
    val ctx = LocalContext.current
    val badge = Modifier.background(Color(0xCC090A0F), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
    Box(Modifier.aspectRatio(1f).alpha(if (h.score > 0f && h.score < WEAK_SCORE) 0.55f else 1f).clip(RoundedCornerShape(12.dp)).background(pal.card).clickable { open(ctx, h) }) {
        AsyncImage(model = ImageRequest.Builder(ctx).data(uriOf(h.mediaId, h.type)).videoFrameMillis(h.tMs).crossfade(true).build(),
            imageLoader = loader, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (h.score > 0f) Text("%.2f".format(h.score), fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(6.dp).then(badge))
        if (h.type == 1) Text("▶ " + fmt(h.tMs), fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).then(badge))
    }
}

private fun open(ctx: Context, h: Hit) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(h.mediaId, h.type), if (h.type == 1) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) { }
}
