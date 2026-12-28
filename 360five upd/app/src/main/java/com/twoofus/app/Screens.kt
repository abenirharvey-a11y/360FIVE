package com.twoofus.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// Screen layouts only: no Firebase here, so Android Studio can preview them.

/** How long a check-in or SOS stays on screen. */
const val ALERT_MILLIS = 60 * 60_000L

private val stamp = DateTimeFormatter.ofPattern("d MMM, h:mm a")
private val clockTime = DateTimeFormatter.ofPattern("h:mm a")
private val shortDay = DateTimeFormatter.ofPattern("MMM d")
private val longDay = DateTimeFormatter.ofPattern("MMM d, yyyy")

fun timeOf(at: Long): String = stamp.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
fun clockOf(at: Long): String = clockTime.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

private fun ago(seconds: Long) = if (seconds < 60) "just now" else "${duration(seconds)} ago"

fun duration(seconds: Long) = when {
    seconds < 60 -> "under 1 min"
    seconds < 3600 -> "${seconds / 60} min"
    else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
}

fun photoOf(data: Map<String, Any>): Bitmap? = (data["photo"] as? String)?.let(::decode)

fun decode(text: String): Bitmap? = runCatching {
    val bytes = Base64.decode(text, Base64.NO_WRAP)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(start: LocalDate?, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = start?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let {
                    val date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    if (!date.isAfter(LocalDate.now())) onPick(date)
                }
                onDismiss()
            }) { Text("OK") }
        },
    ) { DatePicker(state) }
}

// ---------- Home ----------

@Composable
fun Avatar(data: Map<String, Any>, name: String, size: Int, fill: Color) {
    val photo = remember(data["photo"]) { photoOf(data)?.asImageBitmap() }
    val shape = Modifier.size(size.dp).clip(CircleShape)
    if (photo != null) Image(photo, null, shape, contentScale = ContentScale.Crop)
    else Box(shape.background(fill), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Ink, fontSize = (size / 2.8f).sp,
            style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun Dot(on: Boolean) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(if (on) Green else Gray))
}

