package com.kastaem.stock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.NoPhotography
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kastaem.stock.scan.HardwareScanner
import kotlinx.coroutines.launch
import java.text.DecimalFormat

val LocalScanner = staticCompositionLocalOf<HardwareScanner> { error("No scanner") }
val LocalFeedback = staticCompositionLocalOf<Feedback> { error("No feedback") }

private val QTY = DecimalFormat("#,##0.###")
private val MONEY = DecimalFormat("#,##0.00")

fun qty(v: Double): String = QTY.format(v)
fun kes(v: Double): String = "KES " + MONEY.format(v)

/** "12 pieces", "1.25 kg" */
fun amount(v: Double, unit: String): String = when (unit) {
    "piece", "pack", "box", "pair", "dozen" -> "${qty(v)} ${if (v == 1.0) unit else unit + "s"}"
    else -> "${qty(v)} $unit"
}

val Ok = Color(0xFF1B7F3B)
val Bad = Color(0xFFB3261E)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, subtitle: String? = null, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
        },
        navigationIcon = { onBack?.let { IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } } },
        actions = { actions() },
    )
}

/**
 * Where codes come in, on every scanning screen: the scanner's trigger (always, while this
 * shows), the camera (when on), or typed in and Enter. [onCode] gets each one.
 */
@Composable
fun ScanInput(onCode: (String) -> Unit, hint: String = "Scan, or type a code and Enter", modifier: Modifier = Modifier) {
    val scanner = LocalScanner.current
    val camera by scanner.cameraOn.collectAsState()
    val latest by rememberUpdatedState(onCode)
    DisposableEffect(Unit) {
        scanner.listening = true
        onDispose { scanner.listening = false; scanner.typingInField = false }
    }
    LaunchedEffect(Unit) { scanner.scans.collect { latest(it) } }
    // The camera decodes on its own thread: codes come back to the main one
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable { mutableStateOf("") }
    Column(modifier) {
        if (camera) {
            Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                CameraScanner(onCode = { c -> scope.launch { latest(c) } }, modifier = Modifier.fillMaxWidth().height(170.dp))
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                label = { Text(hint) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    val c = typed.trim()
                    if (c.isNotEmpty()) latest(c)
                    typed = ""
                }),
                modifier = Modifier.weight(1f).onFocusChanged { scanner.typingInField = it.isFocused },
            )
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { scanner.setCameraOn(!camera) }) {
                Icon(if (camera) Icons.Default.NoPhotography else Icons.Default.CameraAlt, if (camera) "Camera off" else "Camera on")
            }
        }
    }
}

@Composable
fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

@Composable
fun Banner(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 12.dp, bottom = 4.dp))
}

/** Spacing between list rows */
val Gap = Arrangement.spacedBy(8.dp)
