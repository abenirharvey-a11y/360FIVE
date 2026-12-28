package com.twoofus.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import java.time.LocalDate

// Sample data only. Nothing here reads the phone or talks to Firebase.

private val sam: Map<String, Any>
    get() = mapOf("name" to "Sam", "sharing" to true, "app" to "YouTube",
        "since" to System.currentTimeMillis() - 12 * 60_000, "updated" to System.currentTimeMillis(),
        "battery" to 15L, "emoji" to "📚", "status" to "Studying, miss you", "motion" to "walking",
        "lat" to 1.3521, "lng" to 103.8198)

@Preview(name = "Home", heightDp = 900)
@Composable
private fun HomePreview() = AppTheme {
    HomeScreen(mapOf("sharing" to true), sam, mapOf("YouTube" to 5), "Sam", 0, {}, {}, {}, {}, { _, _ -> },
        {}, {}, {}, {}, {}, {}, {})
}

@Preview(name = "Stats", heightDp = 900)
@Composable
private fun StatsPreview() = AppTheme {
    StatsScreen("Sam", true, {}, 1, {}, false,
        listOf("Roblox" to 3300L, "Instagram" to 1980L, "ChatGPT" to 900L, "Messenger" to 840L, "Quickstep" to 780L),
        emptyMap(), mapOf("Roblox" to 5, "Instagram" to 12), "Pie", emptyList())
}

@Preview(name = "Location", heightDp = 800)
@Composable
private fun LocationPreview() = AppTheme {
    LocationScreen(emptyMap(), sam, 1, {}, listOf("Home", "Work"), true, {}, {}, {})
}

@Preview(name = "More", heightDp = 1100)
@Composable
private fun MorePreview() = AppTheme {
    MoreScreen(null, "Sam", LocalDate.of(2026, 2, 14), "Pie", false, { true }, { _, _ -> }, {}, {}, {}, {}, {},
        {}, {}, {})
}

@Preview(name = "Countdown", heightDp = 900)
@Composable
private fun CountdownPreview() = AppTheme {
    CountdownScreen(LocalDate.of(2026, 2, 14), "Sam", LocalDate.of(2000, 3, 3), null, {}, {})
}
