package com.twoofus.app

import android.graphics.Bitmap
import java.util.Locale
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import android.location.Geocoder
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

/** The street or area at a spot, using the phone's own address lookup. */
@Suppress("DEPRECATION")
@Composable
private fun placeName(lat: Double, lng: Double, saved: String): String {
    val context = LocalContext.current
    var found by remember(lat, lng) { mutableStateOf("Finding address…") }
    LaunchedEffect(lat, lng, saved) {
        if (saved.isEmpty()) found = withContext(Dispatchers.IO) {
            runCatching {
                Geocoder(context, Locale.getDefault()).getFromLocation(lat, lng, 1)?.firstOrNull()?.let {
                    listOfNotNull(it.subThoroughfare, it.thoroughfare).joinToString(" ")
                        .ifEmpty { it.subLocality ?: it.locality ?: "" }
                }
            }.getOrNull().orEmpty().ifEmpty { "Unnamed place" }
        }
    }
    return saved.ifEmpty { found }
}

/** A white dot with a coloured ring, for where a trip began. */
private fun dot(colour: Int, density: Float): Bitmap {
    val size = (20 * density).toInt()
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = colour
    canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4 * density, paint)
    return out
}

@Composable
private fun TripMap(trip: Trip, modifier: Modifier) {
    if (LocalInspectionMode.current) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
        return
    }
    val dark = isDark()
    val colour = MaterialTheme.colorScheme.primary.toArgb()
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { MapView(it).apply { setMultiTouchControls(true) } },
        onRelease = { it.onDetach() },
        update = { map ->
            val density = map.resources.displayMetrics.density
            val spots = trip.points.map { GeoPoint(it.lat, it.lng) }
            tint(map, dark)
            map.overlays.clear()
            map.overlays.add(Polyline(map).apply {
                setPoints(spots)
                outlinePaint.color = colour
                outlinePaint.strokeWidth = 5 * density
            })
            map.overlays.add(Marker(map).apply {
                position = spots.first()
                icon = BitmapDrawable(map.resources, dot(colour, density))
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            })
            map.overlays.add(Marker(map).apply {
                position = spots.last()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            })
            // framed once the map knows its size
            map.addOnFirstLayoutListener { _, _, _, _, _ ->
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(spots), false, (40 * density).toInt())
            }
            if (map.width > 0) map.zoomToBoundingBox(BoundingBox.fromGeoPoints(spots), false, (40 * density).toInt())
            map.invalidate()
        },
    )
}

/** The name of where a trip started or ended. */
@Composable
private fun endName(point: TrailPoint) = placeName(point.lat, point.lng, point.place)

@Composable
private fun StayCard(stay: Stay) {
    val name = placeName(stay.lat, stay.lng, stay.place)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("At $name", style = MaterialTheme.typography.titleLarge)
                Text("${clockOf(stay.from)} – ${clockOf(stay.until)} · ${duration((stay.until - stay.from) / 1000)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (stay.place.equals("Home", ignoreCase = true)) "🏠" else "📍",
                style = MaterialTheme.typography.displaySmall)
        }
        if (stay.ongoing) Text("🕒 Happening now", Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primaryContainer).padding(12.dp))
    }
}

@Composable
private fun TripCard(trip: Trip, onOpen: () -> Unit) {
    val start = endName(trip.points.first())
    val end = endName(trip.points.last())
    Panel {
        Box {
            TripMap(trip, Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)))
            // covers the small map, so a swipe scrolls the page and a tap opens the trip
            Box(Modifier.matchParentSize().clickable(onClick = onOpen))
        }
        Column(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$start → $end", style = MaterialTheme.typography.titleLarge)
            Text("${clockOf(trip.from)} – ${clockOf(trip.until)} · ${distanceText(trip.metres)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TripDetails(name: String, trip: Trip, onBack: () -> Unit) {
    val start = endName(trip.points.first())
    val end = endName(trip.points.last())
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            BackLink(onBack)
            Text("$name's ${distanceText(trip.metres)} trip", style = MaterialTheme.typography.titleLarge)
            Text("${clockOf(trip.from)} – ${clockOf(trip.until)} (${duration((trip.until - trip.from) / 1000)})",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TripMap(trip, Modifier.weight(1f).fillMaxWidth())
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$name's trip details", style = MaterialTheme.typography.titleLarge)
            listOf(Triple("○", start, trip.from), Triple("●", end, trip.until)).forEach { (mark, place, at) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(mark, color = MaterialTheme.colorScheme.primary)
                    Text(place, Modifier.weight(1f))
                    Text(clockOf(at))
                }
            }
            Text("Map data © OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Today as a timeline for one of us: where we stayed and the trips in between. */
@Composable
fun HistoryScreen(
    person: Map<String, Any>,
    name: String,
    partnerName: String,
    showPartner: Boolean,
    onShowPartner: (Boolean) -> Unit,
    hidden: Boolean,
    points: List<TrailPoint>,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    var open by remember(showPartner) { mutableStateOf<Trip?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    val trip = open
    if (trip != null && !hidden) {
        TripDetails(name, trip) { open = null }
        return
    }

    val updated = person["updated"] as? Long ?: 0L
    val live = person["sharing"] == true && now - updated <= 3 * 60_000
    val segments = if (hidden) emptyList() else timeline(points, maxOf(now, points.lastOrNull()?.at ?: 0L), live)

    Page {
        BackLink(onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(showPartner, { onShowPartner(true) }, { Text(partnerName) })
            FilterChip(!showPartner, { onShowPartner(false) }, { Text("Me") })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Avatar(person, name, 58, if (showPartner) Blush else Sky)
            Column {
                Text(name, style = MaterialTheme.typography.headlineSmall)
                Text(when {
                    person["sharing"] != true -> "Sharing is off"
                    live -> "Last updated now"
                    updated > 0 -> "Last updated ${clockOf(updated)}"
                    else -> "Not updating yet"
                }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (hidden) Panel { Text("Hidden while your partner's sharing is off.") }
        else if (segments.isEmpty()) Panel { Text("Nothing yet today. Stays and trips show up as you move around.") }
        segments.forEach { segment ->
            when (segment) {
                is Stay -> StayCard(segment)
                is Trip -> TripCard(segment) { open = segment }
            }
        }
        if (!showPartner) TextButton(onClick = { clearing = true }) { Text("Delete my location history") }
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Delete your location history?") },
        text = { Text("This can't be undone.") },
        confirmButton = { TextButton(onClick = { clearing = false; onClear() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
    )
}
