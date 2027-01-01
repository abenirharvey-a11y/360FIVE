package com.twoofus.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

/** The song the two of us are on. "position" was right at the time "at". */
data class Music(val video: String, val playing: Boolean, val position: Double, val at: Long, val by: String) {
    fun positionNow() = songPosition(position, at, playing, System.currentTimeMillis())

    companion object {
        fun of(data: Map<String, Any>?): Music? {
            val video = data?.get("video") as? String ?: return null
            // it goes into a web page, so only a plain video id is accepted
            if (!Regex("[A-Za-z0-9_-]{11}").matches(video)) return null
            return Music(video, data["playing"] == true, (data["position"] as? Number)?.toDouble() ?: 0.0,
                data["at"] as? Long ?: 0L, data["by"] as? String ?: "")
        }
    }
}

// The page holds YouTube's own player. sync() keeps it in step with the other phone.
private const val PLAYER = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body,#p{margin:0;width:100%;height:100%;background:#000}
#msg{display:none;position:fixed;inset:0;background:#000;color:#fff;font:16px sans-serif;align-items:center;justify-content:center;text-align:center;padding:24px}</style></head><body><div id="p"></div>
<div id="msg">This video can't be played inside the app. Try another link.</div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player, ready = false, want = null, away = false;
function onYouTubeIframeAPIReady() {
  player = new YT.Player('p', {
    width: '100%', height: '100%',
    playerVars: { playsinline: 1, controls: 0, rel: 0, origin: 'https://com.twoofus.app' },
    events: { onReady: function () { ready = true; apply(); }, onError: function () { show('flex'); } }
  });
}
function show(how) { document.getElementById('msg').style.display = how; }
function sync(video, playing, seconds) {
  if (want && want.video !== video) show('none');
  want = { video: video, playing: playing, seconds: seconds, when: Date.now() };
  apply();
}
function apply() {
  if (!ready || !want || away) return;
  var t = want.seconds + (want.playing ? (Date.now() - want.when) / 1000 : 0);
  var data = player.getVideoData();
  if (!data || data.video_id !== want.video) {
    if (want.playing) player.loadVideoById(want.video, t); else player.cueVideoById(want.video, t);
    return;
  }
  var state = player.getPlayerState();
  if (state === 0 || state === 3) return;
  if (Math.abs(player.getCurrentTime() - t) > 2) player.seekTo(t, true);
  if (want.playing && state !== 1) player.playVideo();
  if (!want.playing && state === 1) player.pauseVideo();
}
// nothing plays once the app and its floating window are both out of sight
function setAway(value) {
  away = value;
  if (away && ready) player.pauseVideo(); else apply();
}
setInterval(apply, 2000);
</script></body></html>
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Player(music: Music, modifier: Modifier, muted: Boolean, onDuration: (Double) -> Unit) {
    var view by remember { mutableStateOf<WebView?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, view) {
        val watcher = LifecycleEventObserver { _, event ->
            val away = when (event) {
                Lifecycle.Event.ON_STOP -> true
                Lifecycle.Event.ON_START -> false
                else -> return@LifecycleEventObserver
            }
            view?.evaluateJavascript("if (window.setAway) setAway($away)", null)
        }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    AndroidView(
        modifier = modifier,
        factory = {
            WebView(it).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                webChromeClient = WebChromeClient()
                keepScreenOn = true
                // YouTube refuses to play unless the page says which app it belongs to
                loadDataWithBaseURL("https://com.twoofus.app", PLAYER, "text/html", "utf-8", null)
                view = this
            }
        },
        onRelease = { it.destroy() },
    )
    // mute is only for this phone; the length is asked for until the video reports it
    LaunchedEffect(view, muted, music.video) {
        while (true) {
            view?.evaluateJavascript("(function () { if (!window.player || !ready) return 0; " +
                "player.${if (muted) "mute" else "unMute"}(); return player.getDuration(); })()") {
                onDuration(it?.toDoubleOrNull() ?: 0.0)
            }
            delay(1000)
        }
    }
    // repeated, because the page may still be loading the first time
    LaunchedEffect(view, music) {
        while (true) {
            view?.evaluateJavascript(
                "if (window.sync) sync('${music.video}', ${music.playing}, ${music.positionNow()})", null)
            delay(3000)
        }
    }
}

