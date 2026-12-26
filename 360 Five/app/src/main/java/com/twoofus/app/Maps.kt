package com.twoofus.app

import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay

/** Dims the map tiles in dark mode. */
private fun tint(map: MapView, dark: Boolean) =
    map.overlayManager.tilesOverlay.setColorFilter(if (dark) TilesOverlay.INVERT_COLORS else null)

/** A round picture or initial with a ring, and a name label under the highlighted one. */
private fun pinBitmap(data: Map<String, Any>, name: String, big: Boolean, fill: Int, ring: Int,
                      label: Boolean, density: Float): Bitmap {
    val circle = (if (big) 64 else 50) * density
    val width = maxOf(circle, 90 * density).toInt()
    val height = (circle + if (label) 34 * density else 0f).toInt()
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val x = width / 2f
    val y = circle / 2
    val inner = y - (if (big) 5 else 3) * density

    paint.color = ring
    canvas.drawCircle(x, y, y, paint)
    paint.color = fill
    canvas.drawCircle(x, y, inner, paint)
    val photo = photoOf(data)
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.DEFAULT_BOLD
    if (photo != null) {
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(x, y, inner, Path.Direction.CW) })
        val side = minOf(photo.width, photo.height)
        val left = (photo.width - side) / 2
        val top = (photo.height - side) / 2
        canvas.drawBitmap(photo, Rect(left, top, left + side, top + side),
            RectF(x - inner, y - inner, x + inner, y + inner), paint)
        canvas.restore()
    } else {
        paint.color = android.graphics.Color.BLACK
        paint.textSize = circle * 0.34f
        canvas.drawText(name.take(1).uppercase(), x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }
    if (label) {
        paint.textSize = 14 * density
        val half = minOf(width / 2f, paint.measureText(name) / 2 + 12 * density)
        val top = circle + 6 * density
        paint.color = android.graphics.Color.WHITE
        canvas.drawRoundRect(x - half, top, x + half, height.toFloat(), 12 * density, 12 * density, paint)
        paint.color = 0xFF3D1F29.toInt()
        canvas.drawText(name, x, top + 19 * density, paint)
    }
    return out
}

private fun spotOf(data: Map<String, Any>): GeoPoint? {
    val lat = data["lat"] as? Double
    val lng = data["lng"] as? Double
    return if (data["sharing"] == true && lat != null && lng != null) GeoPoint(lat, lng) else null
}

/** Moves the map so that everyone who is sharing is on screen, above the bottom card. */
private fun showEveryone(map: MapView, spots: List<GeoPoint>) {
    if (spots.isEmpty()) return
    map.post {
        map.setMapCenterOffset(0, -map.height / 8)
        if (spots.size > 1 && spots[0].distanceToAsDouble(spots[1]) > 200) {
            map.zoomToBoundingBox(BoundingBox.fromGeoPoints(spots), false, (90 * map.resources.displayMetrics.density).toInt())
        } else {
            map.controller.setZoom(17.0)
            map.controller.setCenter(GeoPoint(spots.map { it.latitude }.average(), spots.map { it.longitude }.average()))
        }
    }
}

