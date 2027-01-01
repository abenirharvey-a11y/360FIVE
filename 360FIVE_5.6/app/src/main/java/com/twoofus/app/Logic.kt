package com.twoofus.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.*

// Plain Kotlin with no Android or Firebase, so it can be tested on its own.

/** The next yearly return of a date (birthday, anniversary), today included. 29 Feb falls on 28 Feb in short years. */
fun nextYearly(date: LocalDate, today: LocalDate): LocalDate {
    val thisYear = date.withYear(today.year)
    return if (thisYear.isBefore(today)) date.withYear(today.year + 1) else thisYear
}

/** The next monthly return of a date, today included. Short months use their last day. */
fun nextMonthly(date: LocalDate, today: LocalDate): LocalDate {
    fun inMonth(m: YearMonth) = m.atDay(minOf(date.dayOfMonth, m.lengthOfMonth()))
    // the first monthsary is one month after the start
    var month = maxOf(YearMonth.from(today), YearMonth.from(date).plusMonths(1))
    if (inMonth(month).isBefore(today)) month = month.plusMonths(1)
    return inMonth(month)
}

fun daysUntil(target: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(today, target)

fun parseDate(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Days in a row that are in "days", ending today, or yesterday if today isn't done yet. */
fun streak(days: Set<LocalDate>, today: LocalDate): Int {
    var day = if (today in days) today else today.minusDays(1)
    var count = 0
    while (day in days) {
        count++
        day = day.minusDays(1)
    }
    return count
}

fun longestStreak(days: Set<LocalDate>): Int =
    days.filter { it.minusDays(1) !in days }.maxOfOrNull { first ->
        generateSequence(first) { it.plusDays(1) }.takeWhile { it in days }.count()
    } ?: 0

/** Daily totals for a chart: one point per day, or one per month for long ranges. */
fun series(daily: Map<String, Long>, days: Int, today: LocalDate): List<Pair<String, Long>> =
    if (days <= 31) (days - 1 downTo 0).map { back ->
        val date = today.minusDays(back.toLong())
        "${date.dayOfMonth}/${date.monthValue}" to (daily[date.toString()] ?: 0L)
    } else (11 downTo 0).map { back ->
        val month = YearMonth.from(today).minusMonths(back.toLong())
        month.month.name.take(3) to daily.filterKeys { it.startsWith(month.toString()) }.values.sum()
    }

fun metres(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLng = Math.toRadians(lng2 - lng1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
    return 2 * 6_371_000 * asin(sqrt(a))
}

/** One recorded position. "start" marks the first point after sharing was switched on. */
data class TrailPoint(val at: Long, val lat: Double, val lng: Double, val start: Boolean = false, val place: String = "")

/** A part of the day: either staying somewhere or travelling between places. */
sealed class Segment {
    abstract val from: Long
    abstract val until: Long
}

data class Stay(
    override val from: Long, override val until: Long,
    val lat: Double, val lng: Double, val place: String, val ongoing: Boolean,
) : Segment()

data class Trip(
    override val from: Long, override val until: Long,
    val points: List<TrailPoint>, val metres: Double,
) : Segment()

/**
 * Turns the recorded points into stays and trips, newest first. A point is only recorded after
 * moving, so a long wait before the next one means a stay. A wait that ends in a "start" point
 * was sharing being off, which says nothing. "live" means sharing is on now.
 */
fun timeline(points: List<TrailPoint>, now: Long, live: Boolean, minStay: Long = 10 * 60_000L): List<Segment> {
    val out = mutableListOf<Segment>()
    val path = mutableListOf<TrailPoint>()
    var leftAt: Long? = null

    fun endTrip() {
        val length = path.zipWithNext().sumOf { (a, b) -> metres(a.lat, a.lng, b.lat, b.lng) }
        // shorter than this is the position wandering, not a trip
        if (path.size >= 2 && length >= 150) out.add(Trip(leftAt ?: path.first().at, path.last().at, path.toList(), length))
    }

    points.forEachIndexed { i, point ->
        if (point.start && path.isNotEmpty()) {
            endTrip()
            path.clear()
            leftAt = null
        }
        path.add(point)
        val next = points.getOrNull(i + 1)
        val until = when {
            next == null -> if (live) now else null
            next.start -> null
            else -> next.at
        }
        if (until != null && until - point.at >= minStay) {
            endTrip()
            val before = out.lastOrNull()
            if (before is Stay && metres(before.lat, before.lng, point.lat, point.lng) < 150) {
                out[out.lastIndex] = before.copy(until = until, ongoing = next == null)
            } else out.add(Stay(point.at, until, point.lat, point.lng, point.place, next == null))
            path.clear()
            path.add(point)
            leftAt = next?.at
        }
    }
    endTrip()
    return out.reversed()
}

fun distanceText(metres: Double): String =
    if (metres < 1000) "${metres.toInt()} m" else "${(metres / 100).roundToInt() / 10.0} km"

/** A guess from speed alone, for phones where activity detection isn't allowed. */
fun motionFromSpeed(metresPerSecond: Float): String = when {
    metresPerSecond >= 7f -> "driving"
    metresPerSecond >= 2.3f -> "running"
    metresPerSecond >= 0.6f -> "walking"
    else -> "still"
}

fun motionLabel(motion: String?): String? = when (motion) {
    "walking" -> "🚶 Walking"
    "running" -> "🏃 Running"
    "driving" -> "🚗 Driving"
    "cycling" -> "🚲 Cycling"
    else -> null
}

/** Something one of us sent: a message, heart or song. */
data class Item(
    val id: String,
    val from: String,
    val type: String,
    val text: String = "",
    val at: Long = 0,
    val seenBy: List<String> = emptyList(),
    val replyTo: String = "",
    val file: String = "",
    val parts: Int = 0,
    val name: String = "",
    val mime: String = "",
) {
    companion object {
        fun of(id: String, data: Map<String, Any>) = Item(
            id = id,
            from = data["from"] as? String ?: "",
            type = data["type"] as? String ?: "msg",
            text = data["text"] as? String ?: "",
            at = data["at"] as? Long ?: 0L,
            seenBy = (data["seenBy"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
            replyTo = data["replyTo"] as? String ?: "",
            file = data["file"] as? String ?: "",
            parts = (data["parts"] as? Long)?.toInt() ?: 0,
            name = data["name"] as? String ?: "",
            mime = data["mime"] as? String ?: "",
        )
    }
}

/** Days in a row each app has been used. "daily" is date to the seconds spent in each app. */
fun appStreaks(daily: Map<String, Map<String, Long>>, today: LocalDate): Map<String, Int> =
    daily.values.flatMap { it.keys }.toSet().associateWith { app ->
        streak(daily.filterValues { app in it }.keys.mapNotNull(::parseDate).toSet(), today)
    }

/** Months, days, hours, minutes and seconds left until the start of "target". */
fun timeLeft(now: LocalDateTime, target: LocalDate): List<Long> {
    val end = target.atStartOfDay()
    if (!now.isBefore(end)) return List(5) { 0L }
    val months = ChronoUnit.MONTHS.between(now, end)
    var from = now.plusMonths(months)
    val days = ChronoUnit.DAYS.between(from, end)
    from = from.plusDays(days)
    val seconds = ChronoUnit.SECONDS.between(from, end)
    return listOf(months, days, seconds / 3600, seconds % 3600 / 60, seconds % 60)
}

/** The link inside a shared song, if there is one. */
fun linkIn(text: String): String? = Regex("https?://\\S+").find(text)?.value

/** The video id in a YouTube or YouTube Music link, or null if it isn't one. */
fun youtubeId(text: String): String? = Regex(
    "(?:youtu\\.be/|youtube\\.com/(?:watch\\?(?:[^\\s#]*&)?v=|shorts/|embed/|live/))([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"
).find(text)?.groupValues?.get(1)

/** Where the shared song should be now, in seconds. */
fun songPosition(position: Double, at: Long, playing: Boolean, now: Long): Double =
    if (playing) position + maxOf(0L, now - at) / 1000.0 else position

fun callLength(seconds: Long): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/** Is this person's phone still reporting? A sleeping phone checks in far less often. */
fun isLive(data: Map<String, Any>, now: Long): Boolean {
    val updated = data["updated"] as? Long ?: 0L
    val minutes = if (data["app"] == null) 35 else 3
    return data["sharing"] == true && now - updated <= minutes * 60_000L
}