@Composable
private fun Pill(text: String, back: Color, ink: Color) {
    Text(text, Modifier.clip(RoundedCornerShape(10.dp)).background(back).padding(horizontal = 10.dp, vertical = 4.dp),
        color = ink, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun now(every: Long): Long {
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(every) { while (true) { delay(every); time = System.currentTimeMillis() } }
    return time
}

@Composable
fun PartnerCard(data: Map<String, Any>, streaks: Map<String, Int>, onTap: () -> Unit) {
    val time = now(15_000)
    val name = data["name"] as? String ?: "Your partner"
    val updated = data["updated"] as? Long ?: 0L
    val live = data["sharing"] == true && time - updated <= 3 * 60_000
    val app = data["app"] as? String
    val since = data["since"] as? Long

    Panel(Modifier.clickable(onClick = onTap)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Avatar(data, name, 58, Blush)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    Dot(live && app != null)
                }
                Text(when {
                    data["sharing"] != true -> "Sharing is off"
                    !live -> "Not updating right now"
                    else -> "Sharing location"
                }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val battery = data["battery"] as? Long
                if (live && battery != null) {
                    if (battery <= 15) Pill("Low battery: $battery%", Color(0xFFFEE2E2), Color(0xFF991B1B))
                    else Text("Battery $battery%" + if (data["charging"] == true) ", charging" else "",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val mood = listOfNotNull(data["emoji"] as? String, data["status"] as? String)
            .filter { it.isNotEmpty() }.joinToString(" ")
        if (mood.isNotEmpty()) Text(mood, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primaryContainer).padding(14.dp))
        if (live) {
            val using = if (app == null || since == null) "Screen is off" else "Using $app for ${duration((time - since) / 1000)}"
            val run = app?.let { streaks[it] } ?: 0
            Text(using + if (run >= 2) " · $run-day streak" else "")
            val moving = motionLabel(data["motion"] as? String)
            val place = data["place"] as? String
            listOfNotNull(moving, place?.let { "At $it" }).takeIf { it.isNotEmpty() }
                ?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
        }
        val alert = data["alert"] as? Map<*, *>
        val at = alert?.get("at") as? Long
        if (data["sharing"] == true && at != null && time - at <= ALERT_MILLIS) {
            val sos = alert["type"] == "sos"
            Text((if (sos) "SOS sent " else "Checked in ") + ago((time - at) / 1000),
                color = if (sos) Red else Color(0xFF15803D))
        }
    }
}

@Composable
fun MyCard(
    data: Map<String, Any>,
    onSharing: (Boolean) -> Unit,
    onStatus: (String, String) -> Unit,
    onTap: () -> Unit,
) {
    val name = data["name"] as? String ?: "You"
    val sharing = data["sharing"] == true
    val emoji = data["emoji"] as? String ?: "😊"
    var picked by remember(emoji) { mutableStateOf(emoji.ifEmpty { "😊" }) }
    var text by remember(data["status"]) { mutableStateOf(data["status"] as? String ?: "") }
    var choosing by remember { mutableStateOf(false) }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.clickable(onClick = onTap)) { Avatar(data, name, 48, Sky) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("You", style = MaterialTheme.typography.titleMedium)
                    Dot(sharing)
                }
                Text(if (sharing) "Sharing location" else "Sharing is off",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = sharing, onCheckedChange = onSharing)
        }
        Text("Your status", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                LineButton(picked) { choosing = true }
                DropdownMenu(choosing, { choosing = false }) {
                    listOf("😊", "🥰", "😴", "📚", "🍜", "🏃", "🎮", "😢").forEach {
                        DropdownMenuItem({ Text(it) }, { picked = it; choosing = false })
                    }
                }
            }
            OutlinedTextField(text, { text = it.take(60) }, Modifier.weight(1f), singleLine = true,
                shape = RoundedCornerShape(14.dp), placeholder = { Text("What are you up to?", maxLines = 1) })
            MainButton("Post") { onStatus(picked, text.trim()) }
        }
    }
}

