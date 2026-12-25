package app.glass.launcher

import android.app.ActivityOptions
import android.content.*
import android.media.MediaMetadata
import android.media.session.*
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay

class MediaListener : NotificationListenerService()

data class App(val pkg: String, val cls: String, val name: String, val icon: ImageBitmap)
data class Fly(val app: App, val from: Rect, val to: Rect)

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    private var launched: App? = null

    override fun onResume() { super.onResume(); resumes++ }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        setContent { MaterialTheme(darkColorScheme()) { Home() } }
    }

    private fun loadApps(): List<App> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { App(it.activityInfo.packageName, it.activityInfo.name,
                it.loadLabel(packageManager).toString(),
                it.loadIcon(packageManager).toBitmap(144, 144).asImageBitmap()) }
            .sortedBy { it.name.lowercase() }
    }

    private fun media(): MediaController? = try {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, MediaListener::class.java))
            .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    } catch (e: SecurityException) { null }

    private fun start(a: App) {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(a.pkg, a.cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            startActivity(i, ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, 0).toBundle())
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun Home() {
        val prefs = remember { getSharedPreferences("s", MODE_PRIVATE) }
        fun flag(k: String) = mutableStateOf(prefs.getBoolean(k, true))
        val anim = remember { flag("anim") }
        val dockOn = remember { flag("dock") }
        val glass = remember { flag("glass") }
        val island = remember { flag("island") }
        val apps = remember(resumes) { loadApps() }
        var dockIds by remember {
            mutableStateOf(prefs.getStringSet("dockApps", null)?.toSet())
        }
        val dock = dockIds?.let { ids -> apps.filter { it.pkg in ids } } ?: apps.take(4)
        val rects = remember { mutableMapOf<String, Rect>() }
        var islandRect by remember { mutableStateOf(Rect.Zero) }
        var screen by remember { mutableStateOf(Rect.Zero) }
        var fly by remember { mutableStateOf<Fly?>(null) }
        var opening by remember { mutableStateOf(false) }
        var track by remember { mutableStateOf<MediaController?>(null) }
        var expanded by remember { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        var title by remember { mutableStateOf("") }
        val p = remember { Animatable(0f) }

        LaunchedEffect(resumes) {
            while (true) {
                track = media()
                title = track?.metadata?.let {
                    listOfNotNull(it.getString(MediaMetadata.METADATA_KEY_TITLE),
                        it.getString(MediaMetadata.METADATA_KEY_ARTIST)).joinToString(" — ")
                } ?: ""
                delay(1000)
            }
        }
        // Возврат домой: окно сжимается в иконку или в остров
        LaunchedEffect(resumes) {
            val a = launched ?: return@LaunchedEffect
            launched = null
            opening = false
            val toIsland = island.value && media()?.packageName == a.pkg
            val target = if (toIsland) islandRect else rects[a.pkg]
            if (anim.value && target != null) {
                fly = Fly(a, screen, target)
                p.snapTo(0f)
                p.animateTo(1f, spring(0.8f, 250f))
            }
            fly = null
        }
        LaunchedEffect(fly, opening) {
            val f = fly ?: return@LaunchedEffect
            if (!opening) return@LaunchedEffect
            p.snapTo(0f)
            p.animateTo(1f, tween(330, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
            start(f.app)
        }
        BackHandler { settings = false; expanded = false }

        fun Modifier.glassy(r: Int): Modifier {
            val s = RoundedCornerShape(r.dp)
            return if (glass.value) clip(s)
                .background(Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x1AFFFFFF), Color(0x33FFFFFF))))
                .border(1.dp, Brush.linearGradient(listOf(Color(0xCCFFFFFF), Color(0x11FFFFFF), Color(0x77FFFFFF))), s)
            else clip(s).background(Color(0xDD222228))
        }

        @Composable
        fun Icon(a: App, label: Boolean) {
            Column(Modifier.combinedClickable(
                onClick = {
                    launched = a
                    val from = rects[a.pkg]
                    if (anim.value && from != null) { opening = true; fly = Fly(a, from, screen) }
                    else start(a)
                },
                onLongClick = {
                    val now = dock.map { it.pkg }.toSet()
                    val next = if (a.pkg in now) now - a.pkg else if (now.size < 4) now + a.pkg else now
                    dockIds = next
                    prefs.edit().putStringSet("dockApps", next).apply()
                }), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(a.icon, a.name, Modifier.size(58.dp)
                    .onGloballyPositioned { rects[a.pkg] = it.boundsInRoot() }.clip(RoundedCornerShape(16.dp)))
                if (label) Text(a.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Box(Modifier.fillMaxSize().onGloballyPositioned { screen = it.boundsInRoot() }) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), Alignment.TopCenter) {
                    if (island.value) Box(Modifier
                        .onGloballyPositioned { islandRect = it.boundsInRoot() }
                        .clip(RoundedCornerShape(28.dp)).background(Color.Black)
                        .clickable { expanded = !expanded }
                        .animateContentSize(spring(0.7f, 300f))
                        .widthIn(min = 120.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (title.isEmpty()) " " else "♫ $title", color = Color.White, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                            if (expanded && track != null) Row {
                                TextButton({ track?.transportControls?.skipToPrevious() }) { Text("⏮") }
                                TextButton({ track?.transportControls?.pause() }) { Text("⏸") }
                                TextButton({ track?.transportControls?.skipToNext() }) { Text("⏭") }
                            }
                        }
                    }
                }
                LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    items(if (dockOn.value) apps.filter { it !in dock } else apps) { Icon(it, true) }
                }
                TextButton({ settings = true }, Modifier.align(Alignment.CenterHorizontally).glassy(20)) {
                    Text("⚙ Настройки", color = Color.White)
                }
                if (dockOn.value) Row(Modifier.padding(top = 8.dp).fillMaxWidth().glassy(32).padding(14.dp),
                    Arrangement.SpaceEvenly) { dock.forEach { Icon(it, false) } }
            }
            if (settings) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color(0xF21C1C22)).navigationBarsPadding().padding(20.dp)) {
                listOf("Анимации" to anim, "Док-бар" to dockOn, "Liquid Glass" to glass, "Dynamic Island" to island)
                    .zip(listOf("anim", "dock", "glass", "island")).forEach { (item, key) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.first, Modifier.weight(1f), color = Color.White)
                            Switch(item.second.value, { item.second.value = it; prefs.edit().putBoolean(key, it).apply() })
                        }
                    }
                Button({ startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Доступ к музыке") }
                TextButton({ settings = false }) { Text("Закрыть") }
            }
            fly?.let { f ->
                val d = LocalDensity.current
                val t = p.value
                val r = Rect(lerp(f.from.left, f.to.left, t), lerp(f.from.top, f.to.top, t),
                    lerp(f.from.right, f.to.right, t), lerp(f.from.bottom, f.to.bottom, t))
                with(d) {
                    Box(Modifier.offset(r.left.toDp(), r.top.toDp())
                        .size(r.width.coerceAtLeast(0f).toDp(), r.height.coerceAtLeast(0f).toDp())
                        .clip(RoundedCornerShape(28.dp)).background(Color(0xFF18181C)), Alignment.Center) {
                        Image(f.app.icon, null, Modifier.size(64.dp))
                    }
                }
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
