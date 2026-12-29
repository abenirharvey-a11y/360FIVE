package com.twoofus.app

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Base64
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream

/** A photo one of us sent. */
data class Ping(
    val id: String,
    val from: String,
    val at: Long,
    val image: String,
    val seenBy: List<String> = emptyList(),
    val deletedBy: List<String> = emptyList(),
) {
    companion object {
        fun of(id: String, data: Map<String, Any>) = Ping(
            id = id,
            from = data["from"] as? String ?: "",
            at = data["at"] as? Long ?: 0L,
            image = data["image"] as? String ?: "",
            seenBy = (data["seenBy"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
            deletedBy = (data["deletedBy"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
        )
    }
}

// each filter is a 4 x 5 colour matrix
private fun matrix(r: FloatArray, g: FloatArray, b: FloatArray) = r + g + b + floatArrayOf(0f, 0f, 0f, 1f, 0f)
private fun row(r: Float, g: Float, b: Float, add: Float = 0f) = floatArrayOf(r, g, b, 0f, add)

private val filters: List<Pair<String, FloatArray>> = listOf(
    "Original" to matrix(row(1f, 0f, 0f), row(0f, 1f, 0f), row(0f, 0f, 1f)),
    "Warm" to matrix(row(1.15f, 0f, 0f, 8f), row(0f, 1.02f, 0f), row(0f, 0f, 0.85f)),
    "Cool" to matrix(row(0.88f, 0f, 0f), row(0f, 1f, 0f), row(0f, 0f, 1.18f, 8f)),
    "Black and white" to matrix(row(0.33f, 0.59f, 0.11f), row(0.33f, 0.59f, 0.11f), row(0.33f, 0.59f, 0.11f)),
    "Vintage" to matrix(row(0.39f, 0.77f, 0.19f), row(0.35f, 0.69f, 0.17f), row(0.27f, 0.53f, 0.13f)),
    "Rosy" to matrix(row(1.1f, 0f, 0f, 18f), row(0f, 0.95f, 0f), row(0f, 0f, 1f, 6f)),
)

/** Turns the shot upright, mirrors a selfie, and keeps it small enough to store as text. */
private fun upright(shot: ImageProxy, selfie: Boolean): Bitmap {
    val raw = shot.toBitmap()
    val scale = 720f / maxOf(raw.width, raw.height)
    val turn = Matrix().apply {
        postScale(scale, scale)
        postRotate(shot.imageInfo.rotationDegrees.toFloat())
        if (selfie) postScale(-1f, 1f)
    }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, turn, true)
}

private fun encode(photo: Bitmap, filter: FloatArray): String {
    val out = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(filter) }
    android.graphics.Canvas(out).drawBitmap(photo, 0f, 0f, paint)
    val bytes = ByteArrayOutputStream()
    out.compress(Bitmap.CompressFormat.JPEG, 72, bytes)
    return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
}

@Composable
fun QuickPingScreen(
    partnerName: String,
    allowed: Boolean,
    onAllow: () -> Unit,
    onClose: () -> Unit,
    onArchive: () -> Unit,
    onSend: (String) -> Unit,
    onFail: (String?) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var chosen by remember { mutableIntStateOf(0) }
    var selfie by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val (filterName, filter) = filters[chosen]
    fun step(by: Int) { chosen = Math.floorMod(chosen + by, filters.size) }
    val preview = LocalInspectionMode.current
    val camera = if (preview) null else remember { LifecycleCameraController(context) }

    DisposableEffect(allowed) {
        if (allowed) camera?.bindToLifecycle(owner)
        onDispose { camera?.unbind() }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF1D1418)).safeDrawingPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Close", Modifier.clickable(onClick = onClose), color = Color.White)
            Text("Quick Ping", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text("Archive", Modifier.clickable(onClick = onArchive), color = Color.White)
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color.Black)
                .pointerInput(Unit) {
                    var moved = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { moved = 0f },
                        onDragEnd = { if (moved < -60) step(1) else if (moved > 60) step(-1) },
                    ) { _, by -> moved += by }
                },
            contentAlignment = Alignment.Center,
        ) {
            val taken = photo
            if (taken != null) {
                Image(taken.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                    colorFilter = ColorFilter.colorMatrix(ColorMatrix(filter)))
            } else if (!allowed) {
                MainButton("Allow camera", onClick = onAllow)
            } else if (camera != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        PreviewView(it).apply {
                            // a TextureView, so that the filter can be shown live
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            controller = camera
                        }
                    },
                    update = {
                        camera.cameraSelector = if (selfie) CameraSelector.DEFAULT_FRONT_CAMERA
                            else CameraSelector.DEFAULT_BACK_CAMERA
                        it.setLayerType(View.LAYER_TYPE_HARDWARE,
                            Paint().apply { colorFilter = ColorMatrixColorFilter(filter) })
                    },
                )
                Text("Flip", Modifier.align(Alignment.TopEnd).padding(14.dp).clip(CircleShape)
                    .background(Color(0x80000000)).clickable { selfie = !selfie }
                    .padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White)
            }
            Text(filterName, Modifier.align(Alignment.BottomCenter).padding(12.dp).clip(CircleShape)
                .background(Color(0x80000000)).padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Arrow("‹") { step(-1) }
            // the shutter takes a photo, or clears it to take another
            Box(Modifier.size(76.dp).clip(CircleShape).background(Blush).padding(6.dp).clip(CircleShape)
                .background(Color.White).clickable(enabled = allowed && !busy) {
                    if (photo != null) photo = null
                    else if (camera != null) {
                        busy = true
                        camera.takePicture(ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    photo = upright(image, selfie)
                                    image.close()
                                    busy = false
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    busy = false
                                    onFail(exception.message)
                                }
                            })
                    }
                })
            Arrow("›") { step(1) }
        }
        Text("Swipe left for the next filter, right for the previous one", color = Color(0xFFE8D5DB),
            style = MaterialTheme.typography.bodySmall)
        Button({ photo?.let { onSend(encode(it, filter)) } }, Modifier.fillMaxWidth().height(48.dp),
            enabled = photo != null,
            colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Color.White,
                disabledContainerColor = Color(0xFF4A2631), disabledContentColor = Color(0xFFBBA5AC))) {
            Text("Send to $partnerName")
        }
    }
}