@Composable
fun ListenScreen(
    music: Music?,
    partnerName: String,
    me: String,
    draft: String,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
    onControl: (playing: Boolean, position: Double) -> Unit,
    onBrowse: () -> Unit,
    onStop: () -> Unit,
    floating: Boolean = false,
    full: Boolean = false,
    onFull: (Boolean) -> Unit = {},
) {
    // full screen turns the phone sideways and hides the system bars
    val activity = LocalContext.current as? Activity
    DisposableEffect(full) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (full) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (full) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    DisposableEffect(Unit) { onDispose { onFull(false) } }
    BackHandler(enabled = full) { onFull(false) }
    LaunchedEffect(music == null) { if (music == null) onFull(false) }
    val bare = floating || full
    var muted by remember { mutableStateOf(false) }
    var duration by remember(music?.video) { mutableStateOf(0.0) }
    var link by remember(draft) { mutableStateOf(draft) }
    val id = youtubeId(link)
    Page(bare = bare) {
        if (!bare) {
            LineButton("Back", onClick = onBack)
            Title("Watch together")
        }
        if (music != null) {
            if (!bare) Text(if (music.by == me) "You picked this one" else "$partnerName picked this one")
            // the frame stays in place in every mode, so the video doesn't restart
            Box(if (full) Modifier.weight(1f).fillMaxWidth()
                else if (bare) Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                else Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(8.dp).aspectRatio(16f / 9f)) {
                if (!LocalInspectionMode.current) Player(music,
                    Modifier.fillMaxSize().clip(RoundedCornerShape(if (bare) 0.dp else 16.dp)),
                    muted) { if (it > 0) duration = it }
            }
            if (!floating) VideoBar(music, duration, muted, full,
                onControl = onControl, onMute = { muted = !muted }, onFull = { onFull(!full) })
            if (!bare) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineButton("Start over", Modifier.weight(1f)) { onControl(true, 0.0) }
                LineButton("Stop for both", Modifier.weight(1f), onClick = onStop)
            }
        } else Text(if (floating) "Stopped"
            else "Pick a video and it plays on both phones while you're both on this screen.")
        if (!bare) Panel {
            Labeled("YouTube link", link, { link = it.take(300) }, "Paste a YouTube link")
            MainButton("Watch together", Modifier.fillMaxWidth(), id != null) { id?.let(onPlay); link = "" }
            if (link.isNotBlank() && id == null) Text("That isn't a YouTube link.", color = Red)
            LineButton("Find a video on YouTube", Modifier.fillMaxWidth(), onClick = onBrowse)
            Text("In YouTube, tap Share and choose 360 Five to bring the video here.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The controls under the video. Playing, pausing and seeking apply to both phones. */
@Composable
private fun VideoBar(
    music: Music,
    duration: Double,
    muted: Boolean,
    full: Boolean,
    onControl: (playing: Boolean, position: Double) -> Unit,
    onMute: () -> Unit,
    onFull: () -> Unit,
) {
    var now by remember { mutableStateOf(music.positionNow()) }
    var dragged by remember(music.video) { mutableStateOf<Float?>(null) }
    LaunchedEffect(music) { while (true) { now = music.positionNow(); delay(500) } }
    val length = duration.toFloat().coerceAtLeast(1f)
    val shown = dragged ?: now.toFloat().coerceIn(0f, length)
    val ended = duration > 0 && now >= duration - 1
    val playing = music.playing && !ended

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xCC1D1418))
        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(22.dp))
        .padding(horizontal = 10.dp, vertical = 2.dp)) {
        Slider(
            value = shown,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onControl(music.playing, it.toDouble()) }
                dragged = null
            },
            valueRange = 0f..length,
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = Color(0xFFFF5C8A), activeTrackColor = Color(0xFFFF5C8A),
                inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            BarButton(if (playing) R.drawable.ic_video_pause else R.drawable.ic_video_play,
                if (playing) "Pause" else "Play") {
                if (ended) onControl(true, 0.0) else onControl(!music.playing, music.positionNow())
            }
            TextButton(onClick = { onControl(music.playing, maxOf(0.0, music.positionNow() - 10)) },
                contentPadding = PaddingValues(4.dp)) { Text("−10", color = Color.White) }
            TextButton(onClick = { onControl(music.playing, music.positionNow() + 10) },
                contentPadding = PaddingValues(4.dp)) { Text("+10", color = Color.White) }
            BarButton(if (muted) R.drawable.ic_video_muted else R.drawable.ic_call_speaker,
                if (muted) "Unmute" else "Mute", onMute)
            Text("${clock(shown)} / ${if (duration > 0) clock(length) else "--:--"}", Modifier.weight(1f),
                color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            BarButton(if (full) R.drawable.ic_video_full_exit else R.drawable.ic_video_full,
                if (full) "Exit full screen" else "Full screen", onFull)
        }
    }
}

@Composable
private fun BarButton(icon: Int, label: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(42.dp)) { Icon(painterResource(icon), label, tint = Color.White) }

private fun clock(seconds: Float): String {
    val s = seconds.toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}
