package com.twoofus.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/** Ringing, calling and talking. "incoming" is a call waiting to be answered. */
@Composable
fun CallScreen(
    name: String,
    incoming: Boolean,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    video: Boolean = false,
    onCamera: () -> Unit = {},
    onFlip: () -> Unit = {},
    person: Map<String, Any> = emptyMap(),
) {
    val screen = LocalView.current
    DisposableEffect(Unit) {
        screen.keepScreenOn = true
        onDispose { screen.keepScreenOn = false }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    if (!video) {
        val status = when {
            incoming -> "Incoming voice call"
            Call.state == "connected" -> callLength(maxOf(0L, (now - Call.since) / 1000))
            Call.state == "connecting" -> "Connecting…"
            else -> "Calling…"
        }
        VoiceCall(person, name, status, incoming, onAnswer, onHangUp, onMute, onSpeaker)
        return
    }
    val theirs = Call.theirs
    val mine = Call.mine
    Box(Modifier.fillMaxSize().background(Color(0xFF1D1418))) {
    if (theirs != null) Video(theirs, false, false, Modifier.fillMaxSize())
    if (mine != null && Call.cameraOn) Video(mine, Call.frontCamera, true,
        Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(16.dp).size(110.dp, 150.dp))
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(64.dp))
        if (theirs == null) Box(Modifier.size(120.dp).clip(CircleShape).background(Blush), contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), color = Ink, style = MaterialTheme.typography.displayMedium)
        }
        Spacer(Modifier.height(24.dp))
        Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium)
        Text(when {
            incoming -> if (video) "Incoming video call" else "Incoming voice call"
            Call.state == "connected" -> callLength(maxOf(0L, (now - Call.since) / 1000))
            Call.state == "connecting" -> "Connecting…"
            else -> "Calling…"
        }, color = Color(0xFFE8D5DB))
        Spacer(Modifier.weight(1f))
        if (video && !incoming) Row(Modifier.fillMaxWidth().padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly) {
            Round(if (Call.cameraOn) "Camera off" else "Camera on", Color(0xFF4A2631), onCamera)
            Round("Flip", Color(0xFF4A2631), onFlip)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (incoming) {
                Round("Decline", Red, onHangUp)
                Round("Answer", Color(0xFF16A34A), onAnswer)
            } else {
                Round(if (Call.muted) "Unmute" else "Mute", Color(if (Call.muted) 0xFF8A6B75 else 0xFF4A2631), onMute)
                Round("End", Red, onHangUp)
                Round("Speaker", Color(if (Call.speaker) 0xFF8A6B75 else 0xFF4A2631), onSpeaker)
            }
        }
        Spacer(Modifier.height(32.dp))
    }
    }
}

@Composable
private fun Video(track: VideoTrack, mirror: Boolean, onTop: Boolean, modifier: Modifier) {
    val egl = Call.egl ?: return
    key(track) {
        AndroidView(
            modifier = modifier,
            factory = {
                SurfaceViewRenderer(it).apply {
                    init(egl.eglBaseContext, null)
                    setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                    setZOrderMediaOverlay(onTop)
                    track.addSink(this)
                }
            },
            update = { it.setMirror(mirror) },
            // the track may already be gone when the call has ended
            onRelease = { runCatching { track.removeSink(it) }; it.release() },
        )
    }
}

@Composable
private fun Round(text: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.size(84.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}

/** A voice call: just their picture and name, with round buttons underneath. */
@Composable
private fun VoiceCall(
    person: Map<String, Any>,
    name: String,
    status: String,
    incoming: Boolean,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color(0xFF1D1418)).safeDrawingPadding()) {
        Column(Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(person, name, 140, Blush)
            Spacer(Modifier.height(20.dp))
            Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(status, color = Color(0xFFC9B4BC))
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp)
                .clip(RoundedCornerShape(32.dp)).background(Color(0xFF33262D)).padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (incoming) {
                Control("Decline", Red, onHangUp) { HangUp() }
                Control("Answer", Color(0xFF16A34A), onAnswer) { Icon(Icons.Filled.Call, null, tint = Color.White) }
            } else {
                Control("Speaker", Color(if (Call.speaker) 0xFF8A6B75 else 0xFF4A3840), onSpeaker) { Text("🔊") }
                Control(if (Call.muted) "Unmute" else "Mute",
                    Color(if (Call.muted) 0xFF8A6B75 else 0xFF4A3840), onMute) { Text(if (Call.muted) "🔇" else "🎤") }
                Control("End", Red, onHangUp) { HangUp() }
            }
        }
    }
}

@Composable
private fun HangUp() = Icon(Icons.Filled.Call, null, Modifier.rotate(135f), tint = Color.White)

@Composable
private fun Control(label: String, color: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) { content() }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
