package ai.nolee.notetaker.ui.scribble

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal const val WakeShakeMs = 1000f
internal const val WakeDoubleMs = 1600L
internal const val WakeMorphMs = 1950f
internal const val WakeTickGlowStartMs = 520f
internal const val WakeTickGlowMorphMs = 700f
internal const val WakeCollapseMs = 900f
internal const val WakeSplitStartMs = 1740f
internal const val WakeSplitMs = 1520f
internal const val WakeSettleMs = 520f
internal val WakeTotalMs = WakeSplitStartMs + WakeSplitMs + WakeSettleMs

internal const val WakePx = 1.25f

internal enum class WakePhase { Idle, Shake, Morph }

internal data class ClockAngles(val h: Float, val m: Float, val s: Float)

internal data class EyeLayout(
    val leftX: Float,
    val rightX: Float,
    val y: Float,
    val radius: Float,
)

internal data class ShakeXform(
    val x: Float,
    val y: Float,
    val rot: Float,
    val squash: Float,
    val itemT: Float,
    val decay: Float,
)

internal data class HatchXform(
    val x: Float,
    val y: Float,
    val rot: Float,
    val pulse: Float,
)

internal data class ItemMotion(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val rot: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val opacity: Float = 1f,
    val blur: Float = 0f,
    val shadow: Float = 0f,
)

internal data class TickMorph(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val sw: Float,
    val opacity: Float,
    val blur: Float,
)

internal data class GooBall(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
    val opacity: Float,
)

internal data class GooState(
    val opacity: Float,
    val blur: Float,
    val halo: Float,
    val filterOn: Boolean,
    val left: GooBall,
    val right: GooBall,
    val mid: GooBall,
)

internal data class CollapseState(
    val amount: Float,
    val hourAng: Float,
    val minuteAng: Float,
    val hourSx: Float,
    val hourSy: Float,
    val minuteSx: Float,
    val minuteSy: Float,
    val hourOp: Float,
    val minuteOp: Float,
    val hubOp: Float,
    val hubScale: Float,
    val handBlur: Float,
)

internal data class PoseAmp(
    val rot: Float,
    val dx: Float,
    val dy: Float,
    val freq: Float,
    val phase: Float,
)

internal data class Faller(
    val name: String,
    val start: Float,
    val end: Float,
    val dx: Float,
    val spin: Float,
    val hang: Float,
    val flutter: Float,
    val wob: Float,
    val hand: Boolean = false,
)

internal val WakeFallers = listOf(
    Faller("second", 0.00f, 0.28f, 0f, 12f, 0.08f, 10f, 0.8f, true),
    Faller("digit6", 0.12f, 0.38f, 5f, 38f, 0.06f, 12f, 3.5f),
    Faller("steps", 0.16f, 0.42f, 10f, 34f, 0.10f, 11f, 2.2f),
    Faller("search", 0.22f, 0.50f, 14f, 48f, 0.12f, 16f, 3.0f),
    Faller("battery", 0.26f, 0.54f, 12f, 40f, 0.11f, 13f, 2.4f),
    Faller("pigeon", 0.30f, 0.58f, 8f, -36f, 0.10f, 15f, 3.2f),
    Faller("date", 0.34f, 0.62f, -6f, -26f, 0.09f, 12f, 2.8f),
    Faller("xo", 0.40f, 0.68f, 7f, 54f, 0.11f, 14f, 2.6f),
    Faller("week", 0.44f, 0.70f, -4f, 20f, 0.10f, 11f, 2.4f),
    Faller("digit9", 0.48f, 0.78f, -12f, -40f, 0.08f, 13f, 3.8f),
    Faller("alarm", 0.52f, 0.80f, 11f, -44f, 0.12f, 15f, 2.8f),
    Faller("weather", 0.56f, 0.84f, 9f, 30f, 0.10f, 12f, 2.2f),
    Faller("torch", 0.60f, 0.88f, 6f, 58f, 0.09f, 18f, 3.4f),
)