@Composable
fun LocationScreen(
    mine: Map<String, Any>,
    partner: Map<String, Any>?,
    selected: Int,
    onSelect: (Int) -> Unit,
    places: List<String>,
    canSave: Boolean,
    onSave: (String) -> Unit,
    onRemove: (String) -> Unit,
    onHistory: () -> Unit,
) {
    val partnerName = partner?.get("name") as? String ?: "Partner"
    // index 0 is me, 1 is my partner
    val people = listOf(mine, partner ?: emptyMap())
    val names = listOf("You", partnerName)
    val spots = people.map(::spotOf)
    val found = spots.filterNotNull()
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().clipToBounds()) {
        if (LocalInspectionMode.current) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
        } else {
            val dark = isDark()
            val line = MaterialTheme.colorScheme.primary.toArgb()
            var framed by remember { mutableIntStateOf(0) }
            var focused by remember { mutableIntStateOf(selected) }
            AndroidView(
                modifier = Modifier.fillMaxSize().clipToBounds(),
                factory = {
                    MapView(it).apply {
                        setMultiTouchControls(true)
                        controller.setZoom(15.0)
                    }
                },
                update = { map ->
                    val density = map.resources.displayMetrics.density
                    tint(map, dark)
                    map.overlays.clear()
                    if (found.size == 2) map.overlays.add(Polyline(map).apply {
                        setPoints(found)
                        outlinePaint.color = line
                        outlinePaint.strokeWidth = 3 * density
                        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(8 * density, 6 * density), 0f)
                    })
                    spots.forEachIndexed { i, spot ->
                        if (spot == null) return@forEachIndexed
                        val big = selected == i
                        val bitmap = pinBitmap(people[i], names[i], big,
                            (if (i == 0) Sky else Blush).toArgb(), if (big) Rose.toArgb() else -1, big, density)
                        map.overlays.add(Marker(map).apply {
                            position = spot
                            icon = BitmapDrawable(map.resources, bitmap)
                            // the middle of the circle sits on the spot, not the label below it
                            setAnchor(Marker.ANCHOR_CENTER, (if (big) 32 else 25) * density / bitmap.height)
                            setOnMarkerClickListener { _, _ -> onSelect(i); true }
                        })
                    }
                    if (found.size > framed) showEveryone(map, found)
                    framed = found.size
                    // centre on whoever was just tapped
                    if (focused != selected) {
                        focused = selected
                        spots[selected]?.let { spot ->
                            map.post {
                                map.controller.setZoom(17.0)
                                map.controller.setCenter(spot)
                            }
                        }
                    }
                    map.invalidate()
                },
            )
        }

        val event = partner?.get("placeEvent") as? Map<*, *>
        val at = event?.get("at") as? Long
        if (partner?.get("sharing") == true && at != null && System.currentTimeMillis() - at <= 12 * ALERT_MILLIS) {
            val verb = if (event["type"] == "arrived") "arrived at" else "left"
            Box(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp)) {
                Panel { Text("$partnerName $verb ${event["place"]} · ${clockOf(at)}") }
            }
        }

        Box(Modifier.align(Alignment.BottomCenter).padding(12.dp)) {
            Panel {
                val who = people[selected]
                val moving = motionLabel(who["motion"] as? String)?.substringAfter(' ')?.lowercase()
                val apart = if (found.size == 2) {
                    val metres = found[0].distanceToAsDouble(found[1])
                    if (metres < 1000) "${metres.toInt()} m" else "%.1f km".format(metres / 1000)
                } else null
                Text(when {
                    partner == null -> "Connect with your partner under More"
                    spots[selected] == null -> "Waiting for ${names[selected]} to share a location"
                    else -> listOfNotNull(
                        names[selected] + (if (selected == 0) " are " else " is ") + (moving ?: "here"),
                        apart?.let { "$it ${if (selected == 0) "apart" else "away"}" }).joinToString(" · ")
                }, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer).padding(14.dp))
                LineButton("Previous locations", Modifier.fillMaxWidth(), onClick = onHistory)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Saved places", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    MainButton("Save here", enabled = canSave) { naming = true }
                }
                Row {
                    places.take(4).forEach { place -> TextButton(onClick = { removing = place }) { Text(place) } }
                    if (places.isEmpty()) Text("None yet")
                }
                Text("Map data © OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (naming) AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text("Save where you are") },
        text = { OutlinedTextField(name, { name = it.take(20) }, label = { Text("Name, such as Home") }) },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()); name = ""; naming = false }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
    )
    removing?.let { place ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove $place?") },
            confirmButton = { TextButton(onClick = { onRemove(place); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** Today's path for one of us, with the places we stayed. */
@Composable
fun HistoryScreen(
    partnerName: String,
    showPartner: Boolean,
    onShowPartner: (Boolean) -> Unit,
    hidden: Boolean,
    points: List<TrailPoint>,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    var focus by remember { mutableStateOf<Stop?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val dark = isDark()
    val colour = MaterialTheme.colorScheme.primary.toArgb()
    Page {
        BackLink(onBack)
        Title("Previous locations")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(showPartner, { onShowPartner(true); focus = null }, { Text(partnerName) })
            FilterChip(!showPartner, { onShowPartner(false); focus = null }, { Text("Me") })
        }
        Panel {
            if (hidden) Text("Hidden while your partner's sharing is off.")
            else if (points.isEmpty()) Text("No path recorded today.")
            else {
                if (!LocalInspectionMode.current) AndroidView(
                    modifier = Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(16.dp)),
                    factory = {
                        MapView(it).apply {
                            setMultiTouchControls(true)
                            setOnTouchListener { view, _ ->
                                view.parent.requestDisallowInterceptTouchEvent(true)
                                false
                            }
                        }
                    },
                    update = { map ->
                        tint(map, dark)
                        map.overlays.clear()
                        // a new line each time sharing was switched back on, so gaps aren't joined up
                        val parts = mutableListOf<MutableList<GeoPoint>>()
                        points.forEach {
                            if (it.start || parts.isEmpty()) parts.add(mutableListOf())
                            parts.last().add(GeoPoint(it.lat, it.lng))
                        }
                        parts.forEach { part ->
                            map.overlays.add(Polyline(map).apply {
                                setPoints(part)
                                outlinePaint.color = colour
                                outlinePaint.strokeWidth = 5 * map.resources.displayMetrics.density
                            })
                        }
                        listOf("Start" to points.first(), "Latest" to points.last()).forEach { (label, p) ->
                            map.overlays.add(Marker(map).apply {
                                position = GeoPoint(p.lat, p.lng)
                                title = "$label ${clockOf(p.at)}"
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            })
                        }
                        val chosen = focus
                        map.post {
                            val all = points.map { GeoPoint(it.lat, it.lng) }
                            val spread = all.any { it.distanceToAsDouble(all.first()) > 200 }
                            if (chosen == null && spread) {
                                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(all), false, 80)
                            } else {
                                map.controller.setZoom(17.0)
                                map.controller.setCenter(chosen?.let { GeoPoint(it.lat, it.lng) } ?: all.last())
                            }
                        }
                        map.invalidate()
                    },
                )
                stops(points).forEachIndexed { i, stop ->
                    TextButton(onClick = { focus = if (focus == stop) null else stop }) {
                        Text("${i + 1}. ${clockOf(stop.from)} to ${clockOf(stop.until)} · ${duration((stop.until - stop.from) / 1000)}")
                    }
                }
                Text("Last recorded at ${clockOf(points.last().at)}", style = MaterialTheme.typography.bodySmall)
                Text("Map data © OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
            }
            if (!showPartner) TextButton(onClick = { clearing = true }) { Text("Delete my location history") }
        }
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Delete your location history?") },
        text = { Text("This can't be undone.") },
        confirmButton = { TextButton(onClick = { clearing = false; onClear() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
    )
}
