package ai.nolee.notetaker.ui.scribble

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.Calendar
import java.util.Locale
import ai.nolee.notetaker.ui.FaceTheme
import ai.nolee.notetaker.ui.BatteryPower

private val LightPaper = Color(0xFFF6F4EF)
private val DarkInk = Color(0xFF1A1A1A)
private val Red = Color(0xFFE23B3B)
private val Blue = Color(0xFF5A7AA8)

private data class FacePalette(
    val paper: Color,
    val ink: Color,
    val grid: Color,
    val fill: Color,
    val muted: Color,
)

private val LightPalette = FacePalette(
    paper = LightPaper,
    ink = DarkInk,
    grid = Color(0x291A1A1A),
    fill = Color(0xFFF3EFE8),
    muted = Color(0xFF3A3A3A),
)
private val DarkPalette = FacePalette(
    paper = Color.Black,
    ink = LightPaper,
    grid = Color(0x29F6F4EF),
    fill = Color(0xFF2C2C2A),
    muted = Color(0xFFC8C6C0),
)

private const val InvertMs = 520

private const val LensW = 408f
private const val LensH = 502f
private const val LensRadius = 112f
private const val FlipMs = 1_350

private val Months = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)
private val Weekdays = arrayOf(
    "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
)

private data class Pose(val x: Float, val y: Float, val r: Float = 0f)

private data class Layout(
    val w: Float,
    val h: Float,
    val cx: Float,
    val cy: Float,
    val halfW: Float,
    val halfH: Float,
    val corner: Float,
    val num12: Pose,
    val num9: Pose,
    val num6: Pose,
    val steps: Pose,
    val nolee: Pose,
    val search: Pose,
    val pigeon: Pose,
    val battery: Pose,
    val xo: Pose,
    val alarm: Pose,
    val weather: Pose,
    val torch: Pose,
    val date: Pose,
    val week: Pose,
)

private val Portrait = Layout(
    w = 408f, h = 502f, cx = 204f, cy = 251f,
    halfW = 192f, halfH = 239f, corner = 100f,
    num12 = Pose(204f, 90f, 1.2f),
    num9 = Pose(65f, 258f, -7f),
    num6 = Pose(204f, 430f, 2.4f),
    steps = Pose(216f, 172f),
    nolee = Pose(104f, 150f, -18f),
    search = Pose(308f, 84f, -16f),
    pigeon = Pose(96f, 84f, 0f),
    battery = Pose(268f, 124f, 0f),
    xo = Pose(270f, 281f, 0f),
    alarm = Pose(333f, 229f, 0f),
    weather = Pose(325f, 330f, 0f),
    torch = Pose(299f, 408f, -48f),
    date = Pose(72f, 349f, 0f),
    week = Pose(72f, 384f, 0f),
)

private val Landscape = Layout(
    w = 502f, h = 408f, cx = 251f, cy = 204f,
    halfW = 239f, halfH = 192f, corner = 100f,
    num12 = Pose(251f, 78f, 1.2f),
    num9 = Pose(70f, 214f, -7f),
    num6 = Pose(251f, 335f, 2.4f),
    steps = Pose(266f, 140f),
    nolee = Pose(102f, 136f, -14f),
    search = Pose(394f, 82f, -16f),
    pigeon = Pose(111f, 69f, 0f),
    battery = Pose(316f, 111f, 0f),
    xo = Pose(310f, 232f, 0f),
    alarm = Pose(422f, 169f, 0f),
    weather = Pose(404f, 245f, 0f),
    torch = Pose(349f, 326f, -48f),
    date = Pose(74f, 297f, 0f),
    week = Pose(74f, 330f, 0f),
)

internal data class Tick(
    val ang: Float,
    val inner: Float,
    val major: Boolean,
    val twinAng: Float?,
    val pos: Float,
    val twinPos: Float?,
)