internal val WakePoseAmp = mapOf(
    "nolee" to PoseAmp(9f, 5f, 6f, 9.2f, 0.2f),
    "search" to PoseAmp(14f, 6f, 7f, 10.1f, 1.1f),
    "steps" to PoseAmp(11f, 5f, 6f, 9.8f, 0.6f),
    "pigeon" to PoseAmp(13f, 6f, 7f, 10.4f, 1.7f),
    "battery" to PoseAmp(12f, 6f, 6f, 11.0f, 2.4f),
    "xo" to PoseAmp(14f, 6f, 7f, 10.6f, 0.9f),
    "alarm" to PoseAmp(13f, 6f, 7f, 9.5f, 2.1f),
    "weather" to PoseAmp(12f, 5f, 6f, 10.8f, 1.4f),
    "torch" to PoseAmp(16f, 7f, 8f, 11.4f, 2.8f),
    "date" to PoseAmp(8f, 4f, 5f, 9.6f, 0.4f),
    "week" to PoseAmp(9f, 4f, 5f, 8.9f, 1.9f),
    "digit1" to PoseAmp(22f, 12f, 14f, 8.2f, 0.15f),
    "digit2" to PoseAmp(28f, 14f, 16f, 9.7f, 2.85f),
    "digit9" to PoseAmp(24f, 13f, 15f, 8.6f, 1.9f),
    "digit6" to PoseAmp(26f, 12f, 17f, 7.9f, 3.4f),
)

internal fun wakeClamp(t: Float) = t.coerceIn(0f, 1f)

internal fun wakeLerp(a: Float, b: Float, t: Float) = a + (b - a) * t

internal fun wakeSineInOut(t: Float): Float {
    val x = wakeClamp(t)
    return 0.5f - 0.5f * cos(PI.toFloat() * x)
}

internal fun wakeAcross(t: Float, a: Float, b: Float): Float {
    if (b == a) return if (t >= b) 1f else 0f
    return wakeClamp((t - a) / (b - a))
}

internal fun wakeLerpAngle(from: Float, to: Float, t: Float): Float {
    val d = ((to - from + 540f) % 360f) - 180f
    return from + d * t
}

internal fun awakeEyes(cx: Float, cy: Float): EyeLayout {
    val sizeScale = 1f
    val configured = 0.9f * sizeScale
    val eyeWidth = 65f * WakePx * configured
    val eyeHeight = 117f * WakePx * configured
    val eyeGap = 188.5f * WakePx * 0.825f * 0.9f
    return EyeLayout(
        leftX = cx - eyeGap / 2f - eyeWidth / 2f,
        rightX = cx + eyeGap / 2f + eyeWidth / 2f,
        y = cy + 1f * WakePx,
        radius = max(eyeWidth, eyeHeight) * 0.875f * 0.95f / 2f,
    )
}

internal fun glueSep(tRaw: Float): Float {
    val t = wakeClamp(tRaw)
    if (t < 0.08f) return 0.04f * wakeSineInOut(t / 0.08f)
    if (t < 0.48f) {
        val u = (t - 0.08f) / 0.40f
        return wakeLerp(0.04f, 0.46f, wakeSineInOut(u))
    }
    if (t < 0.76f) {
        val u = (t - 0.48f) / 0.28f
        return wakeLerp(0.46f, 0.515f, wakeSineInOut(u))
    }
    if (t < 0.90f) {
        val u = (t - 0.76f) / 0.14f
        val e = u * u * (3f - 2f * u)
        return wakeLerp(0.515f, 1.08f, e * e)
    }
    return wakeLerp(1.08f, 1f, wakeSineInOut((t - 0.90f) / 0.10f))
}

internal fun glowPulse(elapsed: Float): Float {
    val appear = wakeSineInOut(
        wakeAcross(elapsed, WakeTickGlowStartMs + 140f, WakeTickGlowStartMs + WakeTickGlowMorphMs + 40f),
    )
    if (appear <= 0f) return 0f
    val after = elapsed - (WakeTickGlowStartMs + WakeTickGlowMorphMs)
    val pulse = when {
        after < 0f -> wakeLerp(0.32f, 0.55f, appear)
        after < 280f -> 0.42f + 0.58f * sin((PI.toFloat() * after) / 280f)
        after < 340f -> 0.40f
        after < 640f -> 0.40f + 0.55f * sin((PI.toFloat() * (after - 340f)) / 300f)
        else -> {
            val cycle = ((after - 640f) % 1600f) / 1600f
            val u = if (cycle < 0.5f) wakeSineInOut(cycle * 2f) else wakeSineInOut((1f - cycle) * 2f)
            wakeLerp(0.55f, 0.95f, u)
        }
    }
    return appear * pulse * 0.70f
}

