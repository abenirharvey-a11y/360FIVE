package com.twoofus.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

val Rose = Color(0xFFA3284F)
val Blush = Color(0xFFF2A3B8)
val Sky = Color(0xFFC9D8F5)
val Green = Color(0xFF22C55E)
val Red = Color(0xFFC62828)
val Gray = Color(0xFF9CA3AF)
val Ink = Color(0xFF3D1F29)

private val Light = lightColorScheme(
    primary = Rose, onPrimary = Color.White,
    primaryContainer = Color(0xFFFDE8EE), onPrimaryContainer = Ink,
    secondaryContainer = Color(0xFFFBD5E0), onSecondaryContainer = Rose,
    background = Color(0xFFFDEEF2), onBackground = Ink,
    surface = Color(0xFFFDEEF2), onSurface = Ink,
    surfaceVariant = Color(0xFFF7E0E7), onSurfaceVariant = Color(0xFF6B4A56),
    surfaceContainerLowest = Color.White, outline = Color(0xFFD6B1BC),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB1C5), onPrimary = Color(0xFF65002F),
    primaryContainer = Color(0xFF4A2631), onPrimaryContainer = Color(0xFFFFD9E3),
    secondaryContainer = Color(0xFF7F2943), onSecondaryContainer = Color(0xFFFFD9E3),
    background = Color(0xFF181114), onBackground = Color(0xFFF0DEE3),
    surface = Color(0xFF181114), onSurface = Color(0xFFF0DEE3),
    surfaceVariant = Color(0xFF3A2D32), onSurfaceVariant = Color(0xFFD5C2C7),
    surfaceContainerLowest = Color(0xFF261D21), outline = Color(0xFF6E555D),
)

private fun boldType(): Typography {
    val t = Typography()
    fun androidx.compose.ui.text.TextStyle.bold() = copy(fontWeight = FontWeight.Bold)
    return Typography(
        displayLarge = t.displayLarge.bold(), displayMedium = t.displayMedium.bold(),
        displaySmall = t.displaySmall.bold(), headlineLarge = t.headlineLarge.bold(),
        headlineMedium = t.headlineMedium.bold(), headlineSmall = t.headlineSmall.bold(),
        titleLarge = t.titleLarge.bold(), titleMedium = t.titleMedium.bold(), titleSmall = t.titleSmall.bold(),
        bodyLarge = t.bodyLarge.bold(), bodyMedium = t.bodyMedium.bold(), bodySmall = t.bodySmall.bold(),
        labelLarge = t.labelLarge.bold(), labelMedium = t.labelMedium.bold(), labelSmall = t.labelSmall.bold(),
    )
}

@Composable
fun isDark() = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }

/** The frosted look: a see-through fill with a thin edge that is brighter at the top. */
@Composable
fun glassFill(tint: Color? = null): Color {
    val dark = MaterialTheme.colorScheme.background.red < 0.5f
    return tint?.copy(alpha = 0.82f) ?: Color.White.copy(alpha = if (dark) 0.10f else 0.48f)
}

@Composable
fun glassEdge(): BorderStroke {
    val dark = MaterialTheme.colorScheme.background.red < 0.5f
    return BorderStroke(1.dp, Brush.verticalGradient(
        if (dark) listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.10f))
        else listOf(Color.White, Rose.copy(alpha = 0.18f))))
}

@Composable
fun Modifier.glass(shape: Shape, tint: Color? = null): Modifier =
    clip(shape).background(glassFill(tint)).border(glassEdge(), shape)

/** Soft round shapes behind everything, so there is something to see through the glass. */
private fun Modifier.glassBackdrop(dark: Boolean): Modifier = drawBehind {
    val base = if (dark) Color(0xFF331B28) else Color(0xFFF8DDE5)
    val glow = if (dark) Color(0xFF8A5068) else Color(0xFFE294AD)
    drawRect(base)
    listOf(Offset(0f, 0f) to 0.9f, Offset(size.width, size.height * 0.4f) to 0.8f,
        Offset(size.width * 0.15f, size.height * 0.85f) to 0.9f).forEach { (at, reach) ->
        val radius = size.width * reach
        drawCircle(Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), at, radius), radius, at)
    }
}

@Composable
fun AppTheme(dark: Boolean = isDark(), content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    MaterialTheme(colorScheme = colors, typography = boldType()) {
        Surface(Modifier.fillMaxSize().glassBackdrop(dark), color = Color.Transparent,
            contentColor = colors.onBackground, content = content)
    }
}

/** A scrolling page with the usual margins. */
@Composable
fun Page(bare: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        if (bare) Modifier.fillMaxSize()
        else Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium)

@Composable
fun BackLink(onBack: () -> Unit) {
    Text("Back", Modifier.clickable(onClick = onBack).padding(vertical = 8.dp),
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun Panel(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth().then(modifier),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = glassFill(tint),
            contentColor = MaterialTheme.colorScheme.onSurface),
        border = glassEdge(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** A large glass pill; the filled one is tinted rose. */
@Composable
fun Tile(text: String, modifier: Modifier = Modifier, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(56.dp).glass(RoundedCornerShape(28.dp), if (filled) Rose else null)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) Color.White else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.height(48.dp), enabled = enabled, shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Rose.copy(alpha = 0.85f), contentColor = Color.White),
        border = if (enabled) glassEdge() else null) {
        Text(text, maxLines = 1)
    }
}

@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.height(48.dp), enabled = enabled, shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = glassFill()),
        border = glassEdge()) {
        Text(text, maxLines = 1)
    }
}

/** A text field with its label above it. */
@Composable
fun Labeled(label: String, value: String, onChange: (String) -> Unit, hint: String = "") {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true,
            shape = RoundedCornerShape(14.dp), placeholder = { Text(hint) })
    }
}

@Composable
fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp)
        .glass(RoundedCornerShape(32.dp)).padding(6.dp)) {
        listOf("Home", "Stats", "Location", "More").forEachIndexed { i, name ->
            val on = selected == i
            Text(name, Modifier.weight(1f).clip(RoundedCornerShape(26.dp))
                .background(if (on) Rose.copy(alpha = 0.85f) else Color.Transparent)
                .clickable { onSelect(i) }.padding(vertical = 16.dp),
                textAlign = TextAlign.Center, maxLines = 1,
                color = if (on) Color.White else MaterialTheme.colorScheme.onSurface)
        }
    }
}
