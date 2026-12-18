package io.github.unknown27s.dsucontroller

import android.content.SharedPreferences
import io.github.unknown27s.dsucontroller.core.PadButton
import org.json.JSONArray
import org.json.JSONObject

/** Normalized coordinates keep the saved layout independent of screen pixels. */
data class ControlPlacement(
    val id: String,
    val x: Float,
    val y: Float,
    val scale: Float = 1f,
    val visible: Boolean = true,
)

/** How an extra key (E1–E4) drives its assigned DSU button. */
enum class ExtraKeyMode { HOLD, TURBO, TOGGLE }

data class ExtraKeyConfig(
    val target: PadButton,
    val mode: ExtraKeyMode = ExtraKeyMode.HOLD,
)

fun defaultExtraKeys(): Map<String, ExtraKeyConfig> = linkedMapOf(
    "E1" to ExtraKeyConfig(PadButton.A, ExtraKeyMode.HOLD),
    "E2" to ExtraKeyConfig(PadButton.B, ExtraKeyMode.HOLD),
    "E3" to ExtraKeyConfig(PadButton.X, ExtraKeyMode.TURBO),
    "E4" to ExtraKeyConfig(PadButton.Y, ExtraKeyMode.TOGGLE),
)

/** Short human label for a DSU button, e.g. OPTIONS -> "Start". */
internal fun PadButton.displayLabel(): String = when (this) {
    PadButton.OPTIONS -> "Start"
    PadButton.SHARE -> "Share"
    PadButton.L1 -> "LB"
    PadButton.R1 -> "RB"
    PadButton.L2 -> "LT"
    PadButton.R2 -> "RT"
    else -> name
}

object ExtraKeySettings {
    fun load(prefs: SharedPreferences): Map<String, ExtraKeyConfig> = defaultExtraKeys().mapValues { (id, fallback) ->
        val target = runCatching { PadButton.valueOf(prefs.getString("extra_${id}_button", "") ?: "") }.getOrNull() ?: fallback.target
        val mode = runCatching { ExtraKeyMode.valueOf(prefs.getString("extra_${id}_mode", "") ?: "") }.getOrNull() ?: fallback.mode
        ExtraKeyConfig(target, mode)
    }

    fun save(prefs: SharedPreferences, id: String, config: ExtraKeyConfig) {
        prefs.edit()
            .putString("extra_${id}_button", config.target.name)
            .putString("extra_${id}_mode", config.mode.name)
            .apply()
    }
}

/** Versioned, local-only layout persistence. Invalid data falls back to the default layout. */
object LayoutSettings {
    // Control ids that existed before the extra E1–E4 keys were added.
    private val legacyIds = listOf(
        "L2", "L1", "R1", "R2", "Dpad", "Y", "X", "B", "A", "Share", "Home", "Start", "L3", "R3", "LS", "RS",
    )

    fun load(prefs: SharedPreferences): List<ControlPlacement> = decode(runCatching { prefs.getString("layout", null) }.getOrNull())

    internal fun decode(json: String?): List<ControlPlacement> = runCatching {
        val root = JSONObject(json ?: return defaultLayout())
        val version = root.getInt("version")
        require(version in 1..3)
        val entries = root.getJSONArray("controls")
        val legacyDirections = setOf("↑", "←", "→", "↓")
        val expected = when (version) {
            1 -> legacyIds.toSet() - "Dpad" + legacyDirections
            2 -> legacyIds.toSet()
            else -> defaultLayout().map { it.id }.toSet()
        }
        require(entries.length() == expected.size)
        val layout = (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            ControlPlacement(
                item.getString("id"), item.getDouble("x").toFloat(), item.getDouble("y").toFloat(),
                item.getDouble("scale").toFloat(), item.getBoolean("visible"),
            ).also {
                require(it.x.isFinite() && it.x in 0.04f..0.96f)
                require(it.y.isFinite() && it.y in 0.08f..0.92f)
                require(it.scale.isFinite() && it.scale in 0.55f..1.8f)
            }
        }
        require(layout.map { it.id }.toSet() == expected)
        require(layout.map { it.id }.distinct().size == layout.size)
        when (version) {
            1 -> {
                val pads = layout.filter { it.id in legacyDirections }
                val group = ControlPlacement("Dpad", pads.map { it.x }.average().toFloat(), pads.map { it.y }.average().toFloat(),
                    pads.map { it.scale }.average().toFloat(), pads.any { it.visible })
                val converted = (layout.filter { it.id !in legacyDirections } + group).associateBy { it.id }
                defaultLayout().map { converted[it.id] ?: it }
            }
            // Version 2 layouts predate E1–E4: keep every saved position and
            // insert the extra keys at their defaults instead of discarding.
            else -> {
                val byId = layout.associateBy { it.id }
                defaultLayout().map { byId[it.id] ?: it }
            }
        }
    }.getOrElse { defaultLayout() }

    fun save(prefs: SharedPreferences, layout: List<ControlPlacement>) {
        prefs.edit().putString("layout", encode(layout)).apply()
    }

    internal fun encode(layout: List<ControlPlacement>): String {
        val controls = JSONArray()
        layout.forEach {
            controls.put(JSONObject().put("id", it.id).put("x", it.x).put("y", it.y)
                .put("scale", it.scale).put("visible", it.visible))
        }
        return JSONObject().put("version", 3).put("controls", controls).toString()
    }
}
