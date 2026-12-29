package com.twoofus.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextOverflow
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
    val status = when {
        incoming -> "Incoming video call"
        Call.state == "connected" -> callLength(maxOf(0L, (now - Call.since) / 1000))
        Call.state == "connecting" -> "Connecting…"
        else -> "Calling…"
    }
    VideoCall(person, name, status, incoming, onAnswer, onHangUp, onMute, onSpeaker, onCamera, onFlip)
}

private val PillBack = Color(0xFF4A2A39)
private val Edge = Color(0xFF6E4558)
private val Soft = Color(0xFFF1D7E1)
private val Faded = Color(0xFFC08CA2)

@Composable
private fun VideoCall(
    person: Map<String, Any>,
    name: String,
    status: String,
    incoming: Boolean,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onCamera: () -> Unit,
    onFlip: () -> Unit,
) {
    val theirs = Call.theirs
    val mine = Call.mine
    val connected = Call.state == "connected"
    Box(Modifier.fillMaxSize()) {
        Waves()
        if (theirs != null && Call.theirCamera) Video(theirs, false, false, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            // who you're talking to, and for how long
            Row(Modifier.align(Alignment.TopStart).padding(start = 22.dp, top = 30.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Avatar(person, name, 48, Blush)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.widthIn(max = 140.dp)) {
                    Text(name, color = Color.White, style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (connected) {
                            Glyph(Soft, 15, line = "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0 -18Z M12 7.5V12l3 2")
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(status, color = Soft)
                    }
                }
            }
            // your own camera
            Box(Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 18.dp).size(124.dp, 182.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color(0xFF7F5A6C))
                .border(2.dp, Color(0xFF9C7287), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center) {
                if (mine != null && Call.cameraOn) Video(mine, Call.frontCamera, true, Modifier.fillMaxSize().padding(2.dp))
                else Text("You", color = Color.White)
                // all three bars light up once the call is connected
                Canvas(Modifier.align(Alignment.TopEnd).padding(12.dp).size(16.dp, 14.dp)) {
                    val bar = size.width / 4
                    repeat(3) { i ->
                        val tall = size.height * (i + 1.5f) / 3.5f
                        drawRect(if (connected || i == 0) Soft else Edge,
                            Offset(i * bar * 1.5f, size.height - tall), Size(bar, tall))
                    }
                }
            }
            if (!Call.theirCamera) Column(Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(Faded, 56, fill = CameraShape, line = "M3 3L20 21")
                Spacer(Modifier.height(14.dp))
                Text("$name’s camera", color = Soft, style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text("Camera is turned off", color = Faded)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(30.dp)) {
                if (!incoming) Row(Modifier.fillMaxWidth().padding(horizontal = 38.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Pill(if (Call.cameraOn) "Camera off" else "Camera on", Modifier.weight(1f), onCamera) {
                        Glyph(Soft, 22, fill = CameraShape, line = if (Call.cameraOn) "M3 3L20 21" else "")
                    }
                    Pill("Flip", Modifier.weight(1f), onFlip) {
                        Glyph(Soft, 22, line = "M5 11V9a3 3 0 0 1 3 -3h10 M15 3l3 3l-3 3 " +
                            "M19 13v2a3 3 0 0 1 -3 3H6 M9 15l-3 3l3 3")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (incoming) {
                        Circle("Decline", Red, onHangUp) { Glyph(Color.White, 34, fill = PhoneShape) }
                        Circle("Answer", Color(0xFF16A34A), onAnswer) {
                            Icon(Icons.Filled.Call, null, Modifier.size(30.dp), tint = Color.White)
                        }
                    } else {
                        Circle(if (Call.muted) "Unmute" else "Mute",
                            if (Call.muted) Color(0xFF8A6B75) else PillBack, onMute) {
                            Glyph(Soft, 30, fill = "M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1 -6 0V6a3 3 0 0 1 3 -3Z",
                                line = "M6 11a6 6 0 0 0 12 0 M12 17v4 M8.5 21h7")
                        }
                        Box(Modifier.size(80.dp).clip(CircleShape).background(Color(0xFFA6263F))
                            .clickable(onClickLabel = "End call", onClick = onHangUp),
                            contentAlignment = Alignment.Center) { Glyph(Color.White, 44, fill = PhoneShape) }
                        Circle("Speaker", if (Call.speaker) Color(0xFF8A6B75) else PillBack, onSpeaker) {
                            Glyph(Soft, 30, fill = "M3 9h4l5 -4v14l-5 -4H3Z",
                                line = "M15.5 9a4.5 4.5 0 0 1 0 6 M18 6.5a8 8 0 0 1 0 11")
                        }
                    }
                }
            }
        }
    }
}

private const val CameraShape = "M3 6h11a1 1 0 0 1 1 1v10a1 1 0 0 1 -1 1H3a1 1 0 0 1 -1 -1V7a1 1 0 0 1 1 -1Z " +
    "M16 10.5L22 7v10l-6 -3.5Z"
private const val PhoneShape = "M2.5 13.5C4 10.5 8 9 12 9s8 1.5 9.5 4.5c.5 1.2 -.5 3 -1.8 2.8l-3 -.8c-.6 -.2 -1 -.7 -1 -1.300" +
    "v-1.700c-2.3 -.8 -5.1 -.8 -7.400 0v1.700c0 .6 -.4 1.1 -1 1.300l-3 .8c-1.3 .2 -2.3 -1.600 -1.8 -2.8Z"

/** A small icon drawn on a 24 x 24 grid: a filled part, a lined part, or both. */
@Composable
private fun Glyph(color: Color, size: Int, fill: String = "", line: String = "") {
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            if (fill.isNotEmpty()) drawPath(PathParser().parsePathString(fill).toPath(), color)
            if (line.isNotEmpty()) drawPath(PathParser().parsePathString(line).toPath(), color,
                style = Stroke(2f, cap = StrokeCap.Round))
        }
    }
}

/** The soft plum shapes behind the call. */
@Composable
private fun Waves() {
    Canvas(Modifier.fillMaxSize().background(Color(0xFF341B28))) {
        scale(size.width / 390f, size.height / 821f, pivot = Offset.Zero) {
            listOf(
                "M0 0H122C62 18 20 40 0 72Z" to Color(0xFF75495D),
                "M225 255C280 280 350 285 390 355V240C330 245 270 240 225 255Z" to Color(0xFF673F52),
                "M0 482C25 530 75 575 140 580C80 610 30 640 0 700Z" to Color(0xFF5C374A),
                "M210 821C300 775 355 790 390 735V821Z" to Color(0xFF8A5C72),
            ).forEach { (d, c) -> drawPath(PathParser().parsePathString(d).toPath(), c) }
        }
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(modifier.height(50.dp).clip(CircleShape).background(PillBack).border(1.5.dp, Edge, CircleShape)
        .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Circle(label: String, color: Color, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(Modifier.size(78.dp).clip(CircleShape).background(color).border(1.5.dp, Edge, CircleShape)
        .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        icon()
        Text(label, color = Soft, style = MaterialTheme.typography.labelMedium)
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
