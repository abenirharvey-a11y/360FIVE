package com.twoofus.app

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
import kotlinx.coroutines.delay

/** Ringing, calling and talking. "incoming" is a call waiting to be answered. */
@Composable
fun CallScreen(
    name: String,
    incoming: Boolean,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF1D1418)).safeDrawingPadding().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(64.dp))
        Box(Modifier.size(120.dp).clip(CircleShape).background(Blush), contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), color = Ink, style = MaterialTheme.typography.displayMedium)
        }
        Spacer(Modifier.height(24.dp))
        Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium)
        Text(when {
            incoming -> "Incoming voice call"
            Call.state == "connected" -> callLength(maxOf(0L, (now - Call.since) / 1000))
            Call.state == "connecting" -> "Connecting…"
            else -> "Calling…"
        }, color = Color(0xFFE8D5DB))
        Spacer(Modifier.weight(1f))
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

@Composable
private fun Round(text: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.size(84.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}
