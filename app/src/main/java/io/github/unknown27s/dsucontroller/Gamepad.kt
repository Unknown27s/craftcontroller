package io.github.unknown27s.dsucontroller

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import io.github.unknown27s.dsucontroller.core.ControllerState
import io.github.unknown27s.dsucontroller.core.PadButton
import io.github.unknown27s.dsucontroller.core.StickMath
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.withTimeoutOrNull

/** Controller body finishes. Selected in Appearance; affects only the shell drawing. */
enum class ShellTheme(val title: String, val bodyTop: Color, val bodyBottom: Color, val grip: Color, val edge: Color) {
    MIDNIGHT("Midnight", Color(0xFF17232F), Color(0xFF0A1018), Color(0xFF0C141F), Color(0xFF33465C)),
    CARBON("Carbon", Color(0xFF1C1F24), Color(0xFF08090B), Color(0xFF101215), Color(0xFF3A4048)),
    SLATE("Slate blue", Color(0xFF1E2F4D), Color(0xFF0E1830), Color(0xFF13233E), Color(0xFF42597E)),
    EMBER("Ember glow", Color(0xFF33202A), Color(0xFF170D14), Color(0xFF24141F), Color(0xFF6E4258)),
}

/** Face-button shape: ABXY only, hit areas stay circular. */
enum class ButtonShape(val title: String) { ROUND("Round"), SQUARE("Square"), HEX("Hexagon") }

private data class Control(val id: String, val x: Float, val y: Float, val button: PadButton? = null)
private val controls = listOf(
    Control("L2", .075f, .13f, PadButton.L2), Control("L1", .23f, .13f, PadButton.L1),
    Control("R1", .77f, .13f, PadButton.R1), Control("R2", .925f, .13f, PadButton.R2),
    Control("E1", .365f, .13f), Control("E2", .635f, .13f),
    Control("Dpad", .32f, .72f),
    Control("Y", .86f, .302f, PadButton.Y), Control("X", .796f, .43f, PadButton.X),
    Control("B", .924f, .43f, PadButton.B), Control("A", .86f, .558f, PadButton.A),
    Control("Share", .43f, .24f, PadButton.SHARE), Control("Home", .50f, .26f, PadButton.HOME),
    Control("Start", .57f, .24f, PadButton.OPTIONS),
    Control("E3", .50f, .44f), Control("E4", .50f, .62f),
    Control("L3", .135f, .85f, PadButton.L3), Control("R3", .865f, .85f, PadButton.R3),
    Control("LS", .135f, .43f), Control("RS", .68f, .72f),
)
private val definitions = controls.associateBy { it.id }
private val shoulders = setOf("L1", "L2", "R1", "R2")
private val menuControls = setOf("Share", "Home", "Start")
private val extraIds = setOf("E1", "E2", "E3", "E4")
private val rectangularIds = shoulders + setOf("L3", "R3") + extraIds
private val faceButtons = setOf("A", "B", "X", "Y")

fun defaultLayout(): List<ControlPlacement> = controls.map { ControlPlacement(it.id, it.x, it.y) }

private fun ControlPlacement.center(g: ControlGeometry) = Offset(g.x(x), g.y(y))
private fun controlSize(id: String): Size = when (id) {
    "LS", "RS" -> Size(152f, 152f)
    "Dpad" -> Size(132f, 132f)
    "L1", "R1" -> Size(110f, 44f)
    "L2", "R2" -> Size(88f, 72f)
    "Share", "Start" -> Size(48f, 48f)
    "Home" -> Size(58f, 58f)
    "L3", "R3" -> Size(52f, 42f)
    "E1", "E2" -> Size(78f, 46f)
    "E3", "E4" -> Size(66f, 46f)
    else -> Size(60f, 60f)
}

private fun hit(placement: ControlPlacement, point: Offset, g: ControlGeometry): Boolean {
    val delta = point - placement.center(g)
    val shape = controlSize(placement.id) * (placement.scale * g.unit)
    return if (placement.id in rectangularIds || placement.id == "Dpad") {
        abs(delta.x) <= shape.width * .58f && abs(delta.y) <= shape.height * .62f
    } else delta.getDistance() <= shape.width * .58f
}