@Composable
fun ScribbleFace(
    nowMillis: Long,
    batteryPercent: Int,
    power: BatteryPower,
    steps: Int?,
    landscape: Boolean,
    flipDir: Float,
    theme: FaceTheme,
    inverted: Boolean,
    statusText: String? = null,
    lidEvent: Int = 0,
    lidDouble: Boolean = false,
    screenLandscape: Boolean = false,
    captureTouches: Boolean = true,
    eyeColor: Color = LightPaper,
    onMorphStarted: () -> Unit = {},
    onMorphComplete: () -> Unit = {},
    onHoldExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chinese = ai.nolee.notetaker.LocalLanguage.current == ai.nolee.notetaker.UiLanguage.CHINESE
    val context = LocalContext.current
    val view = LocalView.current
    val caveat = remember {
        Typeface.createFromAsset(context.assets, "fonts/Caveat-SemiBold.ttf")
    }
    val ticks = remember { buildTicks() }
    val invert by animateFloatAsState(
        if (inverted) 1f else 0f,
        tween(InvertMs, easing = EaseInOutCubic),
        label = "invert",
    )
    val paper = lerp(theme.paper,theme.alternate,invert)
    val ink = lerp(theme.ink,theme.alternateInk,invert)
    val palette = if(theme.press) FacePalette(paper,ink,Color.Transparent,lerp(theme.alternate,theme.paper,invert),ink)
        else FacePalette(paper,ink,ink.copy(alpha=0.13f),lerp(paper,ink,0.09f),ink)
    val accent = lerp(theme.accent,theme.alternateInk,invert)
    val detail = lerp(theme.detail,theme.alternateInk,invert)
    var wakePhase by remember { mutableStateOf(WakePhase.Idle) }
    var shakeT0 by remember { mutableLongStateOf(0L) }
    var morphT0 by remember { mutableLongStateOf(0L) }
    var firstTapAt by remember { mutableLongStateOf(0L) }
    var awaitingSecond by remember { mutableStateOf(false) }
    var clockFreeze by remember { mutableStateOf<ClockAngles?>(null) }
    val softLayer = remember { SoftLayer() }
    val wakeActive = wakePhase != WakePhase.Idle
    val colors = if (wakeActive) DarkPalette else palette
    val inkPaint = remember(caveat) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = caveat }
    }
    val stepPaint = remember(caveat) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = caveat }
    }
    inkPaint.color = colors.ink.toArgb()
    stepPaint.color = colors.muted.toArgb()
    val bluePaint = remember(caveat) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = caveat
            color = 0xFF6A849C.toInt()
        }
    }
    val weatherPaint = remember(caveat) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = caveat
            color = 0xFF5A7AA8.toInt()
        }
    }
    val redPaint = remember(caveat) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = caveat
            color = 0xFFE23B3B.toInt()
        }
    }
    bluePaint.color = detail.toArgb()
    weatherPaint.color = detail.toArgb()
    redPaint.color = accent.toArgb()


    val progress = remember { Animatable(0f) }
    var started by remember { mutableStateOf(false) }
    var downAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(landscape, wakePhase) {
        if (wakePhase == WakePhase.Shake) return@LaunchedEffect
        val target = if (landscape) 1f else 0f
        if (!started) {
            progress.snapTo(target)
            started = true
        } else {
            progress.animateTo(target, tween(FlipMs, easing = LinearEasing))
        }
    }

    LaunchedEffect(downAt) {
        if (downAt == 0L) return@LaunchedEffect
        kotlinx.coroutines.delay(2_000)
        if (downAt != 0L) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    LaunchedEffect(lidEvent) {
        if (lidEvent == 0) return@LaunchedEffect
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val now = SystemClock.uptimeMillis()
        fun startShake() {
            wakePhase = WakePhase.Shake
            shakeT0 = now
            morphT0 = 0L
            clockFreeze = null
        }
        fun startMorph() {
            wakePhase = WakePhase.Morph
            morphT0 = now
            shakeT0 = now
            clockFreeze = clockAt(nowMillis)
            awaitingSecond = false
            onMorphStarted()
        }
        if (wakePhase == WakePhase.Morph) {
            if (now - morphT0 < WakeTotalMs.toLong()) return@LaunchedEffect
            wakePhase = WakePhase.Idle
            shakeT0 = 0L
            morphT0 = 0L
            clockFreeze = null
            awaitingSecond = false
            return@LaunchedEffect
        }
        if (lidDouble) {
            startMorph()
            return@LaunchedEffect
        }
        if (wakePhase == WakePhase.Shake) {
            startMorph()
            return@LaunchedEffect
        }
        if (awaitingSecond && firstTapAt != 0L && now - firstTapAt <= WakeDoubleMs) {
            startMorph()
            return@LaunchedEffect
        }
        startShake()
        awaitingSecond = true
        firstTapAt = now
    }

    LaunchedEffect(wakePhase, shakeT0) {
        if (wakePhase != WakePhase.Shake) return@LaunchedEffect
        kotlinx.coroutines.delay(WakeShakeMs.toLong())
        if (wakePhase == WakePhase.Shake) wakePhase = WakePhase.Idle
    }

    LaunchedEffect(awaitingSecond, firstTapAt) {
        if (!awaitingSecond) return@LaunchedEffect
        kotlinx.coroutines.delay(WakeDoubleMs)
        awaitingSecond = false
    }

    LaunchedEffect(wakePhase, morphT0) {
        if (wakePhase != WakePhase.Morph || morphT0 == 0L) return@LaunchedEffect
        kotlinx.coroutines.delay(WakeTotalMs.toLong())
        if (wakePhase == WakePhase.Morph) onMorphComplete()
    }

    val faceModifier = if (captureTouches) {
        modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var localDown = 0L
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.any { it.pressed }
                        if (pressed && localDown == 0L) {
                            localDown = SystemClock.uptimeMillis()
                            downAt = localDown
                        } else if (!pressed && localDown != 0L) {
                            val held = SystemClock.uptimeMillis() - localDown
                            localDown = 0L
                            downAt = 0L
                            if (held >= 2_000L) onHoldExit()
                        }
                    }
                }
            }
    } else {
        modifier.fillMaxSize()
    }

    Canvas(faceModifier) {
        val p = progress.value
        val e = easeInOutCubic(p)
        val layout = lerpLayout(e)
        val uiR = if (screenLandscape) -90f * (1f - e) * flipDir else 90f * e * flipDir
        val frameW = if (screenLandscape) Landscape.w else LensW
        val frameH = if (screenLandscape) Landscape.h else LensH
        val px = size.width / frameW
        val py = size.height / frameH
        val lensClip = Path().apply {
            addRoundRect(
                RoundRect(Rect(0f, 0f, frameW, frameH), CornerRadius(LensRadius, LensRadius)),
            )
        }
        withTransform({
            scale(px, py, Offset.Zero)
        }) {
            clipPath(lensClip) {
                drawRect(colors.paper, size = Size(frameW, frameH))
                withTransform({
                    translate(frameW / 2f, frameH / 2f)
                    rotate(uiR, Offset.Zero)
                    translate(-layout.w / 2f, -layout.h / 2f)
                }) {
                    drawScribble(
                        layout = layout,
                        u = e,
                        nowMillis = nowMillis,
                        batteryPercent = batteryPercent,
                        power = power,
                        steps = steps,
                        chinese = chinese,
                        statusText = statusText,
                        ticks = ticks,
                        colors = colors,
                        inkPaint = inkPaint,
                        stepPaint = stepPaint,
                        bluePaint = bluePaint,
                        weatherPaint = weatherPaint,
                        redPaint = redPaint,
                        wakePhase = wakePhase,
                        shakeT0 = shakeT0,
                        morphT0 = morphT0,
                        clockFreeze = clockFreeze,
                        soft = softLayer,
                        eyeColor = eyeColor,
                    )
                }
            }
        }
    }
}

private val FallersByName = WakeFallers.associateBy { it.name }