internal fun sampleShake(elapsed: Float, cx: Float, cy: Float): ShakeXform {
    val t = wakeClamp(elapsed / WakeShakeMs)
    if (t <= 0f || t >= 1f) {
        return ShakeXform(0f, 0f, 0f, 1f, t, 0f)
    }
    val decay = (1f - t).toDouble().let { Math.pow(it, 2.05) }.toFloat()
    val bounce = sin(t * PI.toFloat() * 7.4f)
    val sway = sin(t * PI.toFloat() * 10.2f + 0.7f)
    val jx = sin(t * 118.4f) * 2.6f * decay
    val jy = cos(t * 97.8f) * 2.4f * decay
    return ShakeXform(
        x = sway * 9.5f * decay + jx,
        y = bounce * 16.5f * decay + jy,
        rot = sway * 4.2f * decay + jx * 0.25f,
        squash = 1f + bounce * 0.02f * decay,
        itemT = t,
        decay = decay,
    )
}

internal fun sampleWobble(name: String, t: Float, decay: Float): ItemMotion {
    if (t <= 0f || t >= 1f) return ItemMotion()
    val amp = WakePoseAmp[name] ?: return ItemMotion()
    val itemDecay = if (name.startsWith("digit")) {
        (1f - t).toDouble().let { Math.pow(it, 1.15) }.toFloat()
    } else {
        decay
    }
    val w = sin(t * PI.toFloat() * amp.freq + amp.phase) * amp.rot * itemDecay
    val lean = sin(amp.phase * 2.1f) * amp.rot * 0.22f * itemDecay
    val dx = sin(t * PI.toFloat() * (amp.freq + 2.6f) + amp.phase * 1.6f) * amp.dx * itemDecay
    val dy = cos(t * PI.toFloat() * (amp.freq + 1.4f) + amp.phase) * amp.dy * itemDecay
    return ItemMotion(dx = dx, dy = dy, rot = w + lean)
}

internal fun sampleFall(faller: Faller, morph: Float, clock: ClockAngles): ItemMotion {
    val t = wakeAcross(morph, faller.start, faller.end)
    if (t <= 0f) return ItemMotion()
    val hang = faller.hang
    val u = if (t <= hang) 0f else (t - hang) / (1f - hang)
    val g = u * u
    val lift = if (u > 0f && u < 0.2f) -10f * sin((u / 0.2f) * PI.toFloat()) else 0f
    var y = lift + 18f * u + 510f * g
    var x = faller.dx * g
    val tip = if (t < hang) t / hang else 1f
    var r = faller.spin * (if (t < hang) 0.16f * tip else 0.16f + 0.84f * g * (0.45f + 0.55f * u))
    val wob = sin(u * faller.flutter + faller.spin * 0.1f) * faller.wob * (1f - g)
    x += wob * 0.45f
    r += wob
    val sc = if (faller.hand) 1f else 1f - 0.11f * g
    val stretch = if (faller.hand) 1f else 1f + 0.07f * g
    val opacity = if (t > 0.86f) wakeClamp(1f - (t - 0.86f) / 0.14f) else 1f
    val blur = if (faller.hand) {
        minOf(1.4f, 1.8f * u)
    } else if (u <= 0f) {
        0f
    } else {
        minOf(2.6f, 0.25f + 2.4f * u)
    }
    val shadow = if (faller.hand) 0f else 8f + 18f * u
    return ItemMotion(x, y, r, sc, stretch, opacity, blur, shadow)
}