@Composable
fun HomeScreen(
    mine: Map<String, Any>,
    partner: Map<String, Any>?,
    streaks: Map<String, Int>,
    newPingFrom: String?,
    unread: Int,
    onViewPing: () -> Unit,
    onPartner: () -> Unit,
    onMe: () -> Unit,
    onSharing: (Boolean) -> Unit,
    onStatus: (String, String) -> Unit,
    onCountdown: () -> Unit,
    onMessage: () -> Unit,
    onCall: () -> Unit,
    onSong: () -> Unit,
    onHeart: () -> Unit,
    onAlert: (String) -> Unit,
    onConnect: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    Page {
        Title("360 Five")
        if (newPingFrom != null) Text("$newPingFrom sent a Quick Ping · View",
            Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF2CC)).clickable(onClick = onViewPing)
                .padding(horizontal = 14.dp, vertical = 12.dp), color = Color(0xFF5A4300))
        if (partner == null) Panel(Modifier.clickable(onClick = onConnect)) {
            Text("Connect with your partner", style = MaterialTheme.typography.titleLarge)
            Text("Open More to create or enter a pairing code.")
        } else PartnerCard(partner, streaks, onPartner)
        MyCard(mine, onSharing, onStatus, onMe)
        if (partner != null) {
            Tile("Countdown to our days", Modifier.fillMaxWidth(), onClick = onCountdown)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(if (unread > 0) "Message ($unread)" else "Message", Modifier.weight(1f), onClick = onMessage)
                Tile("Call", Modifier.weight(1f), onClick = onCall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Share song", Modifier.weight(1f), onClick = onSong)
                Tile("Send heart", Modifier.weight(1f), filled = true, onClick = onHeart)
            }
            val sharing = mine["sharing"] == true
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineButton("I'm okay", Modifier.weight(1f), sharing) { onAlert("ok") }
                Button({ confirming = true }, Modifier.weight(1f).height(48.dp), enabled = sharing,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White)) { Text("SOS") }
            }
            // keeps the last row clear of the Quick Ping tab
            Spacer(Modifier.height(96.dp))
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Send SOS?") },
        text = { Text("Your partner is alerted if their sharing is on. This is not an emergency service: in danger, call 999 or 995.") },
        confirmButton = { TextButton(onClick = { confirming = false; onAlert("sos") }) { Text("Send") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}

// ---------- Stats ----------

/** Time per day (or per month) as bars or as a line. */
@Composable
private fun TrendChart(points: List<Pair<String, Long>>, line: Boolean) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.surfaceVariant
    val top = points.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    Text("Highest: ${duration(top)}", style = MaterialTheme.typography.bodySmall)
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val slot = size.width / points.size.coerceAtLeast(1)
        fun yOf(value: Long) = size.height - size.height * value / top
        listOf(0f, 0.5f, 1f).forEach {
            drawLine(grid, Offset(0f, size.height * it), Offset(size.width, size.height * it), 1.dp.toPx())
        }
        var before: Offset? = null
        points.forEachIndexed { i, (_, value) ->
            if (line) {
                val here = Offset(slot * (i + 0.5f), yOf(value))
                before?.let { drawLine(color, it, here, 3.dp.toPx(), StrokeCap.Round) }
                drawCircle(color, 3.dp.toPx(), here)
                before = here
            } else {
                drawRect(color, Offset(slot * i + slot * 0.15f, yOf(value)), Size(slot * 0.7f, size.height - yOf(value)))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOfNotNull(points.firstOrNull(), points.getOrNull(points.size / 2), points.lastOrNull()).forEach {
            Text(it.first, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun AppIcon(app: String, encoded: String?) {
    val image = remember(encoded) { encoded?.let { decode(it)?.asImageBitmap() } }
    if (image != null) Image(image, null, Modifier.size(36.dp))
    else {
        val colors = listOf(Color(0xFF2F63F6), Color(0xFFC12A7B), Color(0xFF222222), Color(0xFF0866D9), Color(0xFF5F6368))
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(colors[Math.floorMod(app.hashCode(), colors.size)]),
            contentAlignment = Alignment.Center) {
            Text(app.take(1).uppercase(), color = Color.White)
        }
    }
}

@Composable
fun StatsScreen(
    partnerName: String?,
    showPartner: Boolean,
    onShowPartner: (Boolean) -> Unit,
    days: Int,
    onDays: (Int) -> Unit,
    hidden: Boolean,
    totals: List<Pair<String, Long>>,
    icons: Map<String, String>,
    streaks: Map<String, Int>,
    chart: String,
    trend: List<Pair<String, Long>>,
) {
    var showAll by remember { mutableStateOf(false) }
    val theirs = showPartner && partnerName != null
    Page {
        Title(if (theirs) "$partnerName's app time" else "My app time")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Today" to 1, "Week" to 7, "Month" to 30, "Year" to 365).forEach { (text, n) ->
                LineChip(text, days == n, Modifier.weight(1f)) { onDays(n) }
            }
        }
        if (partnerName != null) TextButton(onClick = { onShowPartner(!showPartner) }) {
            Text(if (showPartner) "See my app time" else "See $partnerName's app time")
        }
        Panel {
            if (hidden) Text("Hidden while your partner's sharing is off.")
            else if (totals.isEmpty()) Text("Nothing recorded yet.")
            else {
                val colors = listOf(Color(0xFF5561C9), Color(0xFFD94F78), Color(0xFF1F9E8A),
                    Color(0xFFD99A1E), Color(0xFF8E5BD0))
                val grey = Color(0xFFA89AA0)
                val all = totals.sumOf { it.second }.coerceAtLeast(1)
                if (chart == "Pie") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(200.dp).padding(14.dp)) {
                            var start = -90f
                            val slices = totals.take(5).map { it.second } + totals.drop(5).sumOf { it.second }
                            slices.forEachIndexed { i, secs ->
                                val sweep = secs * 360f / all
                                drawArc(colors.getOrElse(i) { grey }, start, sweep, useCenter = false,
                                    style = Stroke(24.dp.toPx()))
                                start += sweep
                            }
                        }
                        Text(duration(all))
                    }
                } else {
                    Text("Total: ${duration(all)}")
                    if (days == 1) Text("Last 7 days", style = MaterialTheme.typography.bodySmall)
                    TrendChart(trend, line = chart == "Line")
                }
                (if (showAll) totals else totals.take(5)).forEachIndexed { i, (app, secs) ->
                    val color = colors.getOrElse(i) { grey }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(app, icons[app])
                            Column(Modifier.weight(1f)) {
                                Text(app, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val run = streaks[app] ?: 0
                                if (run >= 2) Text("$run-day streak", color = Color(0xFFB45309),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Text("${duration(secs)} · ${secs * 100 / all}%")
                        }
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Box(Modifier.fillMaxWidth(secs.toFloat() / all).fillMaxHeight().background(color))
                        }
                    }
                }
                if (totals.size > 5) TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) "Show less" else "Show all apps")
                }
            }
        }
    }
}

