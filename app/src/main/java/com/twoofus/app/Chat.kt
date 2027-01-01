package com.twoofus.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/*
 * Attachments are cut into pieces and kept in Firestore, so they work on the free Firebase plan.
 * That is why there is a size limit.
 */
private const val PART_BYTES = 700_000
private const val LIMIT_BYTES = 8 * 1024 * 1024
private const val MAX_VOICE_SECONDS = 180

private class Attachment(val type: String, val label: String, val name: String, val mime: String, val bytes: ByteArray)

/** How a message reads in a quote. */
private fun summary(item: Item) = when (item.type) {
    "heart" -> "❤️"
    "song" -> "🎵 Song"
    else -> item.text
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

private fun upload(pair: DocumentReference, me: String, what: Attachment, replyTo: String, done: (String?) -> Unit) {
    val file = pair.collection("files").document()
    val pieces = (what.bytes.indices step PART_BYTES).map {
        what.bytes.copyOfRange(it, minOf(it + PART_BYTES, what.bytes.size))
    }
    val writes = pieces.mapIndexed { i, piece ->
        file.collection("parts").document("$i").set(mapOf("n" to i, "data" to Blob.fromBytes(piece)))
    }
    Tasks.whenAll(writes).addOnSuccessListener {
        pair.collection("items").add(mapOf(
            "from" to me, "type" to what.type, "text" to what.label, "replyTo" to replyTo,
            "file" to file.id, "parts" to pieces.size, "name" to what.name, "mime" to what.mime,
            "at" to System.currentTimeMillis(), "seenBy" to listOf(me),
        )).addOnSuccessListener { done(null) }.addOnFailureListener { done(it.message) }
    }.addOnFailureListener { done(it.message) }
}

/** The attachment as a file on this phone, downloaded the first time. */
private fun fetch(context: Context, pair: DocumentReference, item: Item, done: (File?) -> Unit) {
    // the id becomes a file name, so only plain letters and numbers are accepted
    if (item.file.isEmpty() || !item.file.all(Char::isLetterOrDigit)) return done(null)
    val folder = File(context.cacheDir, "chat").apply { mkdirs() }
    val out = File(folder, item.file)
    if (out.exists()) return done(out)
    pair.collection("files").document(item.file).collection("parts").orderBy("n").get()
        .addOnSuccessListener { found ->
            val saved = runCatching {
                check(found.size() == item.parts)
                val half = File(folder, item.file + ".part")
                half.outputStream().use { o -> found.documents.forEach { o.write(it.getBlob("data")!!.toBytes()) } }
                check(half.renameTo(out))
                out
            }.getOrNull()
            done(saved)
        }
        .addOnFailureListener { done(null) }
}

private fun saveAndOpen(context: Context, file: File, item: Item) {
    runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name.replace('/', '_').ifEmpty { item.file })
            put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/360 Five")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
        toast(context, "Saved to Downloads/360 Five")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }.onFailure { toast(context, "Couldn't save that file") }
}

private fun nameOf(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "file"

/** Null when it is over the size limit. */
private fun readLimited(context: Context, uri: Uri): ByteArray? {
    val out = ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri)!!.use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > LIMIT_BYTES) return null
        }
    }
    return out.toByteArray()
}

/** Photos are made smaller before sending. */
private fun smallPhoto(context: Context, uri: Uri): ByteArray {
    val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(1f, 1280f / maxOf(info.size.width, info.size.height))
        d.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
    }
    val out = ByteArrayOutputStream()
    image.compress(Bitmap.CompressFormat.JPEG, 80, out)
    return out.toByteArray()
}