private fun DrawScope.drawScribble(
    layout: Layout,
    u: Float,
    nowMillis: Long,
    batteryPercent: Int,
    power: BatteryPower,
    steps: Int?,
    chinese: Boolean,
    statusText: String?,
    ticks: List<Tick>,
    colors: FacePalette,
    inkPaint: Paint,
    stepPaint: Paint,
    bluePaint: Paint,
    weatherPaint: Paint,
    redPaint: Paint,
    wakePhase: WakePhase,
    shakeT0: Long,
    morphT0: Long,
    clockFreeze: ClockAngles?,
    soft: SoftLayer,
    eyeColor: Color,
) {
    val ink = colors.ink
    val paper = colors.paper
    val fill = colors.fill
    val nowUp = SystemClock.uptimeMillis()
    val shakeElapsed = if (wakePhase == WakePhase.Idle || shakeT0 == 0L) {
        0f
    } else {
        (nowUp - shakeT0).toFloat()
    }
    val morphElapsed = if (wakePhase == WakePhase.Morph && morphT0 != 0L) {
        min((nowUp - morphT0).toFloat(), WakeTotalMs)
    } else {
        0f
    }
    val glowElapsed = if (wakePhase == WakePhase.Morph && morphT0 != 0L) {
        (nowUp - morphT0).toFloat()
    } else {
        0f
    }
    val morph = wakeClamp(morphElapsed / WakeMorphMs)
    val clock = if (wakePhase == WakePhase.Morph) {
        clockFreeze ?: clockAt(nowMillis)
    } else {
        clockAt(nowMillis)
    }
    val shake = sampleShake(shakeElapsed, layout.cx, layout.cy)
    val hatch = sampleHatch(morphElapsed)
    val eyes = awakeEyes(layout.cx, layout.cy)
    val goo = sampleGoo(morphElapsed, layout.cx, layout.cy, eyes)
    val collapse = sampleCollapse(morphElapsed, clock)
    val wiggle = sin(u * PI.toFloat()) * 11f
    val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val hourTop = lerp(-109f, -90f, u)
    val hourH = lerp(118f, 98f, u)
    val minuteEnd = -squirclePoint(clock.m, layout.halfW, layout.halfH, layout.corner).getDistance() * 0.84f
    val secondStart = lerp(21f, 18f, u)
    val secondEnd = -squirclePoint(clock.s, layout.halfW, layout.halfH, layout.corner).getDistance() * 0.85f
    val minSide = min(layout.w, layout.h)
    val glowInset = minSide * 0.14f * (1f - 1.25f)
    val glowHw = layout.w / 2f - glowInset
    val glowHh = layout.h / 2f - glowInset
    val glowRx = minSide * 0.145f * 2f
    val lw = layout.w.toInt().coerceAtLeast(1)
    val lh = layout.h.toInt().coerceAtLeast(1)

    drawRect(paper, size = Size(layout.w, layout.h))

    withTransform({
        translate(layout.cx, layout.cy)
        rotate(shake.rot, Offset.Zero)
        translate(shake.x, shake.y)
        translate(-layout.cx, -layout.cy)
    }) {
        withTransform({
            translate(layout.cx, layout.cy)
            rotate(-shake.rot * 0.42f, Offset.Zero)
            scale(shake.squash, 2f - shake.squash, Offset.Zero)
            translate(-layout.cx, -layout.cy)
        }) {
            val gridOp = fadeWatch(morph, 0f, 0.20f)
            if (gridOp > 0.01f) {
                val grid = colors.grid.copy(alpha = colors.grid.alpha * gridOp)
                var gx = 0f
                while (gx <= layout.w) {
                    drawLine(grid, Offset(gx, 0f), Offset(gx, layout.h), 1f)
                    gx += 20f
                }
                var gy = 0f
                while (gy <= layout.h) {
                    drawLine(grid, Offset(0f, gy), Offset(layout.w, gy), 1f)
                    gy += 20f
                }
            }

            drawWakeTicks(
                layout = layout,
                ticks = ticks,
                ink = ink,
                glowColor = eyeColor,
                glowElapsed = glowElapsed,
                glowHw = glowHw,
                glowHh = glowHh,
                glowRx = glowRx,
                soft = soft,
                lw = lw,
                lh = lh,
            )

            drawMoved("nolee", layout.nolee, morph, shake, clock, wiggle * 0.35f, fadeWatch(morph, 0.18f, 0.38f)) {
                scribbleText("nolee", 0f, 8f, 43.2f, inkPaint)
            }
            drawMoved("search", layout.search, morph, shake, clock, wiggle * 0.4f) { drawSearch(ink) }
            steps?.let { count ->
                drawMoved("steps", layout.steps, morph, shake, clock) {
                    scribbleText(formatSteps(count), 0f, 0f, 20f, stepPaint)
                }
            }
            drawMoved("pigeon", layout.pigeon, morph, shake, clock, -wiggle * 0.5f) { drawPigeon(ink, fill) }
            drawMoved("battery", layout.battery, morph, shake, clock) {
                withTransform({ scale(1.2f,1.2f,Offset.Zero) }) {
                    drawBattery(batteryPercent, power, bluePaint)
                }
            }
            drawMoved("xo", layout.xo, morph, shake, clock, wiggle * 0.25f) { drawXo(redPaint) }
            drawMoved("alarm", layout.alarm, morph, shake, clock) { drawAlarm(ink, fill) }
            drawMoved("weather", layout.weather, morph, shake, clock) { drawDaylight(weatherPaint, paper, cal.get(Calendar.HOUR_OF_DAY)) }
            drawMoved("torch", layout.torch, morph, shake, clock, wiggle * 0.3f) { drawTorch(ink, fill) }
            val originalFont = inkPaint.typeface
            if(chinese) inkPaint.typeface = Typeface.DEFAULT
            drawMoved("date", layout.date, morph, shake, clock) {
                scribbleText(
                    statusText ?: if(chinese) (cal.get(Calendar.MONTH)+1).toString()+"月"+cal.get(Calendar.DAY_OF_MONTH)+"日" else "${Months[cal.get(Calendar.MONTH)]} ${cal.get(Calendar.DAY_OF_MONTH)}",
                    0f,
                    0f,
                    if(chinese) 23f else 31.2f,
                    inkPaint, Paint.Align.LEFT,
                )
            }
            drawMoved("week", layout.week, morph, shake, clock) {
                scribbleText(if(chinese) "星期"+"日一二三四五六"[cal.get(Calendar.DAY_OF_WEEK)-1] else Weekdays[cal.get(Calendar.DAY_OF_WEEK) - 1], 0f, 0f, if(chinese) 21f else 28.8f, inkPaint, Paint.Align.LEFT)
            }

            inkPaint.typeface = originalFont
            val handCanvas = drawContext.canvas.nativeCanvas
            handCanvas.save()
            if (morph == 0f) {
                // Leave air between the moving hands and each stationary detail.
                fun guard(p: Pose, x: Float, y: Float, dx: Float = 0f, dy: Float = 0f) {
                    val path = android.graphics.Path()
                    path.addRoundRect(p.x+dx-x,p.y+dy-y,p.x+dx+x,p.y+dy+y,
                        min(x,y)*0.6f,min(x,y)*0.6f,android.graphics.Path.Direction.CW)
                    handCanvas.clipOutPath(path)
                }
                guard(layout.num12,45f,41f,0f,-5f)
                guard(layout.num9,34f,46f)
                guard(layout.num6,34f,44f)
                guard(layout.battery,51f,23f,41f,20f)
                guard(layout.pigeon,38f,25f,0f,3f)
                guard(layout.alarm,21f,26f)
                guard(layout.weather,25f,25f)
                guard(layout.xo,35f,36f)
                guard(layout.search,23f,25f,4f)
                guard(layout.torch,25f,25f)
                guard(layout.nolee,52f,33f)
                guard(layout.date, if (statusText==null) 49f else 105f,19f,if(statusText==null) 44f else 100f,-8f)
                guard(layout.week,67f,18f,62f,-8f)
            }
            drawWakeHands(
                accent = Color(redPaint.color),
                layout = layout,
                ink = ink,
                paper = paper,
                clock = clock,
                hatch = hatch,
                collapse = collapse,
                morph = morph,
                hourTop = hourTop,
                hourH = hourH,
                minuteEnd = minuteEnd,
                secondStart = secondStart,
                secondEnd = secondEnd,
                soft = soft,
                lw = lw,
                lh = lh,
            )

            handCanvas.restore()
            drawMoved("digit1", layout.num12, morph, shake, clock, fade = fadeWatch(morph, 0.06f, 0.26f)) {
                drawDigit1(ink)
            }
            drawMoved("digit2", layout.num12, morph, shake, clock, fade = fadeWatch(morph, 0.10f, 0.30f)) {
                drawDigit2(ink)
            }
            drawMoved("digit9", layout.num9, morph, shake, clock) { drawDigit9(ink) }
            drawMoved("digit6", layout.num6, morph, shake, clock) { drawDigit6(ink) }

            drawWakeGoo(layout, goo, hatch, eyeColor, soft, lw, lh)
            // Keep the minute hand above numerals, labels and illustrations.
            if (collapse.amount <= 0f) {
                withTransform({
                    translate(layout.cx + hatch.x, layout.cy + hatch.y)
                    rotate(hatch.rot + clock.m, Offset.Zero)
                    scale(hatch.pulse,hatch.pulse,Offset.Zero)
                }) {
                    drawLine(ink, Offset(0f,7f), Offset(0f,minuteEnd), 5.2f, cap=StrokeCap.Round)
                    drawCircle(paper,2.6f,Offset.Zero)
                }
            }
            if (morph == 0f) {
                val edge = squirclePoint(clock.m,layout.halfW,layout.halfH,layout.corner)
                val tip = Offset(layout.cx,layout.cy) + edge * .975f
                drawCircle(paper,8f,tip)
                drawCircle(ink,5.5f,tip)
            }
        }
    }
}

