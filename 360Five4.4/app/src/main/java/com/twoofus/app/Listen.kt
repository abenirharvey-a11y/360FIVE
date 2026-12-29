package com.twoofus.app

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
<style>html,body,#p{margin:0;width:100%;height:100%;background:#000}</style></head><body><div id="p"></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player, ready = false, want = null, away = false;
function onYouTubeIframeAPIReady() {
  player = new YT.Player('p', {
    width: '100%', height: '100%',
    playerVars: { playsinline: 1, controls: 0, rel: 0, origin: 'https://com.twoofus.app' },
    events: { onReady: function () { ready = true; apply(); } }
  });
}
function sync(video, playing, seconds) {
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
private fun Player(music: Music) {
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
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)),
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
) {
    var link by remember(draft) { mutableStateOf(draft) }
    val id = youtubeId(link)
    Page(bare = floating) {
        if (!floating) {
            BackLink(onBack)
            Title("Listen together")
        }
        if (music != null) {
            if (!floating) Text(if (music.by == me) "You picked this one" else "$partnerName picked this one")
            if (!LocalInspectionMode.current) Player(music)
            if (!floating) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LineButton("−10 s", Modifier.weight(1f)) {
                    onControl(music.playing, maxOf(0.0, music.positionNow() - 10))
                }
                MainButton(if (music.playing) "Pause" else "Play", Modifier.weight(1f)) {
                    onControl(!music.playing, music.positionNow())
                }
                LineButton("+10 s", Modifier.weight(1f)) { onControl(music.playing, music.positionNow() + 10) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onControl(true, 0.0) }) { Text("Start over") }
                TextButton(onClick = onStop) { Text("Stop for both") }
            }
            }
        } else Text(if (floating) "Stopped"
            else "Pick a song and it plays on both phones while you're both on this screen.")
        if (!floating) Panel {
            Labeled("YouTube link", link, { link = it.take(300) }, "Paste a song link")
            MainButton("Play for both", Modifier.fillMaxWidth(), id != null) { id?.let(onPlay); link = "" }
            if (link.isNotBlank() && id == null) Text("That isn't a YouTube link.", color = Red)
            LineButton("Find a song on YouTube", Modifier.fillMaxWidth(), onClick = onBrowse)
            Text("In YouTube, tap Share and choose 360 Five to bring the song here.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