/** Independent captured pointers; visuals and hit regions share one geometry model. */
@Composable
fun Gamepad(
    modifier: Modifier,
    enabled: Boolean,
    deadZone: Float,
    layout: List<ControlPlacement>,
    accent: Color,
    editing: Boolean,
    selected: String?,
    onSelect: (String) -> Unit,
    onMove: (String, Float, Float) -> Unit,
    onState: (ControllerState) -> Unit,
    diagonals: Boolean = true,
    stickyDpad: Boolean = true,
    floatingSticks: Boolean = false,
    opacity: Float = 1f,
    triggerThreshold: Float = .5f,
    shell: ShellTheme = ShellTheme.MIDNIGHT,
    buttonShape: ButtonShape = ButtonShape.ROUND,
    extraKeys: Map<String, ExtraKeyConfig> = defaultExtraKeys(),
) {
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    var snapshot by remember { mutableStateOf(ControllerState()) }
    var stickOrigins by remember { mutableStateOf(emptyMap<String, Offset>()) }
    var lockedButtons by remember { mutableStateOf(emptySet<PadButton>()) }
    val latestOnState by rememberUpdatedState(onState)
    val latestLayout by rememberUpdatedState(layout)
    val latestMove by rememberUpdatedState(onMove)
    val latestSelect by rememberUpdatedState(onSelect)
    val latestExtraKeys by rememberUpdatedState(extraKeys)
    fun publish(value: ControllerState) { snapshot = value; latestOnState(value) }
    DisposableEffect(Unit) { onDispose { lockedButtons = emptySet(); latestOnState(ControllerState()) } }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    } }
    Canvas(modifier.onSizeChanged { dimensions = it }
        .semantics { contentDescription = if (editing) "Layout editor: drag a control to move it" else "Multitouch gamepad" }
        .pointerInput(enabled, deadZone, dimensions, editing, diagonals, stickyDpad, floatingSticks, if (editing) null else layout, extraKeys, triggerThreshold) {
            if (!enabled && !editing) { publish(ControllerState()); return@pointerInput }
            if (dimensions.width == 0 || dimensions.height == 0) return@pointerInput
            val g = ControlGeometry(dimensions.width.toFloat(), dimensions.height.toFloat())
            val owners = mutableMapOf<PointerId, String>()
            val grabs = mutableMapOf<PointerId, Offset>()
            val origins = mutableMapOf<String, Offset>()
            val lastPositions = mutableMapOf<PointerId, Offset>()
            val turboStarts = mutableMapOf<String, Long>()
            fun computeState(nowMs: Long): ControllerState {
                if (editing) return ControllerState()
                val held = mutableSetOf<PadButton>()
                var lx = 128; var ly = 128; var rx = 128; var ry = 128
                var lt = 0f; var rt = 0f
                for ((pointerId, id) in owners) {
                    val position = lastPositions[pointerId] ?: continue
                    val placement = latestLayout.firstOrNull { it.id == id } ?: continue
                    val expanded = placement.copy(scale = placement.scale * 1.15f)
                    val delta = position - (origins[id] ?: placement.center(g))
                    when (id) {
                        "Dpad" -> held.addAll(dpadButtons(delta.x, delta.y, 66f * g.unit * placement.scale, diagonals, stickyDpad))
                        "L2", "R2" -> {
                            // Slide vertically on the trigger: top is light, bottom is full pull.
                            val zoneH = controlSize(id).height * placement.scale * g.unit * 2.2f
                            val pressure = triggerPressure(position.y, placement.center(g).y, zoneH)
                            if (id == "L2") lt = pressure else rt = pressure
                            if (pressure >= triggerThreshold) definitions[id]?.button?.let(held::add)
                        }
                        "LS", "RS" -> {
                            val travel = 43f * g.unit * placement.scale
                            val (x, y) = StickMath.encode(delta.x / travel, -delta.y / travel, deadZone)
                            if (id == "LS") { lx = x; ly = y } else { rx = x; ry = y }
                        }
                        in extraIds -> {
                            val config = latestExtraKeys[id]
                            if (config != null) when (config.mode) {
                                ExtraKeyMode.HOLD -> if (hit(expanded, position, g)) held += config.target
                                ExtraKeyMode.TURBO -> {
                                    // ~6 Hz on/off pulses (80 ms each way) while held.
                                    val start = turboStarts[id] ?: nowMs
                                    if (((nowMs - start) / 80L) % 2L == 0L && hit(expanded, position, g)) held += config.target
                                }
                                ExtraKeyMode.TOGGLE -> Unit // lockedButtons below carry the state
                            }
                        }
                        else -> if (hit(expanded, position, g)) definitions[id]?.button?.let(held::add)
                    }
                }
                held.addAll(lockedButtons)
                return ControllerState(held, lx, ly, rx, ry, leftTrigger = lt, rightTrigger = rt)
            }
            try {
                awaitPointerEventScope {
                    while (true) {
                        val turboHeld = owners.values.any { latestExtraKeys[it]?.mode == ExtraKeyMode.TURBO }
                        val event = if (turboHeld) withTimeoutOrNull(50L) { awaitPointerEvent() } else awaitPointerEvent()
                        if (event == null) {
                            // Turbo tick: finger is stationary, so no touch event arrives.
                            publish(computeState(System.nanoTime() / 1_000_000L))
                            continue
                        }
                        for (change in event.changes) {
                            if (!change.pressed) {
                                owners.remove(change.id)?.let { origins.remove(it); turboStarts.remove(it) }
                                grabs.remove(change.id)
                                lastPositions.remove(change.id)
                                continue
                            }
                            lastPositions[change.id] = change.position
                            if (!change.previousPressed && !change.isConsumed) {
                                // Prefer the nearest eligible control instead of list-order overlap wins.
                                latestLayout.filter { (editing || it.visible) && it.id !in owners.values && hit(it, change.position, g) }
                                    .minByOrNull { (change.position - it.center(g)).getDistance() }?.let {
                                        owners[change.id] = it.id
                                        grabs[change.id] = change.position - it.center(g)
                                        if (editing) latestSelect(it.id)
                                        else {
                                            if (floatingSticks && it.id in setOf("LS", "RS")) origins[it.id] = change.position
                                            if (it.id in extraIds) latestExtraKeys[it.id]?.let { config ->
                                                if (config.mode == ExtraKeyMode.TURBO) turboStarts[it.id] = System.nanoTime() / 1_000_000L
                                                if (config.mode == ExtraKeyMode.TOGGLE) {
                                                    lockedButtons = if (config.target in lockedButtons) lockedButtons - config.target else lockedButtons + config.target
                                                }
                                            }
                                        }
                                    }
                            }
                            val id = owners[change.id] ?: continue
                            if (editing) {
                                val center = change.position - (grabs[change.id] ?: Offset.Zero)
                                latestMove(id, g.normalizedX(center.x).coerceIn(.04f, .96f), g.normalizedY(center.y).coerceIn(.08f, .92f))
                            }
                            change.consume()
                        }
                        stickOrigins = origins.toMap()
                        publish(computeState(System.nanoTime() / 1_000_000L))
                    }
                }
            } finally { stickOrigins = emptyMap(); lockedButtons = emptySet(); publish(ControllerState()) }
        }) {
        val g = ControlGeometry(size.width, size.height)
        drawRect(Color(0xFF090D13))
        // Controller shell: a body band with grips below the lower corners.
        // Landscape fills the screen; portrait shows a centered band.
        val bodyW = size.width * .985f
        val bodyH = minOf(size.height * .97f, size.width * .56f)
        val bodyLeft = (size.width - bodyW) / 2f
        val bodyTop = (size.height - bodyH) / 2f
        val bodyRadius = bodyH * .16f
        rotate(-30f, Offset(bodyLeft + bodyW * .07f, bodyTop + bodyH)) {
            drawRoundRect(shell.grip, Offset(bodyLeft - bodyW * .005f, bodyTop + bodyH - bodyH * .10f),
                Size(bodyW * .16f, bodyH * .54f), CornerRadius(bodyH * .10f))
        }
        rotate(30f, Offset(bodyLeft + bodyW * .93f, bodyTop + bodyH)) {
            drawRoundRect(shell.grip, Offset(bodyLeft + bodyW * .835f, bodyTop + bodyH - bodyH * .10f),
                Size(bodyW * .16f, bodyH * .54f), CornerRadius(bodyH * .10f))
        }
        drawRoundRect(Color.Black.copy(alpha = .35f), Offset(bodyLeft, bodyTop + 10f * g.unit),
            Size(bodyW, bodyH), CornerRadius(bodyRadius))
        drawRoundRect(Brush.verticalGradient(listOf(shell.bodyTop, shell.bodyBottom), bodyTop, bodyTop + bodyH),
            Offset(bodyLeft, bodyTop), Size(bodyW, bodyH), CornerRadius(bodyRadius))
        drawRoundRect(shell.edge.copy(alpha = .55f), Offset(bodyLeft, bodyTop), Size(bodyW, bodyH),
            CornerRadius(bodyRadius), style = Stroke(1.5f * g.unit))
        drawRoundRect(Color.White.copy(alpha = .07f), Offset(bodyLeft + bodyW * .06f, bodyTop + 3f * g.unit),
            Size(bodyW * .88f, 2f * g.unit), CornerRadius(g.unit))
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .065f), Color.Transparent),
            Offset(size.width * .13f, size.height * .50f), size.height * .75f), size.height * .75f,
            Offset(size.width * .13f, size.height * .50f))
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .045f), Color.Transparent),
            Offset(size.width * .87f, size.height * .50f), size.height * .75f), size.height * .75f,
            Offset(size.width * .87f, size.height * .50f))
        if (editing) {
            for (i in 1..9) drawLine(Color.White.copy(alpha = .04f), Offset(size.width * i / 10, 0f), Offset(size.width * i / 10, size.height))
            for (i in 1..4) drawLine(Color.White.copy(alpha = .04f), Offset(0f, size.height * i / 5), Offset(size.width, size.height * i / 5))
        }
        for (placement in layout) {
            if (!placement.visible && !editing) continue
            val center = placement.center(g)
            val u = g.unit * placement.scale
            val alpha = if (!placement.visible) .25f else opacity
            val shape = controlSize(placement.id) * u
            val r = shape.width / 2f
            val extraConfig = extraKeys[placement.id]
            val pressed = definitions[placement.id]?.button in snapshot.buttons ||
                (extraConfig != null && extraConfig.target in snapshot.buttons)
            val ink = when (placement.id) {
                "A" -> Color(0xFF8BE36B); "B" -> Color(0xFFFF787B)
                "X" -> Color(0xFF70BBFF); "Y" -> Color(0xFFFFD770)
                else -> accent
            }
            if (editing && selected == placement.id) drawRoundRect(accent, center - Offset(shape.width / 2 + 6 * u, shape.height / 2 + 6 * u),
                Size(shape.width + 12 * u, shape.height + 12 * u), CornerRadius(16 * u), style = Stroke(2 * u))
            when (placement.id) {
                "Dpad" -> drawDpad(center, 66f * u, snapshot.buttons, accent, alpha)
                "LS", "RS" -> {
                    val base = stickOrigins[placement.id] ?: center
                    drawCircle(Color(0xFF05090F).copy(alpha = alpha), r, base)
                    drawCircle(Color(0xFF263443).copy(alpha = alpha), r, base, style = Stroke(2 * u))
                    drawCircle(accent.copy(alpha = .13f * alpha), r * .80f, base, style = Stroke(u))
                    for (cardinal in listOf(Offset(0f, -1f), Offset(1f, 0f), Offset(0f, 1f), Offset(-1f, 0f))) {
                        drawLine(Color.White.copy(alpha = .18f * alpha), base + cardinal * (r * .84f),
                            base + cardinal * (r * .97f), 2 * u, StrokeCap.Round)
                    }
                    val x = if (placement.id == "LS") snapshot.leftX else snapshot.rightX
                    val y = if (placement.id == "LS") snapshot.leftY else snapshot.rightY
                    val vector = Offset((x - 128) / 128f, -(y - 128) / 128f)
                    val knob = base + vector * 30f * u
                    val active = x != 128 || y != 128
                    if (active) drawCircle(accent.copy(alpha = .12f * alpha), r + 7 * u, base)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF394859), Color(0xFF202C39)), knob - Offset(12 * u, 12 * u), r), r * .58f, knob, alpha = alpha)
                    drawCircle((if (active) accent else Color(0xFF62778A)).copy(alpha = alpha), r * .58f, knob, style = Stroke(2 * u))
                    drawCircle(Color.White.copy(alpha = .10f * alpha), r * .43f, knob, style = Stroke(u))
                    drawCircle(Color.Black.copy(alpha = .28f * alpha), r * .29f, knob + Offset(0f, 2 * u))
                    drawArc(Color.White.copy(alpha = .18f * alpha), 190f, 110f, false,
                        knob - Offset(r * .43f, r * .43f), Size(r * .86f, r * .86f), style = Stroke(2.5f * u, cap = StrokeCap.Round))
                    drawCircle(accent.copy(alpha = (if (active) .9f else .30f) * alpha), 3 * u, knob)
                }
                else -> {
                    val rectangular = placement.id in rectangularIds
                    val fill = if (pressed) ink.copy(alpha = .28f * alpha) else Color(0xFF1B2632).copy(alpha = alpha)
                    val line = ink.copy(alpha = (if (pressed) 1f else if (placement.id in menuControls) .22f else .48f) * alpha)
                    if (pressed) {
                        if (rectangular) drawRoundRect(ink.copy(alpha = .09f * alpha), center - Offset(shape.width / 2 + 5 * u, shape.height / 2 + 5 * u),
                            Size(shape.width + 10 * u, shape.height + 10 * u), CornerRadius(16 * u))
                        else drawCircle(ink.copy(alpha = .12f * alpha), r + 6 * u, center)
                    }
                    if (rectangular) {
                        drawRoundRect(fill, center - Offset(shape.width / 2, shape.height / 2), shape, CornerRadius(13 * u))
                        drawRoundRect(line, center - Offset(shape.width / 2, shape.height / 2), shape, CornerRadius(13 * u), style = Stroke((if (pressed) 2.5f else 1.2f) * u))
                        if (placement.id == "L2" || placement.id == "R2") {
                            val pressure = when {
                                placement.id == "L2" && snapshot.leftTrigger > 0f -> snapshot.leftTrigger
                                placement.id == "R2" && snapshot.rightTrigger > 0f -> snapshot.rightTrigger
                                pressed -> 1f
                                else -> 0f
                            }
                            if (pressure > 0f) {
                                val fillH = (pressure * shape.height - 2f * u).coerceAtLeast(0f)
                                if (fillH > 0f) drawRoundRect(ink.copy(alpha = .45f * alpha),
                                    center + Offset(-shape.width / 2 + 3 * u, shape.height / 2 - fillH - 2f * u),
                                    Size(shape.width - 6 * u, fillH), CornerRadius(10 * u))
                            }
                        }
                        if (placement.id.endsWith("2")) drawRoundRect(ink.copy(alpha = (if (pressed) 1f else .28f) * alpha),
                            center + Offset(-shape.width * .20f, shape.height * .30f), Size(shape.width * .4f, 3 * u), CornerRadius(2 * u))
                    } else {
                        val strokeW = (if (pressed) 2.5f else 1.2f) * u
                        when (buttonShape) {
                            ButtonShape.SQUARE -> {
                                drawRoundRect(Color.Black.copy(alpha = .3f * alpha), center - Offset(r, r) + Offset(0f, 3 * u),
                                    Size(r * 2, r * 2), CornerRadius(r * .38f))
                                drawRoundRect(fill, center - Offset(r, r), Size(r * 2, r * 2), CornerRadius(r * .38f))
                                drawRoundRect(line, center - Offset(r, r), Size(r * 2, r * 2), CornerRadius(r * .38f), style = Stroke(strokeW))
                                drawRoundRect(Color.White.copy(alpha = .12f * alpha), center + Offset(-r * .55f, -r * .72f),
                                    Size(r * 1.1f, 3 * u), CornerRadius(2 * u))
                            }
                            ButtonShape.HEX -> {
                                val hex = hexagonPath(center, r)
                                val hexShadow = hexagonPath(center + Offset(0f, 3 * u), r)
                                drawPath(hexShadow, Color.Black.copy(alpha = .3f * alpha))
                                drawPath(hex, fill)
                                drawPath(hex, line, style = Stroke(strokeW, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                            }
                            ButtonShape.ROUND -> {
                                drawCircle(Color.Black.copy(alpha = .3f * alpha), r, center + Offset(0f, 3 * u))
                                drawCircle(fill, r, center)
                                drawCircle(line, r, center, style = Stroke(strokeW))
                                drawArc(Color.White.copy(alpha = .18f * alpha), 180f, 95f, false,
                                    center - Offset(r * .68f, r * .68f), Size(r * 1.36f, r * 1.36f), style = Stroke(3 * u, cap = StrokeCap.Round))
                            }
                        }
                    }
                    if (placement.id in menuControls) drawControlSymbol(placement.id, center, 12f * u, (if (pressed) Color.White else Color(0xFFB3C2D1)).copy(alpha = alpha))
                    else {
                        val label = when (placement.id) { "L1" -> "LB"; "R1" -> "RB"; "L2" -> "LT"; "R2" -> "RT"; else -> placement.id }
                        paint.textSize = (if (placement.id in faceButtons) 25f else 16f) * u
                        paint.color = android.graphics.Color.WHITE
                        paint.alpha = (alpha * 255).toInt()
                        val textColor = if (pressed) Color.White else if (placement.id in faceButtons) ink else Color(0xFFCCD8E4)
                        paint.color = android.graphics.Color.argb((alpha * 255).toInt(), (textColor.red * 255).toInt(), (textColor.green * 255).toInt(), (textColor.blue * 255).toInt())
                        val labelY = center.y - (if (extraConfig != null) 6f * u else 0f)
                        drawContext.canvas.nativeCanvas.drawText(label, center.x, labelY - (paint.ascent() + paint.descent()) / 2f, paint)
                        if (extraConfig != null) {
                            paint.textSize = 10f * u
                            paint.color = android.graphics.Color.argb((alpha * 200).toInt(), 180, 198, 214)
                            drawContext.canvas.nativeCanvas.drawText(
                                "${extraConfig.target.displayLabel()} · ${extraConfig.mode.name}",
                                center.x, center.y + 13f * u - (paint.ascent() + paint.descent()) / 2f, paint)
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawDpad(center: Offset, r: Float, held: Set<PadButton>, accent: Color, alpha: Float) {
    drawCircle(Color(0xFF060B11).copy(alpha = alpha), r * 1.12f, center)
    drawCircle(Color(0xFF273747).copy(alpha = .65f * alpha), r * 1.12f, center, style = Stroke(r * .015f))
    val a = r * .34f
    val points = listOf(Offset(-a, -r), Offset(a, -r), Offset(a, -a), Offset(r, -a), Offset(r, a), Offset(a, a),
        Offset(a, r), Offset(-a, r), Offset(-a, a), Offset(-r, a), Offset(-r, -a), Offset(-a, -a))
    val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(center.x + p.x, center.y + p.y) else lineTo(center.x + p.x, center.y + p.y) }; close() }
    val shadow = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(center.x + p.x, center.y + p.y + r * .07f) else lineTo(center.x + p.x, center.y + p.y + r * .07f) }; close() }
    drawPath(shadow, Color.Black.copy(alpha = .35f * alpha))
    drawPath(path, Brush.verticalGradient(listOf(Color(0xFF33465C).copy(alpha = alpha), Color(0xFF1D2836).copy(alpha = alpha)), center.y - r, center.y + r))
    drawPath(path, Color(0xFF66798B).copy(alpha = .7f * alpha), style = Stroke(r * .018f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    listOf(PadButton.UP, PadButton.RIGHT, PadButton.DOWN, PadButton.LEFT).forEachIndexed { index, button ->
        rotate(index * 90f, center) {
            if (button in held) drawRoundRect(accent.copy(alpha = .55f * alpha), center + Offset(-a + r * .04f, -r + r * .04f),
                Size(a * 2 - r * .08f, r - a + r * .12f), CornerRadius(r * .08f))
            val y = center.y - r * .68f
            val arrow = Path().apply { moveTo(center.x - r * .105f, y + r * .06f); lineTo(center.x, y - r * .06f); lineTo(center.x + r * .105f, y + r * .06f) }
            drawPath(arrow, (if (button in held) Color.White else Color(0xFFB9C9D8)).copy(alpha = alpha), style = Stroke(r * .035f, cap = StrokeCap.Round))
        }
    }
    drawCircle(Color(0xFF101923).copy(alpha = alpha), r * .17f, center)
    val anyHeld = held.any { it in setOf(PadButton.UP, PadButton.DOWN, PadButton.LEFT, PadButton.RIGHT) }
    drawCircle((if (anyHeld) accent else Color(0xFF5B7185)).copy(alpha = alpha), r * .055f, center)
}

/** Pointy-top hexagon for the optional face-button shape. */
private fun hexagonPath(center: Offset, r: Float): Path {
    val path = Path()
    for (i in 0..5) {
        val angle = Math.toRadians((60.0 * i - 90.0))
        val px = center.x + r * .92f * cos(angle).toFloat()
        val py = center.y + r * .92f * sin(angle).toFloat()
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    return path
}

/** Original vector marks, not font glyphs or third-party controller artwork. */
internal fun DrawScope.drawControlSymbol(id: String, center: Offset, r: Float, color: Color) {
    val stroke = Stroke(r * .15f, cap = StrokeCap.Round)
    when (id) {
        "Start" -> for (i in -1..1) drawLine(color, center + Offset(-r * .7f, i * r * .5f), center + Offset(r * .7f, i * r * .5f), r * .15f, StrokeCap.Round)
        "Share" -> {
            drawRoundRect(color, center + Offset(-r * .75f, -r * .65f), Size(r * 1.1f, r * .9f), CornerRadius(r * .12f), style = stroke)
            drawRoundRect(Color(0xFF1B2632), center + Offset(-r * .20f, -r * .10f), Size(r * 1.1f, r * .9f), CornerRadius(r * .12f))
            drawRoundRect(color, center + Offset(-r * .20f, -r * .10f), Size(r * 1.1f, r * .9f), CornerRadius(r * .12f), style = stroke)
        }
        "Home" -> {
            val roof = Path().apply { moveTo(center.x - r * .8f, center.y); lineTo(center.x, center.y - r * .7f); lineTo(center.x + r * .8f, center.y) }
            drawPath(roof, color, style = stroke)
            drawLine(color, center + Offset(-r * .55f, -r * .05f), center + Offset(-r * .55f, r * .65f), r * .15f, StrokeCap.Round)
            drawLine(color, center + Offset(r * .55f, -r * .05f), center + Offset(r * .55f, r * .65f), r * .15f, StrokeCap.Round)
            drawLine(color, center + Offset(-r * .55f, r * .65f), center + Offset(r * .55f, r * .65f), r * .15f, StrokeCap.Round)
        }
        "Settings" -> {
            drawCircle(color, r * .58f, center, style = Stroke(r * .22f))
            drawCircle(color, r * .14f, center)
            repeat(8) { i -> rotate(i * 45f, center) { drawLine(color, center + Offset(0f, -r * .73f), center + Offset(0f, -r), r * .25f, StrokeCap.Round) } }
        }
    }
}