private fun attachmentFrom(context: Context, uri: Uri, asFile: Boolean): Attachment? {
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    if (!asFile && mime.startsWith("image/")) {
        return Attachment("photo", "📷 Photo", "photo-${System.currentTimeMillis()}.jpg", "image/jpeg",
            smallPhoto(context, uri))
    }
    val bytes = readLimited(context, uri) ?: return null
    val name = nameOf(context, uri).take(100)
    return if (!asFile && mime.startsWith("video/")) Attachment("video", "🎬 Video", name, mime, bytes)
    else Attachment("file", "📎 $name", name, mime, bytes)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    messages: List<Item>,
    me: String,
    partnerName: String,
    pair: DocumentReference,
    onBack: () -> Unit,
    onCall: () -> Unit,
    onVideo: () -> Unit,
    onSend: (text: String, replyTo: String) -> Unit,
    onHeart: () -> Unit,
    onPlay: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var replying by remember { mutableStateOf<Item?>(null) }
    var timeShown by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<Item, Bitmap>?>(null) }
    val chat = messages.sortedByDescending { it.at }
    val list = rememberLazyListState()
    // a new message scrolls into view
    LaunchedEffect(chat.firstOrNull()?.id) { if (chat.isNotEmpty()) list.animateScrollToItem(0) }

    fun quote() = replying?.let(::summary)?.take(120) ?: ""

    fun send(what: Attachment) {
        if (what.bytes.isEmpty() || what.bytes.size > LIMIT_BYTES) {
            toast(context, "That's too big. The limit is 8 MB.")
            return
        }
        sending = true
        upload(pair, me, what, quote()) { error ->
            sending = false
            if (error != null) toast(context, "Not sent: $error")
        }
        replying = null
    }

    fun prepare(uri: Uri, asFile: Boolean) {
        sending = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { attachmentFrom(context, uri, asFile) } }
            sending = false
            val what = result.getOrNull()
            if (what != null) send(what)
            else toast(context, if (result.isSuccess) "That's too big. The limit is 8 MB." else "Couldn't read that file")
        }
    }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) prepare(uri, false)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) prepare(uri, true)
    }

    // ---------- voice messages ----------
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    val voiceFile = remember { File(context.cacheDir, "voice.m4a") }

    fun startRecording() {
        val made = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        runCatching {
            made.setAudioSource(MediaRecorder.AudioSource.MIC)
            made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            made.setAudioChannels(1)
            made.setAudioSamplingRate(22050)
            made.setAudioEncodingBitRate(32000)
            made.setOutputFile(voiceFile.path)
            made.prepare()
            made.start()
        }.onSuccess { seconds = 0; recorder = made }
            .onFailure { made.release(); toast(context, "Couldn't start recording") }
    }

    fun stopRecording(keep: Boolean) {
        val current = recorder ?: return
        recorder = null
        // stop() fails when almost nothing was recorded
        val ok = runCatching { current.stop() }.isSuccess
        current.release()
        if (keep && ok && seconds >= 1) {
            send(Attachment("voice", "🎤 Voice message (${callLength(seconds.toLong())})", "voice.m4a",
                "audio/mp4", voiceFile.readBytes()))
        } else if (keep) toast(context, "That was too short")
    }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) startRecording() else toast(context, "Allow the microphone to record voice messages")
    }
    LaunchedEffect(recorder) {
        while (recorder != null) {
            delay(1000)
            seconds++
            if (seconds >= MAX_VOICE_SECONDS) stopRecording(true)
        }
    }

    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    fun stopPlaying() {
        player?.release()
        player = null
        playing = null
    }
    DisposableEffect(Unit) {
        onDispose {
            recorder?.release()
            player?.release()
        }
    }

    fun openAttachment(item: Item) {
        if (item.type == "voice" && playing == item.id) return stopPlaying()
        fetch(context, pair, item) { file ->
            if (file == null) toast(context, "Couldn't download that. Check your connection.")
            else if (item.type == "voice") {
                stopPlaying()
                val made = MediaPlayer()
                runCatching {
                    made.setDataSource(file.path)
                    made.prepare()
                    made.setOnCompletionListener { stopPlaying() }
                    made.start()
                }.onSuccess { player = made; playing = item.id }
                    .onFailure { made.release(); toast(context, "Couldn't play that") }
            } else saveAndOpen(context, file, item)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(4.dp)) {
            IconButton(onBack, Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
            Text(partnerName, Modifier.align(Alignment.Center).padding(horizontal = 100.dp),
                style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.align(Alignment.CenterEnd)) {
                IconButton(onCall) { Icon(Icons.Filled.Call, "Voice call") }
                IconButton(onVideo) { Icon(painterResource(R.drawable.ic_call_video), "Video call") }
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(chat, key = { it.id }) { item ->
                val mine = item.from == me
                var picture by remember(item.id) { mutableStateOf<Bitmap?>(null) }
                if (item.type == "photo") LaunchedEffect(item.id) {
                    fetch(context, pair, item) { file -> picture = file?.let { BitmapFactory.decodeFile(it.path) } }
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    Column(Modifier.widthIn(max = 280.dp).glass(RoundedCornerShape(24.dp))
                        .background(if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                val shown = picture
                                when (item.type) {
                                    "photo" -> if (shown != null) viewing = item to shown
                                    "video", "file", "voice" -> openAttachment(item)
                                    else -> timeShown = if (timeShown == item.id) null else item.id
                                }
                            },
                            onLongClick = { replying = item },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (item.replyTo.isNotEmpty()) Text("↪ ${item.replyTo}", maxLines = 2,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when (item.type) {
                            "heart" -> Text("❤️", style = MaterialTheme.typography.headlineSmall)
                            "call" -> Text("📞 ${item.text}")
                            "song" -> {
                                Text("🎵 ${item.text}")
                                val video = youtubeId(item.text)
                                val link = linkIn(item.text)
                                if (video != null) TextButton(onClick = { onPlay(video) }) { Text("Watch together") }
                                else if (link != null) TextButton(onClick = { onOpen(link) }) { Text("Open link") }
                            }
                            "photo" -> picture?.let {
                                Image(it.asImageBitmap(), "Photo",
                                    Modifier.size(220.dp).clip(RoundedCornerShape(14.dp)),
                                    contentScale = ContentScale.Crop)
                            } ?: Text("📷 Loading photo…")
                            "voice" -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (playing == item.id) Icons.Filled.Close else Icons.Filled.PlayArrow,
                                    if (playing == item.id) "Stop" else "Play")
                                Spacer(Modifier.width(8.dp))
                                Text(item.text)
                            }
                            else -> Text(item.text)
                        }
                    }
                    if (timeShown == item.id) Text(timeOf(item.at), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (chat.isEmpty()) Text("Say hello. Hold a message to reply to it.")
        if (sending) Text("Sending…", style = MaterialTheme.typography.bodySmall)
        replying?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Replying to: ${summary(it)}", Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { replying = null }) { Text("Cancel") }
            }
        }

        if (recorder != null) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(32.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton({ stopRecording(false) }) { Icon(Icons.Filled.Close, "Cancel recording") }
                Text("🔴 Recording ${callLength(seconds.toLong())}", Modifier.weight(1f))
                IconButton({ stopRecording(true) }) { Icon(Icons.AutoMirrored.Filled.Send, "Send voice message") }
            }
        } else {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(32.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box {
                    IconButton({ menu = true }, enabled = !sending) { Icon(Icons.Filled.Add, "Attach") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem({ Text("Photo or video") }, {
                            menu = false
                            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        })
                        DropdownMenuItem({ Text("File") }, { menu = false; pickFile.launch(arrayOf("*/*")) })
                        DropdownMenuItem({ Text("Record voice message") }, {
                            menu = false
                            stopPlaying()
                            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED) startRecording()
                            else askMic.launch(Manifest.permission.RECORD_AUDIO)
                        })
                        DropdownMenuItem({ Text("Send heart ❤️") }, { menu = false; onHeart() })
                    }
                }
                OutlinedTextField(text, { text = it.take(500) }, Modifier.weight(1f), shape = RoundedCornerShape(28.dp),
                    placeholder = { Text("Message") }, maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = glassFill(),
                    unfocusedContainerColor = glassFill()))
                IconButton({
                    onSend(text.trim(), quote())
                    text = ""
                    replying = null
                }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
    }

    viewing?.let { (item, picture) ->
        Dialog(onDismissRequest = { viewing = null }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(picture.asImageBitmap(), "Photo", Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { openAttachment(item); viewing = null }) { Text("Save") }
                    Button(onClick = { viewing = null }) { Text("Close") }
                }
            }
        }
    }
}
