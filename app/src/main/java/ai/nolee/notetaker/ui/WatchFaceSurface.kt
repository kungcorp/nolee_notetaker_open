package ai.nolee.notetaker.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import ai.nolee.notetaker.ui.scribble.ScribbleFace
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * The Scribble face intentionally ticks at 1 Hz. It has no continuously running
 * renderer; the only frame-rate animation is the brief palette cross-fade or the hold-to-talk
 * perimeter pulse.
 */
@Composable
fun WatchFaceSurface(
    theme: FaceTheme,
    inverted: Boolean,
    statusText: String?,
    talkActive: Boolean,
    modifier: Modifier = Modifier,
) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay((1_000L - System.currentTimeMillis() % 1_000L).coerceAtLeast(16L))
            nowMillis = System.currentTimeMillis()
        }
    }
    val battery = rememberBatterySnapshot()

    Box(modifier) {
        ScribbleFace(
            nowMillis = nowMillis,
            batteryPercent = battery.percent,
            power = battery.power,
            steps = null,
            landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
            screenLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
            flipDir = -1f,
            theme = theme,
            inverted = inverted,
            statusText = statusText,
            captureTouches = false,
            onHoldExit = {},
            modifier = Modifier.fillMaxSize(),
        )
        TalkSafeZoneGlow(
            active = talkActive,
            color = theme.listeningGlow(inverted),
        )
    }
}

enum class BatteryPower { BATTERY, CHARGING, FULL, PLUGGED }

internal data class BatterySnapshot(val percent: Int, val power: BatteryPower)

@Composable
internal fun rememberBatterySnapshot(): BatterySnapshot {
    val context = androidx.compose.ui.platform.LocalContext.current
    var percent by remember { mutableIntStateOf(0) }
    var power by remember { mutableStateOf(BatteryPower.BATTERY) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ignored: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
                val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) percent = (100f * level / scale).toInt().coerceIn(0, 100)
                val plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
                power = if (!plugged) BatteryPower.BATTERY else when (intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)) {
                    android.os.BatteryManager.BATTERY_STATUS_CHARGING -> BatteryPower.CHARGING
                    android.os.BatteryManager.BATTERY_STATUS_FULL -> BatteryPower.FULL
                    else -> BatteryPower.PLUGGED
                }
            }
        }
        @Suppress("DEPRECATION")
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.let { receiver.onReceive(context, it) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return BatterySnapshot(percent, power)
}

/** Same rounded display-safe-zone pulse used by the Robot's Gemini listening indicator. */
@Composable
private fun TalkSafeZoneGlow(active: Boolean, color: Color) {
    if (!active) return
    val transition = rememberInfiniteTransition(label = "talkSafeZonePulse")
    val pulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "talkSafeZoneAlpha",
    )
    Canvas(Modifier.fillMaxSize()) {
        val minSide = min(size.width, size.height)
        val inset = minSide * 0.14f * (1f - 1.25f)
        val rect = RectF(inset, inset, size.width - inset, size.height - inset)
        val radius = minSide * 0.145f * 2f

        fun glow(strokeWidth: Float, blurRadius: Float, alpha: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                this.strokeWidth = strokeWidth
                this.color = color.copy(alpha = (pulse * alpha).coerceIn(0f, 1f)).toArgb()
                maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            drawIntoCanvas { it.nativeCanvas.drawRoundRect(rect, radius, radius, paint) }
        }

        glow(minSide * 0.22f, minSide * 0.095f, 0.40f)
        glow(minSide * 0.13f, minSide * 0.042f, 0.52f)
        glow(minSide * 0.035f, minSide * 0.012f, 0.35f)
    }
}