private fun DrawScope.drawMoved(
    name: String,
    pose: Pose,
    morph: Float,
    shake: ShakeXform,
    clock: ClockAngles,
    extraWiggle: Float = 0f,
    fade: Float = 1f,
    block: DrawScope.() -> Unit,
) {
    val faller = FallersByName[name]
    val falling = faller != null && morph > 0f && wakeAcross(morph, faller.start, faller.end) > 0f
    val wob = sampleWobble(name, shake.itemT, shake.decay)
    val fall = if (falling) sampleFall(faller!!, morph, clock) else ItemMotion()
    val motion = combineMotion(wob, fall, falling)
    val op = motion.opacity * fade
    if (op <= 0.01f) return
    withTransform({
        translate(pose.x + motion.dx, pose.y + motion.dy)
        rotate(pose.r + extraWiggle + motion.rot, Offset.Zero)
        val digitScale = if (name.startsWith("digit")) .88f else 1f
        scale(motion.scaleX * digitScale, motion.scaleY * digitScale, Offset.Zero)
    }) {
        layerAlpha(op, RectF(-150f, -90f, 150f, 90f), block)
    }
}

private fun DrawScope.layerAlpha(alpha: Float, bounds: RectF, block: DrawScope.() -> Unit) {
    if (alpha <= 0.01f) return
    if (alpha >= 0.995f) {
        block()
        return
    }
    val native = drawContext.canvas.nativeCanvas
    val paint = Paint().apply { this.alpha = (alpha * 255f).toInt().coerceIn(0, 255) }
    val save = native.saveLayer(bounds, paint)
    block()
    native.restoreToCount(save)
}