@Composable
private fun LineChip(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(CircleShape)
            .background(if (on) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = MaterialTheme.colorScheme.primary, maxLines = 1) }
}

// ---------- More ----------

/** Pairing as it stands: a partner, a code waiting to be used, or nothing yet. */
@Composable
private fun Connection(
    code: String?,
    partnerName: String?,
    onCreate: () -> Unit,
    onConnect: (String) -> Unit,
    onUnpair: () -> Unit,
) {
    var entered by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    Panel {
        Text("Partner connection", style = MaterialTheme.typography.titleLarge)
        when {
            partnerName != null -> {
                Text("Connected with $partnerName")
                LineButton("Unpair") { confirming = true }
            }
            code != null -> {
                Text("Give your partner this code")
                Text(code, style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = onUnpair) { Text("Cancel") }
            }
            else -> {
                MainButton("Generate pairing code", Modifier.fillMaxWidth(), onClick = onCreate)
                Text("Or enter your partner's code", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(entered, { entered = it.uppercase().filter(Char::isLetterOrDigit).take(8) },
                        Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("8-character code") })
                    LineButton("Connect", enabled = entered.length == 8) { onConnect(entered) }
                }
            }
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Unpair?") },
        text = { Text("You will both stop seeing each other.") },
        confirmButton = { TextButton(onClick = { confirming = false; onUnpair() }) { Text("Unpair") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}

@Composable
private fun DateRow(label: String, date: LocalDate?, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            LineButton(date?.let { longDay.format(it) } ?: "Set date") { picking = true }
        }
    }
    if (picking) DateDialog(date, { picking = false }, onPick)
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Checkbox(checked, onChange)
    }
}

@Composable
fun MoreScreen(
    code: String?,
    partnerName: String?,
    anniversary: LocalDate?,
    chart: String,
    dark: Boolean,
    isOn: (String) -> Boolean,
    onSwitch: (String, Boolean) -> Unit,
    onChart: (String) -> Unit,
    onDark: (Boolean) -> Unit,
    onProfile: () -> Unit,
    onCreate: () -> Unit,
    onConnect: (String) -> Unit,
    onUnpair: () -> Unit,
    onAnniversary: (LocalDate) -> Unit,
    onLogOut: () -> Unit,
) {
    Page {
        Title("More")
        Panel(Modifier.clickable(onClick = onProfile)) {
            Text("Edit profile", style = MaterialTheme.typography.titleMedium)
        }
        Connection(code, partnerName, onCreate, onConnect, onUnpair)
        if (partnerName != null) DateRow("Anniversary date", anniversary, onAnniversary)
        Panel {
            Text("Preferences", style = MaterialTheme.typography.titleLarge)
            Text("Stats graph style", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Pie", "Bar", "Line").forEach { name ->
                    Row(Modifier.weight(1f).border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                        .clickable { onChart(name) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        RadioButton(chart == name, { onChart(name) })
                        Text(name)
                    }
                }
            }
            listOf("all" to "In-app notifications", "battery" to "Low battery alert (15%)",
                "place" to "Arrived home alert").forEach { (key, label) ->
                var on by remember { mutableStateOf(isOn(key)) }
                CheckRow(label, on) { on = it; onSwitch(key, it) }
            }
            CheckRow("Dark mode", dark, onDark)
        }
        Panel {
            Text("Privacy and safety", style = MaterialTheme.typography.titleLarge)
            Text("Your partner sees your location and app use only while sharing is on. Places you visited " +
                "are kept for today only. You can stop or unpair at any time. This is not an emergency service.")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(true); Text("Using phone")
                Spacer(Modifier.width(12.dp))
                Dot(false); Text("Screen off")
            }
        }
        TextButton(onClick = onLogOut) { Text("Log out") }
    }
}