internal fun sampleHatch(elapsed: Float): HatchXform {
    if (elapsed <= 0f) return HatchXform(0f, 0f, 0f, 1f)
    val merge = wakeSineInOut(wakeClamp(elapsed / WakeCollapseMs))
    val amp = when {
        elapsed < WakeCollapseMs -> 0.28f + 0.32f * merge
        elapsed < WakeSplitStartMs + WakeSplitMs * 0.82f -> {
            if (elapsed < WakeSplitStartMs) 0.48f else 0.36f
        }
        else -> {
            val done = wakeClamp(
                (elapsed - (WakeSplitStartMs + WakeSplitMs * 0.82f)) /
                    (WakeSplitMs * 0.18f + WakeSettleMs),
            )
            wakeLerp(0.36f, 0f, wakeSineInOut(done))
        }
    }
    val jx = (sin(elapsed * 0.073f) * 1.5f + sin(elapsed * 0.141f) * 0.7f + sin(elapsed * 0.29f) * 0.4f) * amp
    val jy = (cos(elapsed * 0.086f) * 1.3f + sin(elapsed * 0.157f) * 0.6f + cos(elapsed * 0.33f) * 0.35f) * amp
    val jr = (sin(elapsed * 0.061f) * 1.1f + cos(elapsed * 0.119f) * 0.5f + sin(elapsed * 0.27f) * 0.3f) * amp
    val pulse = 1f + sin(elapsed * 0.049f) * 0.018f * amp
    return HatchXform(jx, jy, jr, pulse)
}

internal fun sampleCollapse(elapsed: Float, clock: ClockAngles): CollapseState {
    val collapse = wakeSineInOut(wakeAcross(elapsed, 40f, WakeCollapseMs))
    if (collapse <= 0f) {
        return CollapseState(
            0f, clock.h, clock.m, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0f,
        )
    }
    val sy = max(1f - collapse, 0.02f)
    return CollapseState(
        amount = collapse,
        hourAng = wakeLerpAngle(clock.h, 0f, collapse),
        minuteAng = wakeLerpAngle(clock.m, 0f, collapse),
        hourSx = wakeLerp(1f, 1.85f, collapse),
        hourSy = sy,
        minuteSx = wakeLerp(1f, 2.5f, collapse),
        minuteSy = sy,
        hourOp = 1f - wakeClamp((collapse - 0.52f) / 0.48f),
        minuteOp = 1f - wakeClamp((collapse - 0.48f) / 0.52f),
        hubOp = 1f - wakeClamp((collapse - 0.3f) / 0.55f),
        hubScale = wakeLerp(1f, 0.4f, collapse),
        handBlur = 0.5f + 11f * collapse * collapse,
    )
}

internal fun sampleGoo(elapsed: Float, cx: Float, cy: Float, eyes: EyeLayout): GooState {
    val grow = wakeSineInOut(wakeAcross(elapsed, 20f, WakeCollapseMs))
    val splitT = wakeAcross(elapsed, WakeSplitStartMs, WakeSplitStartMs + WakeSplitMs)
    val clearT = wakeAcross(
        elapsed,
        WakeSplitStartMs + WakeSplitMs * 0.86f,
        WakeSplitStartMs + WakeSplitMs + WakeSettleMs,
    )
    val hidden = GooBall(cx, cy, 8f, 8f, 0f)
    if (grow <= 0f && elapsed <= 0f) {
        return GooState(0f, 8f, 1.6f, false, hidden, hidden, hidden)
    }
    val peeling = splitT > 0f
    val sep = if (peeling) glueSep(splitT) else 0f
    val r = wakeLerp(8f, eyes.radius, if (elapsed >= WakeCollapseMs) 1f else grow)
    val y = wakeLerp(cy, eyes.y, sep)
    var xL = wakeLerp(cx, eyes.leftX, sep)
    var xR = wakeLerp(cx, eyes.rightX, sep)
    if (!peeling) {
        xL = cx
        xR = cx
    }
    val dist = max(0f, xR - xL)
    val glue = wakeClamp(1f - dist / (r * 2.45f))
    val pull = if (peeling) sin(minOf(splitT, 0.84f) / 0.84f * PI.toFloat()) else 0f
    var rx = r * (1f + 0.10f * glue * pull)
    var ry = r * (1f - 0.07f * glue * pull)
    if (splitT > 0.9f) {
        val settle = wakeClamp((splitT - 0.9f) / 0.1f)
        rx = wakeLerp(rx, r, settle)
        ry = wakeLerp(ry, r, settle)
    }
    val show = if (elapsed >= WakeCollapseMs) {
        1f
    } else {
        max(grow, wakeSineInOut(wakeAcross(elapsed, 0f, WakeCollapseMs * 0.55f)) * 0.85f)
    }
    val (blur, halo) = when {
        elapsed < WakeCollapseMs -> wakeLerp(7f, 16f, grow) to wakeLerp(2.2f, 4.4f, grow)
        !peeling -> 16f to 4.2f
        clearT <= 0f -> (14f + 3.5f * pull) to (3.4f + 0.9f * pull)
        else -> wakeLerp(12f, 0.5f, wakeSineInOut(clearT)) to wakeLerp(3.2f, 0.15f, wakeSineInOut(clearT))
    }
    val filterOn = clearT < 1f
    if (!filterOn) {
        rx = r
        ry = r
    }
    val gap = dist - 2f * r * 0.84f
    val neckRx = max(10f, dist * 0.28f)
    val neckRy = max(10f, r * 0.72f - max(0f, gap) * 0.22f)
    val neckOn = peeling && dist > r * 0.4f && dist < r * 3.5f && splitT < 0.88f
    val midOp = if (neckOn) wakeClamp(0.55f + glue * 0.45f) else 0f
    return GooState(
        opacity = show,
        blur = max(0.8f, blur),
        halo = max(0.15f, halo),
        filterOn = filterOn,
        left = GooBall(xL, y, rx, ry, 1f),
        right = GooBall(xR, y, rx, ry, if (peeling) 1f else 0f),
        mid = GooBall((xL + xR) / 2f, y, neckRx, neckRy, midOp),
    )
}

