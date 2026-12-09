package com.nova.ai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nova.ai.storage.ScanProgress
import com.nova.ai.ui.theme.LocalDarkTheme
import com.nova.ai.ui.theme.NovaColors
import com.nova.ai.ui.theme.t

@Composable
fun NovaBackground(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(if (LocalDarkTheme.current) NovaColors.backgroundBrush else NovaColors.lightBackgroundBrush)) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaScreen(
    title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    NovaBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("חזרה", "Back")) } },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            },
        ) { pad ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, accent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val dark = LocalDarkTheme.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().clip(shape)
            .background(if (dark) NovaColors.GlassFill else Color.White.copy(alpha = 0.85f))
            .border(BorderStroke(1.dp, if (accent) Brush.linearGradient(listOf(NovaColors.Electric, NovaColors.Purple)) else Brush.linearGradient(listOf(NovaColors.GlassStroke, NovaColors.GlassStroke.copy(alpha = 0.1f)))), shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@Composable
fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))

@Composable
fun Body(text: String, color: Color = MaterialTheme.colorScheme.onSurface, maxLines: Int = Int.MAX_VALUE) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Muted(text: String, maxLines: Int = Int.MAX_VALUE) = Body(text, MaterialTheme.colorScheme.onSurfaceVariant, maxLines)

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = NovaColors.Cyan) {
    GlassCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, tint = color, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Muted(label, 1)
        }
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    Button(onClick, modifier.height(50.dp), enabled = enabled, contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, disabledContainerColor = Color.Gray.copy(alpha = 0.3f)), shape = RoundedCornerShape(16.dp)) {
        Box(Modifier.fillMaxSize().background(if (enabled) NovaColors.accentBrush else Brush.linearGradient(listOf(Color.Gray, Color.DarkGray))).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Icon(it, null, tint = Color.White); Spacer(Modifier.width(8.dp)) }
                Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    OutlinedButton(onClick, modifier, enabled = enabled, shape = RoundedCornerShape(14.dp)) { Text(text) }

@Composable
fun ToggleRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Body(title)
            subtitle?.let { Muted(it) }
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
fun ProgressBlock(p: ScanProgress) {
    if (!p.running) return
    GlassCard {
        Body(p.phase.ifBlank { t("עובד…", "Working…") })
        if (p.total > 0) LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        if (p.total > 0) Muted("${p.done} / ${p.total}")
    }
}

/** Visible explanation for features restricted by Android or missing credentials. */
@Composable
fun LimitationNote(text: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NovaColors.Warning.copy(alpha = 0.12f)).padding(12.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Info, null, tint = NovaColors.Warning, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Body(text)
    }
}

@Composable
fun EmptyState(text: String) = GlassCard { Muted(text) }

@Composable
fun Pill(text: String, color: Color = NovaColors.Electric) {
    Text(text, Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = color, style = MaterialTheme.typography.labelLarge)
}

@Composable fun VSpace(h: Int = 8) = Spacer(Modifier.height(h.dp))