private fun DrawScope.drawWakeTicks(
    layout: Layout,
    ticks: List<Tick>,
    ink: Color,
    glowColor: Color,
    glowElapsed: Float,
    glowHw: Float,
    glowHh: Float,
    glowRx: Float,
    soft: SoftLayer,
    lw: Int,
    lh: Int,
) {
    if (glowElapsed <= 0f) {
        for (tick in ticks) {
            val p = squirclePoint(tick.ang, layout.halfW, layout.halfH, layout.corner)
            drawLine(
                ink,
                Offset(layout.cx + p.x * tick.inner, layout.cy + p.y * tick.inner),
                Offset(layout.cx + p.x, layout.cy + p.y),
                if (tick.major) 2.4f else 1.35f,
                cap = StrokeCap.Round,
            )
            val twinAng = tick.twinAng ?: continue
            val p2 = squirclePoint(twinAng, layout.halfW * 0.985f, layout.halfH * 0.985f, layout.corner)
            drawLine(
                ink,
                Offset(layout.cx + p2.x * 0.90f, layout.cy + p2.y * 0.90f),
                Offset(layout.cx + p2.x, layout.cy + p2.y),
                1.6f,
                cap = StrokeCap.Round,
            )
        }
        return
    }
    val c = soft.acquire(lw, lh, 24)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ink.toArgb()
    }
    fun strokeTick(pos: Float, ang: Float, x1: Float, y1: Float, x2: Float, y2: Float, sw: Float) {
        val tm = sampleTickMorph(
            glowElapsed, pos, ang, x1, y1, x2, y2, sw,
            layout.cx, layout.cy, glowHw, glowHh, glowRx,
        )
        if (tm.opacity <= 0.01f) return
        paint.strokeWidth = tm.sw
        paint.color = lerp(ink, glowColor, 1f - tm.opacity).toArgb()
        paint.alpha = (tm.opacity * 255f).toInt().coerceIn(0, 255)
        paint.maskFilter = if (tm.blur > 0.08f) {
            BlurMaskFilter(tm.blur, BlurMaskFilter.Blur.NORMAL)
        } else {
            null
        }
        c.drawLine(tm.x1, tm.y1, tm.x2, tm.y2, paint)
    }
    for (tick in ticks) {
        val p = squirclePoint(tick.ang, layout.halfW, layout.halfH, layout.corner)
        strokeTick(
            tick.pos,
            tick.ang,
            layout.cx + p.x * tick.inner,
            layout.cy + p.y * tick.inner,
            layout.cx + p.x,
            layout.cy + p.y,
            if (tick.major) 2.4f else 1.35f,
        )
        val twinAng = tick.twinAng ?: continue
        val twinPos = tick.twinPos ?: continue
        val p2 = squirclePoint(twinAng, layout.halfW * 0.985f, layout.halfH * 0.985f, layout.corner)
        strokeTick(
            twinPos,
            twinAng,
            layout.cx + p2.x * 0.90f,
            layout.cy + p2.y * 0.90f,
            layout.cx + p2.x,
            layout.cy + p2.y,
            1.6f,
        )
    }
    soft.blit(this)
}