internal fun sampleTickMorph(
    elapsed: Float,
    pos: Float,
    ang: Float,
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    sw: Float,
    cx: Float,
    cy: Float,
    glowHw: Float,
    glowHh: Float,
    glowRx: Float,
): TickMorph {
    val start = WakeTickGlowStartMs + pos * 220f
    val t = wakeSineInOut(wakeAcross(elapsed, start, start + WakeTickGlowMorphMs * 0.72f))
    val gp = squirclePoint(ang, glowHw, glowHh, glowRx)
    val gx = cx + gp.x
    val gy = cy + gp.y
    return TickMorph(
        x1 = wakeLerp(x1, gx, t),
        y1 = wakeLerp(y1, gy, t),
        x2 = wakeLerp(x2, gx, t),
        y2 = wakeLerp(y2, gy, t),
        sw = sw + 3.8f * t,
        opacity = 1f - wakeSineInOut(wakeAcross(t, 0.28f, 1f)),
        blur = if (t > 0.08f) 1.2f + 5.5f * t else 0f,
    )
}

internal fun fadeWatch(morph: Float, start: Float, end: Float): Float {
    return 1f - wakeSineInOut(wakeAcross(morph, start, end))
}

internal fun combineMotion(wobble: ItemMotion, fall: ItemMotion, falling: Boolean): ItemMotion {
    return if (falling) fall else wobble
}

internal fun clockAt(nowMillis: Long): ClockAngles {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val ms = cal.get(Calendar.MILLISECOND)
    val s = cal.get(Calendar.SECOND) + ms / 1000f
    val m = cal.get(Calendar.MINUTE) + s / 60f
    val h = (cal.get(Calendar.HOUR) % 12) + m / 60f
    return ClockAngles(h * 30f, m * 6f, s * 6f)
}

internal class SoftLayer {
    private var bitmap: Bitmap? = null
    private var canvas: AndroidCanvas? = null
    private var pad: Int = 0

    fun acquire(width: Int, height: Int, padding: Int): AndroidCanvas {
        val bw = (width + padding * 2).coerceAtLeast(1)
        val bh = (height + padding * 2).coerceAtLeast(1)
        val existing = bitmap
        if (existing == null || existing.width != bw || existing.height != bh) {
            existing?.recycle()
            bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also {
                it.setHasAlpha(true)
            }
            canvas = AndroidCanvas(bitmap!!)
        }
        pad = padding
        bitmap!!.eraseColor(0)
        val c = canvas!!
        c.setMatrix(null)
        if (padding != 0) c.translate(padding.toFloat(), padding.toFloat())
        return c
    }

    fun blit(scope: DrawScope, x: Float = 0f, y: Float = 0f) {
        val bmp = bitmap ?: return
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawBitmap(bmp, x - pad, y - pad, null)
        }
    }
}


