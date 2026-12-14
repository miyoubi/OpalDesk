package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** Visual live gamepad tester driven by the daemon state snapshot. */
@Composable
internal fun GamepadTestPanel(stateJson: String) {
    val state = runCatching { JSONObject(stateJson) }.getOrNull() ?: return
    val lx = state.optDouble("lx", 0.0).toFloat()
    val ly = state.optDouble("ly", 0.0).toFloat()
    val rx = state.optDouble("rx", 0.0).toFloat()
    val ry = state.optDouble("ry", 0.0).toFloat()
    val lt = state.optBoolean("lt", false)
    val rt = state.optBoolean("rt", false)
    val held = state.optString("held", "").split(',').map { it.trim() }.toSet()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            StickMeter("LEFT STICK", lx, ly)
            StickMeter("RIGHT STICK", rx, ry)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TriggerMeter("L2", lt)
            TriggerMeter("R2", rt)
        }
        OpalText("Buttons", fontSize = 11.sp, color = OpalPalette.TextSecondary)
        GAMEPAD_KEYS.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { key ->
                    val active = held.contains(key)
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (active) Color(0xFFFF9800) else Color(0x22FFFFFF))
                            .border(1.dp, if (active) Color(0xFFFFB74D) else Color(0x44FFFFFF), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        OpalText(
                            text = key.removePrefix("BUTTON_").removePrefix("TRIGGER_").removePrefix("HAT_"),
                            fontSize = 9.sp,
                            color = if (active) Color.Black else Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StickMeter(label: String, x: Float, y: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        OpalText(label, fontSize = 10.sp, color = OpalPalette.TextSecondary)
        Canvas(Modifier.size(84.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f - 4f
            drawCircle(Color(0x22FFFFFF), radius = r, center = c)
            drawCircle(Color(0x66FFFFFF), radius = r, center = c, style = Stroke(1.5f))
            drawLine(Color(0x44FFFFFF), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1f)
            drawLine(Color(0x44FFFFFF), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1f)
            drawCircle(
                Color(0xFF34D399),
                radius = 8f,
                center = Offset(c.x + x * r, c.y + y * r),
            )
        }
        OpalText(
            "${String.format(java.util.Locale.US, "%.2f", x)} / ${String.format(java.util.Locale.US, "%.2f", y)}",
            fontSize = 9.sp,
            color = OpalPalette.TextSecondary,
        )
    }
}

@Composable
private fun TriggerMeter(label: String, active: Boolean) {
    Box(
        modifier = Modifier
            .background(if (active) Color(0xFFFF9800) else Color(0x22FFFFFF), CircleShape)
            .padding(horizontal = 18.dp, vertical = 6.dp),
    ) {
        OpalText(
            "$label ${if (active) "ON" else "OFF"}",
            fontSize = 10.sp,
            color = if (active) Color.Black else Color.White,
        )
    }
}