// ---------- Profile ----------

/** Everything about me that can be edited. */
data class ProfileData(
    val name: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val username: String = "",
    val birthday: LocalDate? = null,
    val gender: String = "",
    val phone: String = "",
) {
    fun toMap(): Map<String, Any> = buildMap {
        put("name", name.trim())
        put("firstName", firstName.trim())
        put("lastName", lastName.trim())
        put("username", username.trim())
        birthday?.let { put("birthday", it.toString()) }
        put("gender", gender)
        put("phone", phone.trim())
    }

    companion object {
        fun of(data: Map<String, Any>) = ProfileData(
            name = data["name"] as? String ?: "",
            firstName = data["firstName"] as? String ?: "",
            lastName = data["lastName"] as? String ?: "",
            username = data["username"] as? String ?: "",
            birthday = parseDate(data["birthday"] as? String),
            gender = data["gender"] as? String ?: "",
            phone = data["phone"] as? String ?: "",
        )
    }
}

@Composable
fun ProfileScreen(
    data: Map<String, Any>,
    email: String,
    onBack: () -> Unit,
    onSave: (ProfileData) -> Unit,
    onPhoto: () -> Unit,
    onEmail: (String) -> Unit,
    onPassword: () -> Unit,
) {
    val saved = ProfileData.of(data)
    var form by remember(saved) { mutableStateOf(saved) }
    var newEmail by remember(email) { mutableStateOf(email) }
    var picking by remember { mutableStateOf(false) }
    Page {
        BackLink(onBack)
        Title("Edit profile")
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.clickable(onClick = onPhoto)) { Avatar(data, form.name, 96, Blush) }
            TextButton(onClick = onPhoto) { Text("Change photo") }
        }
        Labeled("Display name", form.name, { form = form.copy(name = it.take(30)) })
        Labeled("First Name", form.firstName, { form = form.copy(firstName = it.take(30)) })
        Labeled("Last Name", form.lastName, { form = form.copy(lastName = it.take(30)) })
        Labeled("Username", form.username, { form = form.copy(username = it.take(20)) })
        LineButton(form.birthday?.let { "Date of Birth: ${longDay.format(it)}" } ?: "Add date of birth",
            Modifier.fillMaxWidth()) { picking = true }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Female", "Male", "Other").forEach { g ->
                FilterChip(form.gender == g, { form = form.copy(gender = g) }, { Text(g) })
            }
        }
        MainButton("Save", Modifier.fillMaxWidth(), form.name.isNotBlank()) { onSave(form) }
        HorizontalDivider()
        Labeled("Email Address", newEmail, { newEmail = it })
        LineButton("Change email", enabled = newEmail.isNotBlank() && newEmail.trim() != email) { onEmail(newEmail.trim()) }
        TextButton(onClick = onPassword) { Text("Email me a link to change my password") }
    }
    if (picking) DateDialog(form.birthday, { picking = false }) { form = form.copy(birthday = it) }
}

// ---------- Countdown ----------

