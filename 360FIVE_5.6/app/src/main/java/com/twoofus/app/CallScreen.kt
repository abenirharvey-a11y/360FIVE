package com.twoofus.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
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
            Control(if (Call.cameraOn) "Camera off" else "Camera on",
                if (Call.cameraOn) R.drawable.ic_call_video else R.drawable.ic_call_video_off,
                onCamera, active = !Call.cameraOn)
            Control("Flip", R.drawable.ic_call_flip, onFlip)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (incoming) {
                Control("Decline", R.drawable.ic_call_end, onHangUp, color = Red)
                Control("Answer", R.drawable.ic_call_video, onAnswer, color = Color(0xFF16A34A))
            } else {
                Control(if (Call.muted) "Unmute" else "Mute",
                    if (Call.muted) R.drawable.ic_call_mic_off else R.drawable.ic_call_mic, onMute, active = Call.muted)
                Control("End", R.drawable.ic_call_end, onHangUp, color = Red)
                Control("Speaker", R.drawable.ic_call_speaker, onSpeaker, active = Call.speaker)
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

/** A voice call: their picture and name in the middle, round buttons in a bar underneath. */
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
    val plum = Brush.verticalGradient(listOf(Color(0xFF5A2A40), Color(0xFF2B1620), Color(0xFF181114)))
    Box(Modifier.fillMaxSize().background(plum).drawBehind {
        // soft glows, so there is something to see through the glass
        listOf(Offset(0f, size.height * 0.15f), Offset(size.width, size.height * 0.55f),
            Offset(size.width * 0.2f, size.height * 0.92f)).forEach { at ->
            val radius = size.width * 0.8f
            drawCircle(Brush.radialGradient(listOf(Color(0x99C0607F), Color.Transparent), at, radius), radius, at)
        }
    }.safeDrawingPadding()) {
        Column(Modifier.align(Alignment.Center).padding(horizontal = 28.dp).padding(bottom = 80.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(184.dp).clip(CircleShape).background(Blush.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(160.dp).clip(CircleShape).background(Blush.copy(alpha = 0.24f)),
                    contentAlignment = Alignment.Center) { Avatar(person, name, 140, Blush) }
            }
            Spacer(Modifier.height(20.dp))
            Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(status, color = Color(0xFFE8D5DB))
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp)
                .darkGlass(RoundedCornerShape(36.dp))
                .padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (incoming) {
                Control("Decline", R.drawable.ic_call_end, onHangUp, color = Red)
                Control("Answer", null, onAnswer, color = Color(0xFF16A34A))
            } else {
                Control("Speaker", R.drawable.ic_call_speaker, onSpeaker, active = Call.speaker)
                Control(if (Call.muted) "Unmute" else "Mute",
                    if (Call.muted) R.drawable.ic_call_mic_off else R.drawable.ic_call_mic, onMute, active = Call.muted)
                Control("End", R.drawable.ic_call_end, onHangUp, color = Red)
            }
        }
    }
}

/** The app's frosted edge, fixed for the call screens, which are dark in both themes. */
private val glassRim = BorderStroke(1.dp, Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))))

private fun Modifier.darkGlass(shape: Shape) =
    clip(shape).background(Color.White.copy(alpha = 0.10f)).border(glassRim, shape)

/** A round button with its name underneath. It turns white while switched on. */
@Composable
private fun Control(
    label: String,
    icon: Int?,
    onClick: () -> Unit,
    active: Boolean = false,
    color: Color = Color.White.copy(alpha = 0.14f),
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(68.dp).clip(CircleShape)
            .background(if (active) Color.White.copy(alpha = 0.92f) else color.copy(alpha = minOf(color.alpha, 0.85f)))
            .border(glassRim, CircleShape)
            .clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
            val tint = if (active) Ink else Color.White
            if (icon == null) Icon(Icons.Filled.Call, label, Modifier.size(30.dp), tint = tint)
            else Icon(painterResource(icon), label, Modifier.size(30.dp), tint = tint)
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