private fun DrawScope.drawWakeHands(
    accent: Color,
    layout: Layout,
    ink: Color,
    paper: Color,
    clock: ClockAngles,
    hatch: HatchXform,
    collapse: CollapseState,
    morph: Float,
    hourTop: Float,
    hourH: Float,
    minuteEnd: Float,
    secondStart: Float,
    secondEnd: Float,
    soft: SoftLayer,
    lw: Int,
    lh: Int,
) {
    val secondFaller = FallersByName.getValue("second")
    val secondFalling = morph > 0f && wakeAcross(morph, secondFaller.start, secondFaller.end) > 0f
    val secondMotion = if (secondFalling) sampleFall(secondFaller, morph, clock) else ItemMotion()
    withTransform({
        translate(layout.cx + hatch.x, layout.cy + hatch.y)
        rotate(hatch.rot, Offset.Zero)
        scale(hatch.pulse, hatch.pulse, Offset.Zero)
    }) {
        if (secondMotion.opacity > 0.01f) {
            withTransform({
                translate(secondMotion.dx, secondMotion.dy)
                rotate(clock.s + secondMotion.rot, Offset.Zero)
            }) {
                drawLine(
                    accent.copy(alpha = secondMotion.opacity),
                    Offset(0f, secondStart),
                    Offset(0f, secondEnd),
                    2.4f,
                    cap = StrokeCap.Round,
                )
            }
        }
        if (collapse.amount <= 0f) {
            withTransform({ rotate(clock.h, Offset.Zero) }) {
                drawRoundRect(
                    ink,
                    topLeft = Offset(-7.5f, hourTop),
                    size = Size(15f, hourH),
                    cornerRadius = CornerRadius(7.5f, 7.5f),
                )
            }
            drawCircle(ink, 7f, Offset.Zero)
            drawCircle(paper, 2.6f, Offset.Zero)
        }
    }
    if (collapse.amount <= 0f) return
    val c = soft.acquire(lw, lh, 48)
    c.save()
    c.translate(layout.cx + hatch.x, layout.cy + hatch.y)
    c.rotate(hatch.rot)
    c.scale(hatch.pulse, hatch.pulse)
    val hourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink.toArgb()
        alpha = (collapse.hourOp * 255f).toInt().coerceIn(0, 255)
        if (collapse.handBlur > 0.2f) {
            maskFilter = BlurMaskFilter(collapse.handBlur, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val minutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink.toArgb()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 5.2f
        style = Paint.Style.STROKE
        alpha = (collapse.minuteOp * 255f).toInt().coerceIn(0, 255)
        if (collapse.handBlur > 0.2f) {
            maskFilter = BlurMaskFilter(collapse.handBlur * 1.15f, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink.toArgb()
        alpha = (collapse.hubOp * 255f).toInt().coerceIn(0, 255)
        if (collapse.handBlur > 0.2f) {
            maskFilter = BlurMaskFilter(collapse.handBlur * 0.7f, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val hubInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paper.toArgb()
        alpha = (collapse.hubOp * 255f).toInt().coerceIn(0, 255)
        if (collapse.handBlur > 0.2f) {
            maskFilter = BlurMaskFilter(collapse.handBlur * 0.7f, BlurMaskFilter.Blur.NORMAL)
        }
    }
    c.save()
    c.rotate(collapse.hourAng)
    c.scale(collapse.hourSx, collapse.hourSy)
    c.drawRoundRect(RectF(-7.5f, hourTop, 7.5f, hourTop + hourH), 7.5f, 7.5f, hourPaint)
    c.restore()
    c.save()
    c.rotate(collapse.minuteAng)
    c.scale(collapse.minuteSx, collapse.minuteSy)
    c.drawLine(0f, 7f, 0f, minuteEnd, minutePaint)
    c.restore()
    c.scale(collapse.hubScale, collapse.hubScale)
    c.drawCircle(0f, 0f, 7f, hubPaint)
    c.drawCircle(0f, 0f, 2.6f, hubInner)
    c.restore()
    soft.blit(this)
}

private fun DrawScope.drawWakeGoo(
    layout: Layout,
    goo: GooState,
    hatch: HatchXform,
    ink: Color,
    soft: SoftLayer,
    lw: Int,
    lh: Int,
) {
    if (goo.opacity <= 0.01f) return
    val c = soft.acquire(lw, lh, 56)
    c.save()
    c.translate(layout.cx, layout.cy)
    c.rotate(hatch.rot)
    c.translate(hatch.x, hatch.y)
    c.scale(hatch.pulse, hatch.pulse)
    c.translate(-layout.cx, -layout.cy)
    val color = ink.toArgb()
    fun balls(paint: Paint) {
        fun ball(b: GooBall) {
            if (b.opacity <= 0.01f) return
            paint.alpha = (b.opacity * goo.opacity * 255f).toInt().coerceIn(0, 255)
            c.drawOval(RectF(b.cx - b.rx, b.cy - b.ry, b.cx + b.rx, b.cy + b.ry), paint)
        }
        ball(goo.left)
        ball(goo.mid)
        ball(goo.right)
    }
    if (goo.filterOn) {
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            maskFilter = BlurMaskFilter(max(goo.blur + goo.halo, 1f), BlurMaskFilter.Blur.NORMAL)
        }
        balls(halo)
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            maskFilter = BlurMaskFilter(max(goo.blur, 0.8f), BlurMaskFilter.Blur.NORMAL)
        }
        balls(core)
    } else {
        balls(Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }
    c.restore()
    soft.blit(this)
}

private fun DrawScope.scribbleText(
    text: String,
    x: Float,
    y: Float,
    size: Float,
    paint: Paint,
    align: Paint.Align = Paint.Align.CENTER,
) {
    paint.textSize = size
    if ((size == 31.2f || size == 23f) && paint.measureText(text) > 199f) paint.textSize *= 199f / paint.measureText(text)
    paint.textAlign = align
    drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
}

private fun DrawScope.stroke(path: Path, width: Float, color: Color) {
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawDigit1(ink: Color) {
    stroke(Path().apply { moveTo(-30f, 0f); lineTo(-22f, -34f) }, 11f, ink)
    stroke(Path().apply { moveTo(-22f, -34f); lineTo(-20f, 24f) }, 15f, ink)
}

private fun DrawScope.drawDigit2(ink: Color) {
    stroke(
        Path().apply {
            moveTo(4f, -26f)
            cubicTo(14f, -40f, 36f, -30f, 28f, -8f)
            cubicTo(20f, 10f, 6f, 16f, 10f, 24f)
            lineTo(34f, 24f)
        },
        14f,
        ink,
    )
}

private fun DrawScope.drawDigit9(ink: Color) {
    stroke(
        Path().apply {
            moveTo(8f, -34f)
            cubicTo(-18f, -38f, -26f, -4f, -8f, 12f)
            cubicTo(10f, 28f, 32f, 8f, 24f, -14f)
            cubicTo(18f, -30f, 0f, -34f, -6f, -22f)
        },
        15f,
        ink,
    )
    stroke(Path().apply { moveTo(20f, 4f); lineTo(12f, 40f) }, 15f, ink)
}

private fun DrawScope.drawDigit6(ink: Color) {
    stroke(
        Path().apply {
            moveTo(16f, -38f)
            cubicTo(-2f, -36f, -22f, -8f, -16f, 18f)
            cubicTo(-10f, 40f, 24f, 36f, 26f, 12f)
            cubicTo(26f, -6f, 4f, -10f, -8f, 6f)
        },
        15f,
        ink,
    )
}

private fun DrawScope.drawSearch(ink: Color) {
    drawCircle(ink, 13f, Offset.Zero, style = Stroke(2.3f))
    drawLine(ink, Offset(9.5f, 10f), Offset(19f, 21f), 3f, cap = StrokeCap.Round)
}

private fun DrawScope.drawPigeon(ink: Color, fill: Color) {
    val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(
        Path().apply {
            moveTo(-22f, 6f)
            cubicTo(-30f, 0f, -32f, 10f, -26f, 12f)
            cubicTo(-31f, 16f, -22f, 16f, -17f, 10f)
            close()
        },
        fill,
    )
    drawPath(
        Path().apply {
            moveTo(-22f, 6f)
            cubicTo(-30f, 0f, -32f, 10f, -26f, 12f)
            cubicTo(-31f, 16f, -22f, 16f, -17f, 10f)
            close()
        },
        ink,
        style = stroke,
    )
    rotate(-14f, Offset(-1f, 4f)) {
        drawOval(fill, Offset(-1f - 17f, 4f - 11f), Size(34f, 22f))
        drawOval(ink, Offset(-1f - 17f, 4f - 11f), Size(34f, 22f), style = stroke)
    }
    stroke(
        Path().apply {
            moveTo(-10f, 2f)
            quadraticTo(2f, 13f, 12f, 0f)
        },
        1.8f,
        ink,
    )
    drawCircle(fill, 8f, Offset(16f, -9f))
    drawCircle(ink, 8f, Offset(16f, -9f), style = stroke)
    drawPath(
        Path().apply {
            moveTo(23f, -10f)
            lineTo(33f, -6.5f)
            lineTo(23f, -3.2f)
            close()
        },
        fill,
    )
    drawPath(
        Path().apply {
            moveTo(23f, -10f)
            lineTo(33f, -6.5f)
            lineTo(23f, -3.2f)
            close()
        },
        ink,
        style = stroke,
    )
    drawCircle(ink, 1.4f, Offset(18f, -10f))
    drawLine(ink, Offset(-6f, 15f), Offset(-8f, 23f), 1.8f, cap = StrokeCap.Round)
    drawLine(ink, Offset(4f, 14f), Offset(7f, 22f), 1.8f, cap = StrokeCap.Round)
}

private fun DrawScope.drawBattery(percent: Int, power: BatteryPower, paint: Paint) {
    val blue = Color(paint.color)
    val level = percent.coerceIn(0, 100)
    drawRoundRect(
        blue,
        topLeft = Offset(0f, 8f),
        size = Size(13f, 22f),
        cornerRadius = CornerRadius(2.2f, 2.2f),
        style = Stroke(1.6f),
    )
    drawRoundRect(
        blue,
        topLeft = Offset(3.5f, 5.5f),
        size = Size(6f, 3f),
        cornerRadius = CornerRadius(0.8f, 0.8f),
    )
    val fillH = 16f * (level / 100f)
    if (fillH > 0.4f) {
        drawRoundRect(
            blue.copy(alpha = 0.85f),
            topLeft = Offset(2.2f, 11f + (16f - fillH)),
            size = Size(8.6f, fillH),
            cornerRadius = CornerRadius(1f, 1f),
        )
    }
    val label = "$level%"
    scribbleText(label, 18f, 24f, 18f, paint, Paint.Align.LEFT)
    val x = 22f + paint.measureText(label)
    when (power) {
        BatteryPower.CHARGING -> drawPath(Path().apply {
            moveTo(x+8,7f); lineTo(x,19f); lineTo(x+5,19f)
            lineTo(x+3,28f); lineTo(x+13,14f); lineTo(x+7,14f); close()
        },blue)
        BatteryPower.FULL -> stroke(Path().apply {
            moveTo(x,18f); lineTo(x+4,23f); lineTo(x+12,12f)
        },2.4f,blue)
        BatteryPower.PLUGGED -> stroke(Path().apply {
            moveTo(x+3,10f); lineTo(x+3,15f); moveTo(x+9,10f); lineTo(x+9,15f)
            moveTo(x,15f); lineTo(x+12,15f); quadraticTo(x+12,23f,x+6,23f)
            quadraticTo(x,23f,x,15f); moveTo(x+6,23f); lineTo(x+6,27f)
        },1.7f,blue)
        BatteryPower.BATTERY -> Unit
    }
}

private fun DrawScope.drawXo(paint: Paint) {
    stroke(
        Path().apply {
            moveTo(-2f, -27f)
            cubicTo(-22f, -30f, -34f, -12f, -30f, 4f)
            cubicTo(-32f, 22f, -12f, 34f, 4f, 30f)
            cubicTo(24f, 32f, 34f, 10f, 28f, -8f)
            cubicTo(26f, -24f, 14f, -28f, -2f, -27f)
            close()
        },
        2.6f,
        Color(paint.color),
    )
    scribbleText("x/o", 0f, 8f, 28f, paint)
}

private fun DrawScope.drawAlarm(ink: Color, fill: Color) {
    drawCircle(fill, 13.5f, Offset(0f, 2f))
    drawCircle(ink, 13.5f, Offset(0f, 2f), style = Stroke(1.7f))
    drawLine(ink, Offset(-9f, -8f), Offset(-15f, -17f), 1.7f, cap = StrokeCap.Round)
    drawLine(ink, Offset(9f, -8f), Offset(15f, -17f), 1.7f, cap = StrokeCap.Round)
    drawLine(ink, Offset(-8f, 14f), Offset(-12f, 21f), 1.7f, cap = StrokeCap.Round)
    drawLine(ink, Offset(8f, 14f), Offset(12f, 21f), 1.7f, cap = StrokeCap.Round)
    drawCircle(ink, 1.5f, Offset(-4.2f, -0.5f))
    drawCircle(ink, 1.5f, Offset(4.2f, -0.5f))
    stroke(
        Path().apply {
            moveTo(-3.5f, 7f)
            quadraticTo(0f, 11f, 3.5f, 7f)
        },
        1.7f,
        ink,
    )
}

private fun DrawScope.drawDaylight(paint: Paint, paper: Color, hour: Int) {
    val color = Color(paint.color)
    if (hour in 6..17) {
        drawCircle(color, 10f, Offset.Zero, style = Stroke(2f))
        repeat(8) { i ->
            rotate(i * 45f, Offset.Zero) {
                drawLine(color, Offset(0f,-15f), Offset(0f,-20f), 2f, cap = StrokeCap.Round)
            }
        }
    } else {
        drawCircle(color, 15f, Offset.Zero)
        drawCircle(paper, 13.5f, Offset(6f,-5f))
        drawLine(color, Offset(11f,-11f), Offset(11f,-3f), 2f)
        drawLine(color, Offset(7f,-7f), Offset(15f,-7f), 2f)
        drawCircle(color, 1.5f, Offset(18f,2f))
    }
}

private fun DrawScope.drawTorch(ink: Color, fill: Color) {
    val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawRoundRect(
        fill,
        topLeft = Offset(-16f, -6f),
        size = Size(22f, 12f),
        cornerRadius = CornerRadius(2.5f, 2.5f),
    )
    drawRoundRect(
        ink,
        topLeft = Offset(-16f, -6f),
        size = Size(22f, 12f),
        cornerRadius = CornerRadius(2.5f, 2.5f),
        style = stroke,
    )
    val head = Path().apply {
        moveTo(6f, -6f)
        lineTo(14f, -11f)
        lineTo(14f, 11f)
        lineTo(6f, 6f)
        close()
    }
    drawPath(head, fill)
    drawPath(head, ink, style = stroke)
    drawLine(ink, Offset(16f, -7f), Offset(26f, -12f), 1.8f, cap = StrokeCap.Round)
    drawLine(ink, Offset(16f, 0f), Offset(28f, 0f), 1.8f, cap = StrokeCap.Round)
    drawLine(ink, Offset(16f, 7f), Offset(26f, 12f), 1.8f, cap = StrokeCap.Round)
}

private fun lerpLayout(u: Float): Layout {
    fun p(a: Pose, b: Pose, t: Float) = Pose(
        lerp(a.x, b.x, t),
        lerp(a.y, b.y, t),
        lerp(a.r, b.r, t),
    )
    val dNolee = delayed(u, 0.03f)
    val dSearch = delayed(u, 0.04f)
    val dPigeon = delayed(u, 0.07f)
    val dBatt = delayed(u, 0.09f)
    val dXo = delayed(u, 0.02f)
    val dAlarm = delayed(u, 0.08f)
    val dWeather = delayed(u, 0.11f)
    val dTorch = delayed(u, 0.13f)
    val dDate = delayed(u, 0.05f)
    return Layout(
        w = lerp(Portrait.w, Landscape.w, u),
        h = lerp(Portrait.h, Landscape.h, u),
        cx = lerp(Portrait.cx, Landscape.cx, u),
        cy = lerp(Portrait.cy, Landscape.cy, u),
        halfW = lerp(Portrait.halfW, Landscape.halfW, u),
        halfH = lerp(Portrait.halfH, Landscape.halfH, u),
        corner = Portrait.corner,
        num12 = p(Portrait.num12, Landscape.num12, u),
        num9 = p(Portrait.num9, Landscape.num9, u),
        num6 = p(Portrait.num6, Landscape.num6, u),
        steps = p(Portrait.steps, Landscape.steps, u),
        nolee = p(Portrait.nolee, Landscape.nolee, dNolee),
        search = p(Portrait.search, Landscape.search, dSearch),
        pigeon = p(Portrait.pigeon, Landscape.pigeon, dPigeon),
        battery = p(Portrait.battery, Landscape.battery, dBatt),
        xo = p(Portrait.xo, Landscape.xo, dXo),
        alarm = p(Portrait.alarm, Landscape.alarm, dAlarm),
        weather = p(Portrait.weather, Landscape.weather, dWeather),
        torch = p(Portrait.torch, Landscape.torch, dTorch),
        date = p(Portrait.date, Landscape.date, dDate),
        week = p(Portrait.week, Landscape.week, dDate),
    )
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun lerpPalette(from: FacePalette, to: FacePalette, t: Float) = FacePalette(
    paper = lerp(from.paper, to.paper, t),
    ink = lerp(from.ink, to.ink, t),
    grid = lerp(from.grid, to.grid, t),
    fill = lerp(from.fill, to.fill, t),
    muted = lerp(from.muted, to.muted, t),
)

private fun easeInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
}

private fun delayed(t: Float, d: Float): Float {
    if (d >= 1f) return 1f
    return easeInOutCubic(((t - d) / (1f - d)).coerceIn(0f, 1f))
}

private fun formatSteps(count: Int): String {
    val n = abs(count)
    val grouped = String.format(Locale.US, "%,d", n).replace(',', ' ')
    return if (count < 0) "-$grouped" else grouped
}

private fun deg2rad(d: Float) = (d * PI / 180.0).toFloat()

internal fun squirclePoint(angleDeg: Float, halfW: Float, halfH: Float, r: Float): Offset {
    val rad = deg2rad(angleDeg)
    val dx = sin(rad)
    val dy = -cos(rad)
    val tx = if (dx != 0f) halfW / abs(dx) else Float.POSITIVE_INFINITY
    val ty = if (dy != 0f) halfH / abs(dy) else Float.POSITIVE_INFINITY
    val t = min(tx, ty)
    val px = dx * t
    val py = dy * t
    if (abs(px) <= halfW - r + 1e-6f || abs(py) <= halfH - r + 1e-6f) {
        return Offset(px, py)
    }
    val ccx = (if (dx >= 0f) 1f else -1f) * (halfW - r)
    val ccy = (if (dy >= 0f) 1f else -1f) * (halfH - r)
    val a = dx * dx + dy * dy
    val b = -2f * (dx * ccx + dy * ccy)
    val c = ccx * ccx + ccy * ccy - r * r
    val disc = max(b * b - 4f * a * c, 0f)
    val sq = sqrt(disc)
    val t1 = (-b + sq) / (2f * a)
    val t2 = (-b - sq) / (2f * a)
    val tt = max(t1, t2)
    return Offset(dx * tt, dy * tt)
}

private fun buildTicks(): List<Tick> {
    var seed = 0x9e3779b9.toInt()
    fun rand(): Float {
        seed = seed + 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
        val bits = t xor (t ushr 14)
        return (bits.toLong() and 0xffffffffL).toFloat() / 4294967296f
    }
    val skip = setOf(0, 180, 270)
    val out = ArrayList<Tick>(60)
    for (i in 0 until 60) {
        val ang = i * 6
        if (ang in skip) continue
        val jitter = (rand() - 0.5f) * 2.4f
        val inner = (if (i % 5 == 0) 0.88f else 0.935f) * (1f + (rand() - 0.5f) * 0.04f)
        val twin = if (i % 5 == 0 && i % 15 != 0) ang + 2.8f else null
        val pos = ((360f - ang) % 360f) / 360f
        val twinPos = twin?.let { ((360f - it) % 360f) / 360f }
        out += Tick(ang + jitter * 0.15f, inner, i % 5 == 0, twin, pos, twinPos)
    }
    return out
}