@Composable
private fun Countdown(title: String, target: LocalDate, now: LocalDateTime) {
    Panel {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (target == now.toLocalDate()) Text("Today 🎉", style = MaterialTheme.typography.headlineLarge)
            else {
                Text(timeLeft(now, target).joinToString(" : ") { "%02d".format(it) },
                    style = MaterialTheme.typography.headlineLarge, maxLines = 1)
                Text("months : days : hours : minutes : seconds", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun CountdownScreen(
    anniversary: LocalDate?,
    partnerName: String,
    partnerBirthday: LocalDate?,
    myBirthday: LocalDate?,
    onBack: () -> Unit,
    onAnniversary: (LocalDate) -> Unit,
) {
    var time by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); time = LocalDateTime.now() } }
    val today = time.toLocalDate()
    Page {
        BackLink(onBack)
        if (anniversary != null) {
            Countdown("Monthsary · day ${anniversary.dayOfMonth} monthly", nextMonthly(anniversary, today), time)
            // the day itself only counts after the first year
            Countdown("Anniversary · ${shortDay.format(anniversary)}",
                nextYearly(anniversary, maxOf(today, anniversary.plusDays(1))), time)
        }
        if (partnerBirthday != null) Countdown("$partnerName's birthday · ${shortDay.format(partnerBirthday)}",
            nextYearly(partnerBirthday, today), time)
        else Text("$partnerName hasn't added a birthday yet.")
        if (myBirthday != null) Countdown("Your birthday · ${shortDay.format(myBirthday)}",
            nextYearly(myBirthday, today), time)
        DateRow("Anniversary and monthsary date", anniversary, onAnniversary)
    }
}

// ---------- Chat ----------

/** How a message reads in a quote. */
private fun summary(item: Item) = when (item.type) {
    "heart" -> "❤️"
    "song" -> "🎵 Song"
    else -> item.text
}

@Composable
fun ChatScreen(
    messages: List<Item>,
    me: String,
    partnerName: String,
    onBack: () -> Unit,
    onCall: () -> Unit,
    onSend: (text: String, replyTo: String) -> Unit,
    onHeart: () -> Unit,
    onPlay: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var replying by remember { mutableStateOf<Item?>(null) }
    val chat = messages.sortedByDescending { it.at }
    val list = rememberLazyListState()
    // a new message scrolls into view
    LaunchedEffect(chat.firstOrNull()?.id) { if (chat.isNotEmpty()) list.animateScrollToItem(0) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BackLink(onBack)
            Text(partnerName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
            MainButton("Call", onClick = onCall)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(chat, key = { it.id }) { item ->
                val mine = item.from == me
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    Column(Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (mine) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLowest)
                        .clickable { replying = item }
                        .padding(horizontal = 14.dp, vertical = 10.dp)) {
                        if (item.replyTo.isNotEmpty()) Text("↪ ${item.replyTo}", maxLines = 2,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when (item.type) {
                            "heart" -> Text("❤️", style = MaterialTheme.typography.displaySmall)
                            "call" -> Text("📞 ${item.text}")
                            "song" -> {
                                Text("🎵 ${item.text}")
                                val video = youtubeId(item.text)
                                val link = linkIn(item.text)
                                if (video != null) TextButton(onClick = { onPlay(video) }) { Text("Listen together") }
                                else if (link != null) TextButton(onClick = { onOpen(link) }) { Text("Open link") }
                            }
                            else -> Text(item.text)
                        }
                    }
                    Text(timeOf(item.at), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (chat.isEmpty()) Text("Say hello. Tap a message to reply to it.")
        replying?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Replying to: ${summary(it)}", Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { replying = null }) { Text("Cancel") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onHeart) { Text("❤️") }
            OutlinedTextField(text, { text = it.take(500) }, Modifier.weight(1f), shape = RoundedCornerShape(22.dp),
                placeholder = { Text("Message") }, maxLines = 4)
            MainButton("Send", enabled = text.isNotBlank()) {
                onSend(text.trim(), replying?.let(::summary)?.take(120) ?: "")
                text = ""
                replying = null
            }
        }
    }
}