@Composable
private fun Arrow(text: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).border(1.dp, Color.White, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
fun ArchiveScreen(
    pings: List<Ping>,
    me: String,
    partnerName: String,
    onBack: () -> Unit,
    onDownload: (Ping) -> Unit,
    onDelete: (Ping) -> Unit,
) {
    var open by remember { mutableStateOf<Ping?>(null) }
    var deleting by remember { mutableStateOf<Ping?>(null) }
    Page {
        BackLink(onBack)
        Title("Quick Ping archive")
        val mineToSee = pings.filter { me !in it.deletedBy }
        if (mineToSee.isEmpty()) Text("No pings yet.")
        mineToSee.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { ping ->
                    Box(Modifier.weight(1f)) {
                        Panel {
                            val image = remember(ping.id) { decode(ping.image)?.asImageBitmap() }
                            if (image != null) Image(image, null, Modifier.fillMaxWidth().aspectRatio(0.93f)
                                .clip(RoundedCornerShape(14.dp)).clickable { open = ping },
                                contentScale = ContentScale.Crop)
                            Text("${if (ping.from == me) "You" else partnerName} · ${timeOf(ping.at)}",
                                style = MaterialTheme.typography.bodySmall)
                            MainButton("Download", Modifier.fillMaxWidth()) { onDownload(ping) }
                            LineButton("Delete", Modifier.fillMaxWidth()) { deleting = ping }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    open?.let { ping ->
        AlertDialog(
            onDismissRequest = { open = null },
            text = { decode(ping.image)?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(),
                contentScale = ContentScale.FillWidth) } },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
    deleting?.let { ping ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete from your archive?") },
            confirmButton = { TextButton(onClick = { onDelete(ping); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The glass tab on the right edge of Home, with its name curving round a pink plus. */
@Composable
fun QuickPingTab(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Canvas(modifier.size(72.dp, 96.dp).clickable(onClick = onClick)) {
        val w = size.width
        val h = size.height
        val shape = android.graphics.Path().apply {
            moveTo(w, 0f)
            lineTo(w * 0.3f, h * 0.12f)
            quadTo(w * 0.06f, h * 0.17f, w * 0.04f, h * 0.36f)
            lineTo(0f, h * 0.7f)
            quadTo(0f, h * 0.91f, w * 0.26f, h * 0.93f)
            lineTo(w, h)
            close()
        }
        val curve = android.graphics.Path().apply {
            moveTo(w * 0.23f, h * 0.86f)
            quadTo(w * 0.08f, h * 0.35f, w * 0.6f, h * 0.16f)
        }
        drawIntoCanvas {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // frosted plum with a thin light edge
            paint.color = 0xD14A2435.toInt()
            it.nativeCanvas.drawPath(shape, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.dp.toPx()
            paint.color = 0x66FFFFFF
            it.nativeCanvas.drawPath(shape, paint)
            paint.style = Paint.Style.FILL
            paint.color = android.graphics.Color.WHITE
            paint.textSize = 10.dp.toPx()
            paint.isFakeBoldText = true
            paint.letterSpacing = 0.1f
            it.nativeCanvas.drawTextOnPath("QUICK PING", curve, 0f, 0f, paint)
        }
        val plus = Blush
        val x = w * 0.64f
        val y = h * 0.54f
        val arm = 14.dp.toPx()
        drawLine(plus, Offset(x - arm, y), Offset(x + arm, y), 5.dp.toPx(), StrokeCap.Round)
        drawLine(plus, Offset(x, y - arm), Offset(x, y + arm), 5.dp.toPx(), StrokeCap.Round)
    }
}
