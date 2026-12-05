package com.ombhrum.fabushi.telegram

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ============================================================================
// Desktop v2.2.5 Flower & Fruit Angora Plush Avatar Engine
// (`crates/openbot_contracts/src/avatar.rs`, `silhouettes.rs`, `plush_felt.rs`,
//  `eyefit.rs`, `clusters_and_editor.rs`, `live_avatar.rs`)
// ============================================================================

const val FNV1A_32_OFFSET_BASIS: UInt = 0x811c9dc5u
const val FNV1A_32_PRIME: UInt = 0x01000193u

const val PLUSH_SILHOUETTE_RAYS: Int = 64
const val PLUSH_RAYON: Double = 100.0
const val PLUSH_DEMI_VIEWBOX: Double = 158.0
const val PLUSH_VIEW_BOX: Double = 316.0
const val PLUSH_BODY_SCALE: Float = 1.15f
const val PLUSH_OPTICAL_BOX_RATIO: Float = 1.28f
const val PLUSH_OPTICAL_OFFSET_RATIO: Float = -0.14f

const val PLUSH_GREY_REF: Double = 0.55
const val PLUSH_TINT_GAMMA: Double = 0.6
const val PLUSH_TINT_SHEEN: Double = 0.08

const val PLUSH_HORIZON_CULL_DEPTH: Double = 0.02
const val PLUSH_HORIZON_FADE_DEPTH: Double = 0.12
const val PLUSH_BLINK_CLOSED_SCALE: Double = 0.06

const val PLUSH_BREATHE_PERIOD_SEC: Double = 2.6
const val PLUSH_SHAKE_SEC: Double = 0.80
const val PLUSH_SHAKE_YAW_DEG: Double = 12.0
const val WORKING_BALLS_CYCLE_MS: Long = 960L

private val PLUSH_CLOSED_EYE_COLOR = Color(0xFF1C1A1D)
private val PLUSH_EYE_PAPER_COLOR = Color(0xFFF9F9F9)
private val PLUSH_NOTIFY_BALL_COLOR = Color(0xFF2496E8)
private val PLUSH_ALERT_DOT_COLOR = Color(0xFFFD2F3B)
private val PLUSH_WORKING_BALL_COLORS = listOf(
    Color(0xFFC6A4E8), // Lilac
    Color(0xFF7AD9B0), // Mint
    Color(0xFFF29BB8), // Pink
)

/**
 * Exact Desktop UTF-16 FNV-1a 32-bit hash (`avatar.rs:34-41`).
 * Does NOT substitute a fallback string on `""` (`fnv1aUtf1632("") == 0x811c9dc5u`, `E03`).
 */
fun fnv1aUtf1632(value: String): UInt {
    var hash = FNV1A_32_OFFSET_BASIS
    for (i in 0 until value.length) {
        hash = hash xor value[i].code.toUInt()
        hash *= FNV1A_32_PRIME
    }
    return hash
}

/** Deterministic non-negative index in `0 until length`, immune to `Int.MIN_VALUE`. */
fun stableIndex(value: String, length: Int): Int {
    require(length > 0) { "length must be > 0" }
    return (fnv1aUtf1632(value).toLong() % length.toLong()).toInt()
}

/** Deterministic animation phase offset in `[0.0, 1.4)` seconds (`avatar.rs`). */
fun avatarAnimationPhase(seed: String): Double =
    (fnv1aUtf1632(seed).toDouble() / 4_294_967_296.0) * 1.4

enum class PlushShapeCategory {
    FLOWER,
    FRUIT,
}

/**
 * All 14 Flower & Fruit silhouettes (`avatar.rs:90-375`).
 * 6 Flowers + 7 Selectable Fruits = 13 picker choices (`SELECTABLE`);
 * `GOUTTE` (Sweet Fig) is internal-only for legacy compatibility (`E03`) and excluded from picker.
 */
enum class PlushShape(
    val wireId: String,
    val semanticAlias: String,
    val category: PlushShapeCategory,
    val selectable: Boolean,
    val labelEn: String,
    val labelZh: String,
    val aliases: Set<String>,
) {
    CERCLE(
        wireId = "cercle",
        semanticAlias = "daisy",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Sunny Daisy",
        labelZh = "太阳花",
        aliases = setOf("cercle", "daisy", "sunny_daisy", "sunny-daisy", "sunflower", "moon", "moon_halo", "halo", "classic", "circle"),
    ),
    GALET(
        wireId = "galet",
        semanticAlias = "lemon",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Sunny Lemon",
        labelZh = "小柠檬",
        aliases = setOf("galet", "lemon", "sunny_lemon", "sunny-lemon", "citrus", "bodhi", "bodhi_leaf", "leaf", "pebble"),
    ),
    SQUIRCLE(
        wireId = "squircle",
        semanticAlias = "blossom",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Cherry Blossom",
        labelZh = "樱花",
        aliases = setOf("squircle", "blossom", "cherry_blossom", "cherry-blossom", "sakura", "soft_lotus"),
    ),
    CAPSULE(
        wireId = "capsule",
        semanticAlias = "persimmon",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Sweet Persimmon",
        labelZh = "甜柿",
        aliases = setOf("capsule", "persimmon", "sweet_persimmon", "tangerine", "ruyi", "ruyi_cloud", "auspicious_cloud", "tablet"),
    ),
    TRIANGLE(
        wireId = "triangle",
        semanticAlias = "peach",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Sweet Peach",
        labelZh = "水蜜桃",
        aliases = setOf("triangle", "peach", "sweet_peach", "mani", "mani_jewel", "jewel", "pearl"),
    ),
    HEXAGONE(
        wireId = "hexagone",
        semanticAlias = "apple",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Crisp Apple",
        labelZh = "苹果",
        aliases = setOf("hexagone", "apple", "crisp_apple", "zenhill", "zen_hill", "hill", "meru", "hex"),
    ),
    NUAGE(
        wireId = "nuage",
        semanticAlias = "clover",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Clover Bloom",
        labelZh = "四叶花",
        aliases = setOf("nuage", "clover", "clover_bloom", "mandarava", "cloud", "blob"),
    ),
    GOUTTE(
        wireId = "goutte",
        semanticAlias = "fig",
        category = PlushShapeCategory.FRUIT,
        selectable = false,
        labelEn = "Sweet Fig",
        labelZh = "无花果",
        aliases = setOf("goutte", "fig", "sweet_fig", "sweet-fig", "dew", "amrita_dew", "teardrop"),
    ),
    CARRE(
        wireId = "carre",
        semanticAlias = "strawberry",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Sweet Berry",
        labelZh = "小草莓",
        aliases = setOf("carre", "strawberry", "sweet_berry", "berry", "lamp", "endless_lamp", "lantern"),
    ),
    LOSANGE(
        wireId = "losange",
        semanticAlias = "lotus",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Lotus Bloom",
        labelZh = "莲花",
        aliases = setOf("losange", "lotus", "lotus_bloom", "spark", "indra_spark", "star", "wedge"),
    ),
    PENTAGONE(
        wireId = "pentagone",
        semanticAlias = "tulip",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Tulip Bloom",
        labelZh = "郁金香",
        aliases = setOf("pentagone", "tulip", "tulip_bloom", "conch", "conch_shell", "shell"),
    ),
    FANTOME(
        wireId = "fantome",
        semanticAlias = "pear",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Cozy Pear",
        labelZh = "甜雪梨",
        aliases = setOf("fantome", "pear", "cozy_pear", "sprout", "bodhi_sprout", "seed"),
    ),
    MEDUSE(
        wireId = "meduse",
        semanticAlias = "bellflower",
        category = PlushShapeCategory.FLOWER,
        selectable = true,
        labelEn = "Bellflower",
        labelZh = "风铃花",
        aliases = setOf("meduse", "bellflower", "bell_flower", "canopy", "cozy_canopy", "parasol"),
    ),
    POULPE(
        wireId = "poulpe",
        semanticAlias = "pomegranate",
        category = PlushShapeCategory.FRUIT,
        selectable = true,
        labelEn = "Pomegranate",
        labelZh = "小石榴",
        aliases = setOf("poulpe", "pomegranate", "birdie", "sweet_birdie", "kalavinka", "bird", "crown"),
    );

    companion object {
        /** The 13 selectable Flower & Fruit shapes shown in customizer (6 Flowers + 7 Fruits). */
        val SELECTABLE: List<PlushShape> = entries.filter { it.selectable }

        val FLOWERS: List<PlushShape> = SELECTABLE.filter { it.category == PlushShapeCategory.FLOWER }

        val FRUITS: List<PlushShape> = SELECTABLE.filter { it.category == PlushShapeCategory.FRUIT }

        private val SEEDED_AVATAR_SILHOUETTES: List<PlushShape> = listOf(
            CERCLE, GALET, SQUIRCLE, CAPSULE, TRIANGLE, HEXAGONE, NUAGE, GOUTTE, CARRE, LOSANGE, PENTAGONE,
        )

        private val SEEDED_SUPPORTED_SILHOUETTES: List<PlushShape> =
            SEEDED_AVATAR_SILHOUETTES.filterNot { it == GOUTTE }

        private val NAMED_SILHOUETTE_REGEX = Regex(":([a-z]+):(?:face|flat):\\d+$")

        fun parseOrNull(raw: String?): PlushShape? {
            val key = raw?.trim()?.lowercase(Locale.ROOT)?.replace('-', '_') ?: return null
            if (key.isEmpty()) return null
            return entries.firstOrNull { shape ->
                shape.wireId == key ||
                    shape.semanticAlias == key ||
                    shape.aliases.any { it.replace('-', '_') == key }
            }
        }

        /**
         * Exact 2-step seeded silhouette selection (`avatar.rs:1111-1123`):
         * 1. Check named suffix regex `:([a-z]+):(?:face|flat):\d+$`.
         * 2. Hash `"$seed:shape" % 11`; if index 7 (`GOUTTE`), remap via `"$seed:shape:replacement" % 10`.
         */
        fun seededFor(seed: String): PlushShape {
            val namedMatch = NAMED_SILHOUETTE_REGEX.find(seed.lowercase(Locale.ROOT))
            if (namedMatch != null) {
                when (namedMatch.groupValues[1]) {
                    "fantome", "pear", "sprout" -> return FANTOME
                    "meduse", "bellflower", "canopy" -> return MEDUSE
                    "poulpe", "pomegranate", "birdie" -> return POULPE
                }
            }
            val initial = SEEDED_AVATAR_SILHOUETTES[stableIndex("$seed:shape", SEEDED_AVATAR_SILHOUETTES.size)]
            return if (initial == GOUTTE) {
                SEEDED_SUPPORTED_SILHOUETTES[stableIndex("$seed:shape:replacement", SEEDED_SUPPORTED_SILHOUETTES.size)]
            } else {
                initial
            }
        }

        fun resolve(raw: String?, seed: String): PlushShape = parseOrNull(raw) ?: seededFor(seed)
    }
}

// Verbatim 64-ray polar profiles from Desktop `silhouettes.rs:438-603`
private val PROFILE_CERCLE_SUNNY_DAISY: FloatArray = FloatArray(64) { i ->
    val unit = floatArrayOf(1.0356f, 1.0339f, 0.999f, 0.9567f, 0.9266f, 0.9567f, 0.999f, 1.0339f)
    unit[i % 8]
}

private val PROFILE_GALET_SUNNY_LEMON: FloatArray = floatArrayOf(
    1.1371f, 1.1139f, 1.0637f, 0.9909f, 0.9184f, 0.8744f, 0.8623f, 0.8403f,
    0.8232f, 0.8362f, 0.8479f, 0.8378f, 0.8239f, 0.8258f, 0.8156f, 0.8023f,
    0.7994f, 0.7969f, 0.7909f, 0.7945f, 0.8118f, 0.8151f, 0.8246f, 0.858f,
    0.8757f, 0.8842f, 0.896f, 0.9141f, 0.9428f, 1.0077f, 1.0899f, 1.1331f,
    1.1508f, 1.1419f, 1.0925f, 1.0123f, 0.929f, 0.8956f, 0.8949f, 0.895f,
    0.8781f, 0.8694f, 0.8588f, 0.8478f, 0.8435f, 0.8396f, 0.8316f, 0.8274f,
    0.8325f, 0.8335f, 0.8325f, 0.8399f, 0.8462f, 0.8527f, 0.8565f, 0.8654f,
    0.8764f, 0.8839f, 0.8952f, 0.9051f, 0.9367f, 1.0045f, 1.0869f, 1.1285f,
)

private val PROFILE_SQUIRCLE_CHERRY_BLOSSOM: FloatArray = floatArrayOf(
    0.9585f, 0.9531f, 0.9128f, 0.858f, 0.8423f, 0.865f, 0.9013f, 0.9357f,
    0.9645f, 1.015f, 1.0467f, 1.0313f, 1.012f, 0.9905f, 0.9515f, 0.9152f,
    0.9286f, 0.958f, 0.9803f, 0.978f, 0.9879f, 1.0152f, 1.0394f, 1.0539f,
    1.0429f, 1.009f, 0.9652f, 0.915f, 0.8943f, 0.9162f, 0.9361f, 0.9492f,
    0.975f, 0.9905f, 0.9957f, 1.0013f, 0.9923f, 0.9745f, 0.9542f, 0.9233f,
    0.8862f, 0.8576f, 0.861f, 0.8947f, 0.9379f, 0.9704f, 0.9852f, 0.9946f,
    0.9987f, 0.9951f, 0.977f, 0.9512f, 0.9103f, 0.8613f, 0.8365f, 0.8517f,
    0.8864f, 0.9275f, 0.9494f, 0.9627f, 0.9833f, 0.9868f, 0.978f, 0.9625f,
)

private val PROFILE_CAPSULE_SWEET_PERSIMMON: FloatArray = floatArrayOf(
    1.0063f, 1.0201f, 1.0307f, 1.0198f, 1.0158f, 0.9968f, 0.9804f, 0.9712f,
    0.9705f, 0.9763f, 0.9745f, 0.967f, 0.9564f, 0.9594f, 0.9525f, 0.9148f,
    0.9064f, 0.9008f, 0.8944f, 0.9076f, 0.9364f, 0.9547f, 0.9824f, 1.011f,
    1.0203f, 1.0368f, 1.0403f, 1.0446f, 1.0508f, 1.0244f, 1.0075f, 1.012f,
    0.9981f, 0.9611f, 0.9315f, 0.9058f, 0.8829f, 0.8464f, 0.8172f, 0.818f,
    0.852f, 0.8769f, 0.8764f, 0.8646f, 0.8462f, 0.8461f, 0.8808f, 0.92f,
    0.9486f, 0.932f, 0.8825f, 0.8466f, 0.8516f, 0.8792f, 0.8949f, 0.9037f,
    0.8893f, 0.8548f, 0.842f, 0.8641f, 0.8934f, 0.9225f, 0.9597f, 0.9845f,
)

private val PROFILE_TRIANGLE_SWEET_PEACH: FloatArray = floatArrayOf(
    0.9914f, 1.007f, 1.0158f, 1.0159f, 1.0107f, 1.0134f, 1.0138f, 1.0156f,
    1.0165f, 1.0268f, 1.0509f, 1.0558f, 1.0263f, 0.9969f, 0.9738f, 0.9639f,
    0.967f, 0.9589f, 0.9602f, 0.9792f, 0.9853f, 0.9959f, 1.0079f, 1.0428f,
    1.0518f, 1.0516f, 1.0714f, 1.0667f, 1.0575f, 1.0451f, 1.0282f, 1.0133f,
    0.9979f, 0.9676f, 0.9383f, 0.9171f, 0.9006f, 0.8883f, 0.8673f, 0.8434f,
    0.8323f, 0.8287f, 0.8181f, 0.8178f, 0.8472f, 0.8894f, 0.9336f, 0.9685f,
    0.986f, 0.9731f, 0.9403f, 0.8908f, 0.8507f, 0.8323f, 0.8224f, 0.8231f,
    0.8346f, 0.8522f, 0.8705f, 0.8855f, 0.902f, 0.9221f, 0.9466f, 0.9727f,
)

private val PROFILE_HEXAGONE_CRISP_APPLE: FloatArray = floatArrayOf(
    0.998f, 0.9988f, 0.9874f, 0.9832f, 0.9679f, 0.9517f, 0.9592f, 0.9675f,
    0.9818f, 1.0036f, 1.0381f, 1.0495f, 1.0316f, 1.0149f, 1.0003f, 0.99f,
    0.9889f, 0.9863f, 0.9825f, 0.9854f, 0.9972f, 1.0063f, 1.0363f, 1.0509f,
    1.0535f, 1.0545f, 1.0255f, 1.0207f, 1.0293f, 1.0251f, 1.0166f, 1.0258f,
    1.0117f, 0.9932f, 0.9875f, 0.9809f, 0.9642f, 0.9427f, 0.9171f, 0.8934f,
    0.8627f, 0.8232f, 0.7826f, 0.7466f, 0.7063f, 0.68f, 0.6962f, 0.8031f,
    0.9474f, 1.0057f, 0.9504f, 0.8114f, 0.731f, 0.7436f, 0.782f, 0.8186f,
    0.8588f, 0.8923f, 0.9085f, 0.9322f, 0.9518f, 0.9654f, 0.9738f, 0.9854f,
)

private val PROFILE_NUAGE_CLOVER_BLOOM: FloatArray = floatArrayOf(
    0.808f, 0.8269f, 0.8621f, 0.8829f, 0.9085f, 0.9344f, 0.9633f, 0.9825f,
    0.9949f, 1.0121f, 1.0046f, 0.9873f, 0.9579f, 0.9099f, 0.8598f, 0.819f,
    0.8288f, 0.8461f, 0.8776f, 0.913f, 0.9438f, 0.9755f, 0.9965f, 1.0223f,
    1.0155f, 1.0043f, 0.9887f, 0.984f, 0.9486f, 0.9013f, 0.8534f, 0.8004f,
    0.7837f, 0.8028f, 0.8397f, 0.8932f, 0.9329f, 0.9507f, 0.9683f, 0.9912f,
    1.0093f, 1.0156f, 1.0136f, 0.9962f, 0.9763f, 0.9531f, 0.9027f, 0.8453f,
    0.815f, 0.8306f, 0.8785f, 0.9304f, 0.9713f, 1.0035f, 1.0278f, 1.0349f,
    1.0275f, 1.0175f, 1.0033f, 0.98f, 0.9468f, 0.9013f, 0.853f, 0.8199f,
)

private val PROFILE_GOUTTE_SWEET_FIG: FloatArray = floatArrayOf(
    0.7732f, 0.7895f, 0.806f, 0.8249f, 0.8286f, 0.8396f, 0.8547f, 0.8752f,
    0.9138f, 0.9608f, 0.998f, 1.0308f, 1.048f, 1.0637f, 1.0584f, 1.044f,
    1.0364f, 1.0235f, 0.9973f, 1.0f, 0.9932f, 0.974f, 0.9643f, 0.9643f,
    0.942f, 0.9108f, 0.892f, 0.8713f, 0.847f, 0.8162f, 0.796f, 0.7709f,
    0.7317f, 0.6977f, 0.6717f, 0.6552f, 0.6343f, 0.6247f, 0.6204f, 0.6062f,
    0.5954f, 0.5982f, 0.6085f, 0.637f, 0.7055f, 0.8242f, 0.958f, 1.0363f,
    1.063f, 1.0583f, 0.9996f, 0.886f, 0.7659f, 0.6799f, 0.6421f, 0.6259f,
    0.6199f, 0.6271f, 0.6354f, 0.6501f, 0.6681f, 0.6961f, 0.7166f, 0.7387f,
)

private val PROFILE_CARRE_SWEET_BERRY: FloatArray = floatArrayOf(
    0.9459f, 0.9576f, 0.944f, 0.9148f, 0.9034f, 0.8658f, 0.8288f, 0.8131f,
    0.8107f, 0.8186f, 0.8344f, 0.8833f, 0.9365f, 0.9741f, 0.9888f, 1.0087f,
    1.0165f, 0.978f, 0.9452f, 0.9198f, 0.9006f, 0.8861f, 0.8624f, 0.8444f,
    0.8423f, 0.8632f, 0.8876f, 0.9009f, 0.9102f, 0.924f, 0.9328f, 0.9421f,
    0.9456f, 0.944f, 0.9241f, 0.9094f, 0.8997f, 0.905f, 0.9203f, 0.9286f,
    0.9217f, 0.9084f, 0.8883f, 0.8631f, 0.8445f, 0.8351f, 0.8897f, 0.9866f,
    1.021f, 0.9783f, 0.8843f, 0.8206f, 0.8277f, 0.8595f, 0.8936f, 0.9144f,
    0.9244f, 0.93f, 0.9207f, 0.9141f, 0.913f, 0.9099f, 0.916f, 0.9264f,
)

private val PROFILE_LOSANGE_LOTUS_BLOOM: FloatArray = floatArrayOf(
    0.9368f, 0.9497f, 0.9656f, 0.9781f, 0.9896f, 0.9863f, 0.9867f, 1.0f,
    0.988f, 0.9587f, 0.9379f, 0.9335f, 0.9586f, 1.0077f, 1.0429f, 1.0377f,
    1.0023f, 0.9717f, 0.9475f, 0.9184f, 0.9047f, 0.9173f, 0.9409f, 0.966f,
    0.9851f, 0.9924f, 1.0221f, 1.0476f, 1.048f, 1.0026f, 0.9401f, 0.893f,
    0.877f, 0.8976f, 0.9302f, 0.9559f, 0.9841f, 0.9981f, 0.9966f, 0.9947f,
    0.9775f, 0.9471f, 0.9123f, 0.8916f, 0.9115f, 0.9589f, 1.0045f, 1.0303f,
    1.0343f, 1.0303f, 1.009f, 0.9782f, 0.9379f, 0.9105f, 0.9365f, 0.9773f,
    0.9987f, 1.0129f, 1.0259f, 1.031f, 1.0108f, 0.9813f, 0.9544f, 0.9313f,
)

private val PROFILE_PENTAGONE_TULIP_BLOOM: FloatArray = floatArrayOf(
    0.9375f, 0.9379f, 0.9383f, 0.944f, 0.9283f, 0.9132f, 0.9172f, 0.9412f,
    0.9548f, 0.9652f, 0.9858f, 0.9846f, 0.9698f, 0.9717f, 0.9729f, 0.9671f,
    0.9668f, 0.9438f, 0.9318f, 0.9576f, 0.9777f, 0.9836f, 0.9939f, 1.0054f,
    1.0069f, 1.012f, 1.0063f, 0.9844f, 0.975f, 0.9635f, 0.9453f, 0.9177f,
    0.9008f, 0.8994f, 0.9005f, 0.8866f, 0.8803f, 0.8796f, 0.891f, 0.9108f,
    0.9138f, 0.9198f, 0.9306f, 0.9217f, 0.8822f, 0.8528f, 0.8927f, 0.9521f,
    0.9887f, 0.9724f, 0.8907f, 0.8438f, 0.8885f, 0.924f, 0.9269f, 0.923f,
    0.9194f, 0.9096f, 0.8938f, 0.8816f, 0.8803f, 0.8804f, 0.8806f, 0.9096f,
)

private val PROFILE_FANTOME_COZY_PEAR: FloatArray = floatArrayOf(
    0.7814f, 0.7987f, 0.8123f, 0.8404f, 0.8563f, 0.8595f, 0.8741f, 0.9068f,
    0.957f, 1.0231f, 1.0602f, 1.0776f, 1.0933f, 1.101f, 1.091f, 1.0838f,
    1.07f, 1.0476f, 1.03f, 1.0234f, 1.0066f, 0.9819f, 0.9744f, 0.9561f,
    0.942f, 0.9303f, 0.9157f, 0.8866f, 0.8454f, 0.8276f, 0.801f, 0.757f,
    0.7234f, 0.7077f, 0.6875f, 0.66f, 0.6587f, 0.6501f, 0.6388f, 0.6496f,
    0.6728f, 0.6919f, 0.717f, 0.7516f, 0.7836f, 0.8144f, 0.8525f, 0.9138f,
    1.0293f, 1.0968f, 1.0456f, 0.9208f, 0.8345f, 0.7964f, 0.7735f, 0.7498f,
    0.7225f, 0.7045f, 0.6933f, 0.6871f, 0.6944f, 0.7161f, 0.74f, 0.7565f,
)

private val PROFILE_MEDUSE_BELLFLOWER: FloatArray = floatArrayOf(
    0.9926f, 1.0f, 1.0226f, 1.0628f, 1.0875f, 1.0837f, 1.077f, 1.072f,
    1.031f, 0.9658f, 0.8917f, 0.8367f, 0.8291f, 0.8352f, 0.8481f, 0.8553f,
    0.8411f, 0.8239f, 0.7909f, 0.7522f, 0.7521f, 0.7915f, 0.8414f, 0.941f,
    1.0323f, 1.0914f, 1.1147f, 1.1113f, 1.107f, 1.0627f, 1.0039f, 0.9644f,
    0.9365f, 0.9196f, 0.9091f, 0.9045f, 0.9002f, 0.8855f, 0.8732f, 0.868f,
    0.8581f, 0.8565f, 0.8615f, 0.8685f, 0.8645f, 0.8572f, 0.8624f, 0.8777f,
    0.8772f, 0.879f, 0.8748f, 0.8716f, 0.8706f, 0.8771f, 0.886f, 0.892f,
    0.8944f, 0.9019f, 0.9019f, 0.9132f, 0.9251f, 0.9306f, 0.9447f, 0.9717f,
)

private val PROFILE_POULPE_POMEGRANATE: FloatArray = floatArrayOf(
    0.9095f, 0.9237f, 0.9283f, 0.9306f, 0.9361f, 0.942f, 0.949f, 0.9742f,
    1.0102f, 1.0416f, 1.0642f, 1.0654f, 1.0689f, 1.0773f, 1.0783f, 1.0572f,
    1.0388f, 1.0354f, 1.0263f, 1.0286f, 1.039f, 1.0373f, 1.0407f, 1.0533f,
    1.0605f, 1.0393f, 1.0063f, 1.0027f, 0.9836f, 0.9518f, 0.9315f, 0.9155f,
    0.8945f, 0.8652f, 0.8425f, 0.8239f, 0.795f, 0.7724f, 0.7566f, 0.7456f,
    0.7396f, 0.7603f, 0.8773f, 1.0147f, 1.0789f, 1.0452f, 0.9789f, 1.0231f,
    1.0656f, 1.0377f, 1.006f, 1.057f, 1.0858f, 1.0205f, 0.875f, 0.7544f,
    0.7283f, 0.7383f, 0.7516f, 0.7669f, 0.7873f, 0.8053f, 0.8265f, 0.8651f,
)

fun plushRadiiFor(shape: PlushShape): FloatArray = when (shape) {
    PlushShape.CERCLE -> PROFILE_CERCLE_SUNNY_DAISY
    PlushShape.GALET -> PROFILE_GALET_SUNNY_LEMON
    PlushShape.SQUIRCLE -> PROFILE_SQUIRCLE_CHERRY_BLOSSOM
    PlushShape.CAPSULE -> PROFILE_CAPSULE_SWEET_PERSIMMON
    PlushShape.TRIANGLE -> PROFILE_TRIANGLE_SWEET_PEACH
    PlushShape.HEXAGONE -> PROFILE_HEXAGONE_CRISP_APPLE
    PlushShape.NUAGE -> PROFILE_NUAGE_CLOVER_BLOOM
    PlushShape.GOUTTE -> PROFILE_GOUTTE_SWEET_FIG
    PlushShape.CARRE -> PROFILE_CARRE_SWEET_BERRY
    PlushShape.LOSANGE -> PROFILE_LOSANGE_LOTUS_BLOOM
    PlushShape.PENTAGONE -> PROFILE_PENTAGONE_TULIP_BLOOM
    PlushShape.FANTOME -> PROFILE_FANTOME_COZY_PEAR
    PlushShape.MEDUSE -> PROFILE_MEDUSE_BELLFLOWER
    PlushShape.POULPE -> PROFILE_POULPE_POMEGRANATE
}

@Immutable
data class PlushPoint(val x: Float, val y: Float)

/**
 * Pure-JVM 64-ray polar vertex generator in canonical `[-158, 158]` viewbox space (`silhouettes.rs`).
 * Guarantees 64 finite vertices with zero `NaN`/`Infinity`.
 */
fun computePlushPolarVertices(
    shape: PlushShape,
    bodyScale: Float = PLUSH_BODY_SCALE,
): List<PlushPoint> {
    val radii = plushRadiiFor(shape)
    val safeScale = if (bodyScale.isFinite() && bodyScale > 0f) bodyScale else PLUSH_BODY_SCALE
    return List(PLUSH_SILHOUETTE_RAYS) { i ->
        val theta = (2.0 * PI * i.toDouble()) / PLUSH_SILHOUETTE_RAYS.toDouble()
        val r = radii[i].toDouble() * PLUSH_RAYON * safeScale.toDouble()
        PlushPoint(
            x = (r * cos(theta)).toFloat(),
            y = (r * sin(theta)).toFloat(),
        )
    }
}

private fun buildCatmullRomPlushPath(
    vertices: List<PlushPoint>,
    centerX: Float,
    centerY: Float,
    pixelPerViewUnit: Float,
    extraScale: Float = 1f,
): Path {
    val n = vertices.size
    val path = Path()
    if (n < 3) return path
    fun px(p: PlushPoint): Float = centerX + p.x * pixelPerViewUnit * extraScale
    fun py(p: PlushPoint): Float = centerY + p.y * pixelPerViewUnit * extraScale

    val first = vertices[0]
    path.moveTo(px(first), py(first))
    for (r in 0 until n) {
        val a = vertices[(r + n - 1) % n]
        val o = vertices[r]
        val s = vertices[(r + 1) % n]
        val c = vertices[(r + 2) % n]
        val c1x = px(o) + (px(s) - px(a)) / 6f
        val c1y = py(o) + (py(s) - py(a)) / 6f
        val c2x = px(s) - (px(c) - px(o)) / 6f
        val c2y = py(s) - (py(c) - py(o)) / 6f
        path.cubicTo(c1x, c1y, c2x, c2y, px(s), py(s))
    }
    path.close()
    return path
}

// ============================================================================
// 17+Auto Color Choices & Nearest Hue Solver (`avatar.rs:798-1091`)
// ============================================================================

@Immutable
data class PlushColorChoice(
    val id: String,
    val labelEn: String,
    val labelZh: String,
    val hex: String,
    val argb: Long,
    val hueDeg: Int?, // null for neutral grey
)

val AVATAR_COLOR_CHOICES: List<PlushColorChoice> = listOf(
    PlushColorChoice("red", "Red", "绯红", "#e8483f", 0xFFE8483FL, 0),
    PlushColorChoice("orange", "Orange", "暖橙", "#f08a24", 0xFFF08A24L, 30),
    PlushColorChoice("yellow", "Yellow", "明黄", "#f0b429", 0xFFF0B429L, 55),
    PlushColorChoice("lime", "Lime", "青柠", "#8ece34", 0xFF8ECE34L, 100),
    PlushColorChoice("green", "Green", "翠绿", "#3ecf8e", 0xFF3ECF8EL, 150),
    PlushColorChoice("cyan", "Cyan", "青碧", "#2fbfa0", 0xFF2FBFA0L, 185),
    PlushColorChoice("sky", "Sky", "天蓝", "#38bdf8", 0xFF38BDF8L, 185),
    PlushColorChoice("blue", "Blue", "晴蓝", "#3b93f0", 0xFF3B93F0L, 215),
    PlushColorChoice("navy", "Navy", "藏青", "#34479c", 0xFF34479CL, 215),
    PlushColorChoice("indigo", "Indigo", "靛紫", "#5d67ee", 0xFF5D67EEL, 245),
    PlushColorChoice("violet", "Violet", "紫罗兰", "#8b5cf6", 0xFF8B5CF6L, 280),
    PlushColorChoice("magenta", "Magenta", "洋红", "#e152b0", 0xFFE152B0L, 320),
    PlushColorChoice("pink", "Pink", "樱粉", "#f27ba5", 0xFFF27BA5L, 320),
    PlushColorChoice("wine", "Wine", "酒红", "#a8324e", 0xFFA8324EL, 0),
    PlushColorChoice("brown", "Brown", "焦糖", "#8b5e3c", 0xFF8B5E3CL, 30),
    PlushColorChoice("sand", "Sand", "沙金", "#d6b98c", 0xFFD6B98CL, 30),
    PlushColorChoice("grey", "Grey", "柔灰", "#a3a3a3", 0xFFA3A3A3L, null),
)

/** 8 vibrant server automatic hues (`avatar.rs:1129-1131`). */
val AUTOMATIC_PLUSH_COLORS: List<PlushColorChoice> = listOf(
    AVATAR_COLOR_CHOICES[0],  // red
    AVATAR_COLOR_CHOICES[1],  // orange
    AVATAR_COLOR_CHOICES[2],  // yellow
    AVATAR_COLOR_CHOICES[4],  // green
    AVATAR_COLOR_CHOICES[5],  // cyan
    AVATAR_COLOR_CHOICES[7],  // blue
    AVATAR_COLOR_CHOICES[10], // violet
    AVATAR_COLOR_CHOICES[11], // magenta
)

private val HUE_TARGETS: List<Pair<String, Double>> = listOf(
    "red" to 0.0,
    "orange" to 30.0,
    "yellow" to 55.0,
    "lime" to 100.0,
    "green" to 150.0,
    "cyan" to 185.0,
    "blue" to 215.0,
    "indigo" to 245.0,
    "violet" to 280.0,
    "magenta" to 320.0,
)

fun automaticPlushColor(seed: String): PlushColorChoice =
    AUTOMATIC_PLUSH_COLORS[stableIndex("$seed:color", AUTOMATIC_PLUSH_COLORS.size)]

private val STRICT_6_HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")

/**
 * Exact Desktop `nearest_avatar_hue(hex)` (`avatar.rs:1050-1091`).
 * Strictly requires `#RRGGBB` (rejecting signed hex & 8-digit hex); returns `null` for neutral saturation (`S < 0.15`).
 */
fun nearestAvatarHue(hex: String): String? {
    val clean = hex.trim()
    if (!STRICT_6_HEX_COLOR_REGEX.matches(clean)) return null
    val color = parsePlushHexOrNull(clean) ?: return null
    val r = color.red.toDouble()
    val g = color.green.toDouble()
    val b = color.blue.toDouble()
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2.0
    val s = if (delta <= 1e-6) 0.0 else delta / (1.0 - abs(2.0 * l - 1.0))
    if (s < 0.15) return null
    var hue = when {
        delta <= 1e-6 -> 0.0
        maxC == r -> 60.0 * (((g - b) / delta) % 6.0)
        maxC == g -> 60.0 * (((b - r) / delta) + 2.0)
        else -> 60.0 * (((r - g) / delta) + 4.0)
    }
    if (hue < 0.0) hue += 360.0
    return HUE_TARGETS.minByOrNull { (_, target) ->
        val diff = abs(hue - target)
        min(diff, 360.0 - diff)
    }?.first
}

internal fun parsePlushHexOrNull(raw: String?): Color? {
    val clean = raw?.trim()?.removePrefix("#") ?: return null
    if (clean.isEmpty() || !clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return null
    }
    if (clean.length == 6) {
        val rgb = clean.toLongOrNull(16) ?: return null
        return Color((0xFF000000L or rgb).toInt())
    }
    if (clean.length == 8) {
        val r = clean.substring(0, 2).toInt(16)
        val g = clean.substring(2, 4).toInt(16)
        val b = clean.substring(4, 6).toInt(16)
        val a = clean.substring(6, 8).toInt(16)
        return Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = a / 255f)
    }
    return null
}

fun resolvePlushInkColor(raw: String?, seed: String): Color {
    val key = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (key.isEmpty() || key == "auto") {
        return Color(automaticPlushColor(seed).argb)
    }
    AVATAR_COLOR_CHOICES.firstOrNull { it.id == key }?.let { return Color(it.argb) }
    when (key) {
        "black", "encre" -> return Color(0xFF0A0A0C)
        "creme", "cream" -> return Color(0xFFF1EFE9)
        "gray", "neutral", "default" -> return Color(0xFFA3A3A3)
        "purple" -> return Color(0xFF8B5CF6)
        "rose" -> return Color(0xFFE152B0)
        "rouge" -> return Color(0xFFE8483F)
        "ambre" -> return Color(0xFFF0B429)
        "vert" -> return Color(0xFF3ECF8E)
        "turquoise" -> return Color(0xFF2FBFA0)
        "bleu" -> return Color(0xFF3B93F0)
    }
    parsePlushHexOrNull(key)?.let { return it }
    return Color(automaticPlushColor(seed).argb)
}

// ============================================================================
// 16 Eye Expressions (`avatar.rs:409-474`, `eyefit.rs:120-286`)
// ============================================================================

@Immutable
data class PlushEyeSpec(
    val w: Double,
    val h: Double,
    val tiltDeg: Double,
    val open: Double,
)

enum class PlushExpression(
    val wireId: String,
    val labelEn: String,
    val labelZh: String,
    val yawDeg: Double,
    val pitchDeg: Double,
    val rollDeg: Double,
    val splitDeg: Double,
    val leftEye: PlushEyeSpec,
    val rightEye: PlushEyeSpec,
) {
    NEUTRE("neutre", "Neutral", "平静", 28.49, 28.62, -13.0, 15.46, PlushEyeSpec(0.186, 0.412, 0.0, 1.0), PlushEyeSpec(0.186, 0.412, 0.0, 1.0)),
    ATTENTIF("attentif", "Attentive", "专注", 4.0, 5.0, -4.0, 16.0, PlushEyeSpec(0.21, 0.44, 0.0, 1.0), PlushEyeSpec(0.21, 0.44, 0.0, 1.0)),
    SURPRIS("surpris", "Surprised", "惊讶", 3.0, -3.0, 0.0, 19.0, PlushEyeSpec(0.45, 0.47, 0.0, 1.0), PlushEyeSpec(0.45, 0.47, 0.0, 1.0)),
    EXCITE("excite", "Excited", "雀跃", 6.0, -14.0, 0.0, 19.5, PlushEyeSpec(0.40, 0.56, -10.0, 1.0), PlushEyeSpec(0.40, 0.56, 10.0, 1.0)),
    HEUREUX("heureux", "Happy", "开心", 5.0, 9.0, 0.0, 17.0, PlushEyeSpec(0.27, 0.17, 14.0, 1.0), PlushEyeSpec(0.27, 0.17, -14.0, 1.0)),
    HILARE("hilare", "Laughing", "大笑", 4.0, 14.0, 0.0, 18.0, PlushEyeSpec(0.34, 0.13, 20.0, 1.0), PlushEyeSpec(0.34, 0.13, -20.0, 1.0)),
    COLERE("colere", "Fierce", "认真", 3.0, 7.0, 0.0, 17.0, PlushEyeSpec(0.34, 0.15, 30.0, 1.0), PlushEyeSpec(0.34, 0.15, -30.0, 1.0)),
    TRISTE("triste", "Sad", "难过", 3.0, -13.0, 0.0, 16.0, PlushEyeSpec(0.22, 0.40, -28.0, 1.0), PlushEyeSpec(0.22, 0.40, 28.0, 1.0)),
    EFFRAYE("effraye", "Wide", "惊慌", 2.0, -20.0, 0.0, 20.5, PlushEyeSpec(0.40, 0.60, 0.0, 1.0), PlushEyeSpec(0.40, 0.60, 0.0, 1.0)),
    MEFIANT("mefiant", "Skeptical", "思考", 12.0, 6.0, -6.0, 16.0, PlushEyeSpec(0.21, 0.40, 0.0, 1.0), PlushEyeSpec(0.22, 0.15, 0.0, 1.0)),
    CONFUS("confus", "Confused", "困惑", -14.0, 3.0, 8.0, 16.5, PlushEyeSpec(0.20, 0.44, -18.0, 1.0), PlushEyeSpec(0.28, 0.17, 14.0, 1.0)),
    CURIEUX("curieux", "Curious", "好奇", 16.0, -9.0, -15.0, 16.5, PlushEyeSpec(0.24, 0.46, -8.0, 1.0), PlushEyeSpec(0.20, 0.38, -8.0, 1.0)),
    FIER("fier", "Proud", "得意", 5.0, 17.0, 0.0, 17.0, PlushEyeSpec(0.30, 0.15, 18.0, 1.0), PlushEyeSpec(0.30, 0.15, -18.0, 1.0)),
    TIMIDE("timide", "Shy", "害羞", -19.0, -14.0, -7.0, 14.0, PlushEyeSpec(0.17, 0.30, 0.0, 1.0), PlushEyeSpec(0.17, 0.30, 0.0, 1.0)),
    BLASE("blase", "Chill", "淡定", -22.0, 2.0, 0.0, 16.0, PlushEyeSpec(0.30, 0.12, 0.0, 1.0), PlushEyeSpec(0.30, 0.12, 0.0, 1.0)),
    SOMNOLENT("somnolent", "Sleepy", "困倦", 6.0, -9.0, -3.0, 16.0, PlushEyeSpec(0.20, 0.42, 0.0, 0.42), PlushEyeSpec(0.20, 0.42, 0.0, 0.42));

    companion object {
        fun parseOrNull(raw: String?): PlushExpression? {
            val key = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            if (key.isEmpty()) return null
            return entries.firstOrNull { it.wireId == key || it.labelEn.equals(key, ignoreCase = true) }
        }

        fun seededFor(seed: String): PlushExpression =
            entries[stableIndex("$seed:expression", entries.size)]

        fun resolve(raw: String?, seed: String): PlushExpression = parseOrNull(raw) ?: seededFor(seed)
    }
}

/**
 * Deterministic working-state expression cycle (`avatar.rs:1390-1407`):
 * Starts at `ATTENTIF` on step 0, and each subsequent tick selects among the remaining 15
 * expressions so adjacent steps NEVER repeat.
 */
fun workingExpressionForStep(
    seed: String,
    step: Int,
    current: PlushExpression = PlushExpression.ATTENTIF,
): PlushExpression {
    if (step <= 0) return PlushExpression.ATTENTIF
    val others = PlushExpression.entries.filter { it != current }
    return others[stableIndex("$seed:working:$step", others.size)]
}

// ============================================================================
// 7 Plush States & 4 Cutout Ring Kinds (`R11`, `clusters_and_editor.rs`)
// ============================================================================

enum class PlushState {
    IDLE,
    THINKING,
    WORKING,
    FAILED,
    WAITING,
    ASLEEP,
    ALERT;

    companion object {
        fun fromBotExecutionState(executionState: String?, failed: Boolean = false): PlushState {
            if (failed) return FAILED
            return when (executionState?.trim()?.lowercase(Locale.ROOT).orEmpty()) {
                "thinking" -> THINKING
                "tool", "running_tool", "writing", "working", "running", "routine_running" -> WORKING
                "awaiting_approval", "waiting", "watching", "needs_action", "blocked" -> WAITING
                "sleeping", "active_sleep" -> ASLEEP
                "failed", "error" -> FAILED
                "alert", "anomaly_detected" -> ALERT
                else -> IDLE
            }
        }
    }
}

enum class SidebarPlushRingKind(val darkColor: Color, val lightColor: Color) {
    DEFAULT(Color(0xFF1A1A1A), Color(0xFFF5F5F6)),
    RAISED(Color(0xFF212121), Color(0xFFFFFFFF)),
    HOVER(Color(0xFF242424), Color(0xFFF0F0F2)),
    SELECTED(Color(0xFF2A2A2A), Color(0xFFE4E4E7));

    fun resolveColor(isDark: Boolean): Color = if (isDark) darkColor else lightColor
}

// ============================================================================
// Silky Angora Felt Shading Math & 3D Eye Projection (`plush_felt.rs`, `eyefit.rs`)
// ============================================================================

internal fun srgbToLinear(c: Double): Double {
    val clamped = c.coerceIn(0.0, 1.0)
    return if (clamped <= 0.04045) clamped / 12.92 else ((clamped + 0.055) / 1.055).pow(2.4)
}

internal fun linearToSrgb(c: Double): Double {
    val clamped = c.coerceIn(0.0, 1.0)
    return if (clamped <= 0.0031308) 12.92 * clamped else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
}

/**
 * Exact Desktop `tintRamp` sRGB↔Linear felt shading (`plush_felt.rs:499-521`).
 */
fun plushFeltTintRamp(ink: Color, grey: Double): Color {
    val g = grey.coerceIn(0.0, 1.0)
    val light = (srgbToLinear(g) / srgbToLinear(PLUSH_GREY_REF)).pow(PLUSH_TINT_GAMMA)
    val sheenBase = max(0.0, (g - PLUSH_GREY_REF) / (1.0 - PLUSH_GREY_REF))
    val sheen = PLUSH_TINT_SHEEN * sheenBase * sheenBase
    fun channel(srgb: Float): Float {
        val lin = srgbToLinear(srgb.toDouble())
        val lit = min(1.0, lin * light)
        val withSheen = lit + (1.0 - lit) * sheen
        return linearToSrgb(withSheen).toFloat().coerceIn(0f, 1f)
    }
    return Color(
        red = channel(ink.red),
        green = channel(ink.green),
        blue = channel(ink.blue),
        alpha = ink.alpha,
    )
}

/** `smallSizeEyeScale(sizeDp)`: `1.30` at `<=18dp`, linear down to `1.0` at `>=36dp`. */
fun smallSizeEyeScale(sizeDp: Float): Float {
    if (!sizeDp.isFinite()) return 1.0f
    return when {
        sizeDp <= 18f -> 1.30f
        sizeDp >= 36f -> 1.0f
        else -> 1.30f - ((sizeDp - 18f) / 18f) * 0.30f
    }
}

/** Damped head-shake angle in degrees for `PlushState.FAILED` (`12°` over `0.80s`). */
fun plushFailedShakeDeg(elapsedSec: Double): Double {
    if (!elapsedSec.isFinite() || elapsedSec <= 0.0 || elapsedSec >= PLUSH_SHAKE_SEC) return 0.0
    return PLUSH_SHAKE_YAW_DEG * sin(2.0 * PI * elapsedSec / PLUSH_SHAKE_SEC) *
        sin(PI * elapsedSec / PLUSH_SHAKE_SEC)
}

private data class Vec3(val x: Double, val y: Double, val z: Double)

private fun rotPair(a: Vec3, b: Vec3, deg: Double): Pair<Vec3, Vec3> {
    val rad = deg * PI / 180.0
    val c = cos(rad)
    val s = sin(rad)
    return Pair(
        Vec3(a.x * c + b.x * s, a.y * c + b.y * s, a.z * c + b.z * s),
        Vec3(-a.x * s + b.x * c, -a.y * s + b.y * c, -a.z * s + b.z * c),
    )
}

@Immutable
data class ProjectedPlushEye(
    val x: Float,
    val y: Float,
    val depth: Float,
    val alpha: Float,
    val rx: Float,
    val ry: Float,
    val tiltDeg: Float,
)

/**
 * 3D spherical eye projection (`eyefit.rs:341-452`).
 * Rotates basis `(r=[0,0,1], i=[1,0,0], a=[0,1,0])` by yaw `(r,i)`, pitch `(a,r)`, roll `(i,a)`,
 * then projects left (`-split`) and right (`+split`) eyes onto the front hemisphere.
 */
fun projectPlushEyes3d(
    expression: PlushExpression,
    yawOverrideDeg: Double? = null,
    pitchOverrideDeg: Double? = null,
    rollOverrideDeg: Double? = null,
    sizeDp: Float = 44f,
): Pair<ProjectedPlushEye?, ProjectedPlushEye?> {
    val yaw = yawOverrideDeg?.takeIf { it.isFinite() } ?: expression.yawDeg
    val pitch = pitchOverrideDeg?.takeIf { it.isFinite() } ?: expression.pitchDeg
    val roll = rollOverrideDeg?.takeIf { it.isFinite() } ?: expression.rollDeg
    val eyeScale = smallSizeEyeScale(sizeDp).toDouble()

    var r = Vec3(0.0, 0.0, 1.0)
    var i = Vec3(1.0, 0.0, 0.0)
    var a = Vec3(0.0, 1.0, 0.0)

    rotPair(r, i, yaw).let { (nr, ni) -> r = nr; i = ni }
    rotPair(a, r, pitch).let { (na, nr) -> a = na; r = nr }
    rotPair(i, a, roll).let { (ni, na) -> i = ni; a = na }

    fun projectOne(sideSign: Double, spec: PlushEyeSpec): ProjectedPlushEye? {
        val (er, _) = rotPair(r, i, sideSign * expression.splitDeg)
        val depth = er.z
        if (depth <= PLUSH_HORIZON_CULL_DEPTH) return null
        val fade = ((depth - PLUSH_HORIZON_CULL_DEPTH) / (PLUSH_HORIZON_FADE_DEPTH - PLUSH_HORIZON_CULL_DEPTH))
            .coerceIn(0.0, 1.0)
        val blink = PLUSH_BLINK_CLOSED_SCALE + (1.0 - PLUSH_BLINK_CLOSED_SCALE) * spec.open.coerceIn(0.0, 1.0)
        val foreshorten = sqrt(depth.coerceIn(0.15, 1.0))
        return ProjectedPlushEye(
            x = (er.x * 0.62).toFloat(),
            y = (-er.y * 0.56).toFloat(),
            depth = depth.toFloat(),
            alpha = fade.toFloat(),
            rx = (spec.w * 0.25 * eyeScale * foreshorten).toFloat(),
            ry = (spec.h * 0.25 * eyeScale * blink).toFloat(),
            tiltDeg = (spec.tiltDeg + roll * 0.35).toFloat(),
        )
    }

    return projectOne(-1.0, expression.leftEye) to projectOne(1.0, expression.rightEye)
}

// ============================================================================
// Exact Working3Balls Hopping Felt-Ball Pill Math (`clusters_and_editor.rs`)
// ============================================================================

/**
 * Exact Desktop 5-phase hop sample (`960ms` cycle, `[0, 130, 260]ms` stagger).
 * Returns `Triple(dyPx, widthPx, heightPx)`. Static `(0f, basePx, basePx)` when `nowMs <= 0L`.
 */
fun workingBallHopSample(nowMs: Long, ballIdx: Int, basePx: Float = 7f): Triple<Float, Float, Float> {
    val safeBase = if (basePx.isFinite() && basePx > 0f) basePx else 7f
    if (nowMs <= 0L) return Triple(0f, safeBase, safeBase)
    val period = WORKING_BALLS_CYCLE_MS
    val stagger = longArrayOf(0L, 130L, 260L)[ballIdx.coerceIn(0, 2)]
    val phaseMs = ((nowMs % period) + period - (stagger % period)) % period
    val phase = phaseMs.toFloat() / period.toFloat()
    val scale = safeBase / 7f
    val (dy, sx, sy) = when {
        phase < 0.08f -> {
            val u = phase / 0.08f
            Triple(0f, 1f + 0.10f * u, 1f - 0.10f * u)
        }
        phase < 0.26f -> {
            val u = (phase - 0.08f) / 0.18f
            val ease = 1f - (1f - u) * (1f - u)
            Triple(-1.75f * ease, 1f - 0.06f * (1f - u), 1f + 0.08f * (1f - u))
        }
        phase < 0.46f -> {
            val u = (phase - 0.26f) / 0.20f
            Triple(-1.75f * (1f - u * u), 1f, 1f)
        }
        phase < 0.56f -> {
            val u = (phase - 0.46f) / 0.10f
            val sq = sin(u * PI.toFloat())
            Triple(0f, 1f + 0.08f * sq, 1f - 0.08f * sq)
        }
        else -> Triple(0f, 1f, 1f)
    }
    return Triple(dy * scale, safeBase * sx, safeBase * sy)
}

@Composable
fun Working3BallsSidebarBadge(
    isDark: Boolean,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Working3BallsPillCore(
        pillWidth = 30.dp,
        pillHeight = 16.dp,
        ballBaseDp = 7f,
        bgColor = if (isDark) Color(0xFF212121) else Color(0xFFFFFFFF),
        borderColor = if (isDark) Color(0xFF333333) else Color(0xFFE2E2E6),
        reducedMotion = reducedMotion,
        modifier = modifier.testTag("working-3balls-sidebar"),
    )
}

/** Chat-stage inline 3-dot hopping felt-ball pill (`v2.2.0`: `44x26dp`, ball `8dp`, centers 12/22/32dp). */
@Composable
fun Working3BallsChatPill(
    isDark: Boolean,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Working3BallsPillCore(
        pillWidth = 44.dp,
        pillHeight = 26.dp,
        ballBaseDp = 8f,
        bgColor = if (isDark) Color(0xFF262626) else Color(0xFFFFFFFF),
        borderColor = if (isDark) Color(0xFF333333) else Color(0xFFE2E2E6),
        reducedMotion = reducedMotion,
        modifier = modifier.testTag("working-3balls-chat-pill"),
    )
}

@Composable
private fun Working3BallsPillCore(
    pillWidth: Dp,
    pillHeight: Dp,
    ballBaseDp: Float,
    bgColor: Color,
    borderColor: Color,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleActive by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> lifecycleActive = true
                Lifecycle.Event.ON_STOP -> lifecycleActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var nowMs by remember(reducedMotion) { mutableLongStateOf(0L) }
    LaunchedEffect(reducedMotion, lifecycleActive) {
        if (reducedMotion || !lifecycleActive) {
            nowMs = 0L
            return@LaunchedEffect
        }
        while (true) {
            delay(33L)
            nowMs = (nowMs + 33L) % (WORKING_BALLS_CYCLE_MS * 100L)
        }
    }

    Box(
        modifier = modifier
            .width(pillWidth)
            .height(pillHeight)
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(0.75.dp, borderColor, RoundedCornerShape(999.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val basePx = ballBaseDp * density
            val cy = size.height * 0.54f
            val xs = listOf(size.width * (12f / 44f), size.width * (22f / 44f), size.width * (32f / 44f))
            for (idx in 0 until 3) {
                val (dy, wPx, hPx) = workingBallHopSample(if (reducedMotion) 0L else nowMs, idx, basePx)
                val ink = PLUSH_WORKING_BALL_COLORS[idx]
                val cx = xs[idx]
                val ballTopLeft = Offset(cx - wPx / 2f, cy + dy - hPx / 2f)
                val hi = plushFeltTintRamp(ink, 0.88)
                val lo = plushFeltTintRamp(ink, 0.38)
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(hi, ink, lo),
                        center = Offset(cx - wPx * 0.16f, cy + dy - hPx * 0.18f),
                        radius = max(wPx, hPx) * 0.72f,
                    ),
                    topLeft = ballTopLeft,
                    size = Size(wPx, hPx),
                )
            }
        }
    }
}

// ============================================================================
// Pure-JVM Isolated BotAvatarEditorDraft (`E18`, `F31`, `R11`)
// ============================================================================

@Immutable
data class BotAvatarEditorDraft(
    val shape: PlushShape,
    val colorChoiceId: String?, // null = Auto, or one of AVATAR_COLOR_CHOICES ids, or custom "#RRGGBB"
    val expression: PlushExpression,
    val customHexInput: String = "",
) {
    val isAutoColor: Boolean get() = colorChoiceId == null && customHexInput.isBlank()

    fun normalizedCustomHex(): String {
        val raw = customHexInput.trim()
        return if (raw.isNotEmpty() && !raw.startsWith("#")) "#$raw" else raw
    }

    fun isCustomHexValid(): Boolean {
        val raw = customHexInput.trim()
        return raw.isEmpty() || isValidHexColor(normalizedCustomHex())
    }

    fun resolvedWireColor(): String {
        val norm = normalizedCustomHex()
        if (customHexInput.isNotBlank() && isValidHexColor(norm)) {
            return norm.uppercase(Locale.ROOT)
        }
        return colorChoiceId ?: "auto"
    }

    fun withShape(next: PlushShape): BotAvatarEditorDraft = copy(shape = next)

    fun withAutoColor(): BotAvatarEditorDraft = copy(colorChoiceId = null, customHexInput = "")

    fun withColorChoice(choiceId: String): BotAvatarEditorDraft = copy(colorChoiceId = choiceId, customHexInput = "")

    fun withExpression(next: PlushExpression): BotAvatarEditorDraft = copy(expression = next)

    fun withCustomHex(raw: String): BotAvatarEditorDraft {
        val capped = raw.trim().take(7)
        val norm = if (capped.isNotEmpty() && !capped.startsWith("#")) "#$capped" else capped
        return if (capped.isEmpty()) {
            copy(
                colorChoiceId = if (colorChoiceId?.startsWith("#") == true) null else colorChoiceId,
                customHexInput = "",
            )
        } else if (isValidHexColor(norm)) {
            copy(colorChoiceId = norm.uppercase(Locale.ROOT), customHexInput = capped)
        } else {
            copy(customHexInput = capped)
        }
    }

    fun shuffle(seed: String, step: Int): BotAvatarEditorDraft {
        val s = "$seed:shuffle:$step"
        val nextShape = PlushShape.SELECTABLE[stableIndex("$s:shape", PlushShape.SELECTABLE.size)]
        val nextColor = AVATAR_COLOR_CHOICES[stableIndex("$s:color", AVATAR_COLOR_CHOICES.size)].id
        val nextExpr = PlushExpression.entries[stableIndex("$s:expr", PlushExpression.entries.size)]
        return copy(shape = nextShape, colorChoiceId = nextColor, expression = nextExpr, customHexInput = "")
    }

    fun resetToSeed(seed: String): BotAvatarEditorDraft = BotAvatarEditorDraft(
        shape = PlushShape.seededFor(seed),
        colorChoiceId = null,
        expression = PlushExpression.seededFor(seed),
        customHexInput = "",
    )

    fun hasUnsavedChanges(saved: BotAvatarEditorDraft): Boolean =
        shape != saved.shape ||
            resolvedWireColor().lowercase(Locale.ROOT) != saved.resolvedWireColor().lowercase(Locale.ROOT) ||
            expression != saved.expression

    companion object {
        fun fromSaved(
            seed: String,
            savedShape: String?,
            savedColor: String?,
            savedExpression: String? = null,
        ): BotAvatarEditorDraft {
            val resolvedShape = PlushShape.resolve(savedShape, seed)
            val cleanColor = savedColor?.trim().orEmpty()
            val choiceId: String?
            val customHex: String
            when {
                cleanColor.isEmpty() || cleanColor.equals("auto", ignoreCase = true) -> {
                    choiceId = null
                    customHex = ""
                }
                AVATAR_COLOR_CHOICES.any { it.id.equals(cleanColor, ignoreCase = true) } -> {
                    choiceId = AVATAR_COLOR_CHOICES.first { it.id.equals(cleanColor, ignoreCase = true) }.id
                    customHex = ""
                }
                isValidHexColor(cleanColor) -> {
                    choiceId = cleanColor.uppercase(Locale.ROOT)
                    customHex = cleanColor.uppercase(Locale.ROOT)
                }
                else -> {
                    choiceId = nearestAvatarHue(cleanColor) ?: cleanColor.lowercase(Locale.ROOT)
                    customHex = ""
                }
            }
            return BotAvatarEditorDraft(
                shape = resolvedShape,
                colorChoiceId = choiceId,
                expression = PlushExpression.resolve(savedExpression, seed),
                customHexInput = customHex,
            )
        }
    }
}

/**
 * Sleep dimming alpha parity (`avatar.rs`): `0.60f` for custom photos in `ASLEEP`,
 * `0.78f` for angora plush silhouettes in `ASLEEP`, `1.0f` otherwise.
 */
fun plushStateAlpha(state: PlushState, isCustomPhoto: Boolean = false): Float = when {
    state == PlushState.ASLEEP && isCustomPhoto -> 0.60f
    state == PlushState.ASLEEP -> 0.78f
    else -> 1.0f
}

// ============================================================================
// Backlit Silky Angora Plush Avatar Compose Canvas (`v2.2.5`)
// ============================================================================

@Composable
fun FlowerFruitPlushAvatar(
    seed: String,
    shape: String? = null,
    colorName: String? = null,
    expression: String? = null,
    plushState: PlushState = PlushState.IDLE,
    size: Dp = 44.dp,
    ringKind: SidebarPlushRingKind? = null,
    isDark: Boolean = LocalTelegramPalette.current.isDark,
    reducedMotion: Boolean = LocalTelegramPalette.current.settings.chatDetails.reducedMotion,
    showActiveDot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val resolvedShape = remember(shape, seed) { PlushShape.resolve(shape, seed) }
    val inkColor = remember(colorName, seed) { resolvePlushInkColor(colorName, seed) }
    val baseExpression = remember(expression, seed) { PlushExpression.resolve(expression, seed) }
    val polarVertices = remember(resolvedShape) { computePlushPolarVertices(resolvedShape) }
    val phaseOffset = remember(seed) { avatarAnimationPhase(seed) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleActive by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> lifecycleActive = true
                Lifecycle.Event.ON_STOP -> lifecycleActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val needsClock = !reducedMotion && lifecycleActive &&
        plushState in setOf(PlushState.THINKING, PlushState.WORKING, PlushState.FAILED, PlushState.ASLEEP, PlushState.ALERT)

    var clockMs by remember(seed, plushState, reducedMotion) { mutableLongStateOf(0L) }
    LaunchedEffect(needsClock, plushState) {
        if (!needsClock) {
            clockMs = 0L
            return@LaunchedEffect
        }
        val tickMs = if (plushState == PlushState.FAILED) 33L else 67L
        while (true) {
            delay(tickMs)
            clockMs += tickMs
        }
    }

    val elapsedSec = clockMs.toDouble() / 1000.0
    val activeExpression = remember(plushState, baseExpression, seed, clockMs / 1600L) {
        when (plushState) {
            PlushState.THINKING -> PlushExpression.ATTENTIF
            PlushState.WORKING -> {
                val step = (clockMs / 1600L).toInt()
                var expr = PlushExpression.ATTENTIF
                for (k in 1..step.coerceAtMost(24)) {
                    expr = workingExpressionForStep(seed, k, expr)
                }
                expr
            }
            PlushState.FAILED -> PlushExpression.TRISTE
            PlushState.WAITING -> PlushExpression.CURIEUX
            PlushState.ALERT -> PlushExpression.SURPRIS
            PlushState.ASLEEP -> PlushExpression.SOMNOLENT
            PlushState.IDLE -> baseExpression
        }
    }

    val breatheScale = if (!reducedMotion && (plushState == PlushState.WORKING || plushState == PlushState.THINKING)) {
        1.0f + (0.025 * sin(2.0 * PI * (elapsedSec + phaseOffset) / PLUSH_BREATHE_PERIOD_SEC)).toFloat()
    } else {
        1.0f
    }

    val shakeDeg = if (!reducedMotion && plushState == PlushState.FAILED) {
        plushFailedShakeDeg(elapsedSec % 1.4).toFloat()
    } else {
        0f
    }

    val backlitHighlight = remember(inkColor) { plushFeltTintRamp(inkColor, 0.90) }
    val feltMid = remember(inkColor) { plushFeltTintRamp(inkColor, 0.55) }
    val coreShadow = remember(inkColor) { plushFeltTintRamp(inkColor, 0.30) }
    val rimFiber = remember(inkColor) { plushFeltTintRamp(inkColor, 0.96) }

    val avatarAlpha = plushStateAlpha(plushState, isCustomPhoto = false)
    val ringColor = ringKind?.resolveColor(isDark)

    Box(
        modifier = modifier
            .size(size)
            .alpha(avatarAlpha)
            .testTag("flower-fruit-plush-avatar-${resolvedShape.wireId}"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minSide = this.size.minDimension
            val cx = this.size.width * 0.5f
            val cy = this.size.height * 0.5f
            val pxPerUnit = (minSide / PLUSH_VIEW_BOX.toFloat()) * PLUSH_OPTICAL_BOX_RATIO * breatheScale

            // 1. Cutout ring behind plush body (3.dp dilation matching host surface)
            if (ringColor != null) {
                val dilateScale = 1f + (3.dp.toPx() / (minSide * 0.44f).coerceAtLeast(1f))
                val ringPath = buildCatmullRomPlushPath(polarVertices, cx, cy, pxPerUnit, dilateScale)
                drawPath(path = ringPath, color = ringColor)
            }

            // 2. Soft backlit halo behind angora body
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(backlitHighlight.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = minSide * 0.54f,
                ),
                radius = minSide * 0.54f,
                center = Offset(cx, cy),
            )

            rotate(degrees = shakeDeg, pivot = Offset(cx, cy)) {
                val bodyPath = buildCatmullRomPlushPath(polarVertices, cx, cy, pxPerUnit)

                // 3. Backlit silky angora plush radial fill (sRGB<->Linear tintRamp)
                drawPath(
                    path = bodyPath,
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to backlitHighlight,
                            0.52f to feltMid,
                            0.88f to inkColor,
                            1.0f to coreShadow,
                        ),
                        center = Offset(cx - minSide * 0.14f, cy - minSide * 0.18f),
                        radius = minSide * 0.62f,
                    ),
                )

                // 4. Subtle inner directional angora rim fibers
                drawPath(
                    path = bodyPath,
                    color = rimFiber.copy(alpha = 0.42f),
                    style = Stroke(width = (minSide * 0.024f).coerceIn(0.8f, 2.2f)),
                )
                if (minSide >= 28f * density) {
                    val fiberStroke = (minSide * 0.012f).coerceIn(0.6f, 1.4f)
                    for (k in 0 until PLUSH_SILHOUETTE_RAYS step 4) {
                        val pt = polarVertices[k]
                        val x1 = cx + pt.x * pxPerUnit * 0.96f
                        val y1 = cy + pt.y * pxPerUnit * 0.96f
                        val x2 = cx + pt.x * pxPerUnit * 1.035f
                        val y2 = cy + pt.y * pxPerUnit * 1.035f
                        drawLine(
                            color = rimFiber.copy(alpha = 0.30f),
                            start = Offset(x1, y1),
                            end = Offset(x2, y2),
                            strokeWidth = fiberStroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // 5. Eyes (3D spherical projection or curved closed sleep eyes)
                val faceRadius = minSide * 0.35f
                if (plushState == PlushState.ASLEEP) {
                    drawClosedSleepEyes(cx, cy, faceRadius)
                } else {
                    val yawOverride = if (plushState == PlushState.THINKING) 18.0 else null
                    val pitchOverride = if (plushState == PlushState.THINKING) 22.0 else null
                    val (leftProj, rightProj) = projectPlushEyes3d(
                        expression = activeExpression,
                        yawOverrideDeg = yawOverride,
                        pitchOverrideDeg = pitchOverride,
                        sizeDp = size.value,
                    )
                    listOfNotNull(leftProj, rightProj).forEach { eye ->
                        val ex = cx + eye.x * faceRadius
                        val ey = cy + eye.y * faceRadius
                        val erx = (eye.rx * faceRadius * 1.85f).coerceAtLeast(1.6f)
                        val ery = (eye.ry * faceRadius * 1.85f).coerceAtLeast(1.2f)
                        rotate(degrees = eye.tiltDeg, pivot = Offset(ex, ey)) {
                            // Crisp white eye backing & dark felt pupil with specular dot
                            drawOval(
                                color = PLUSH_EYE_PAPER_COLOR.copy(alpha = eye.alpha * 0.95f),
                                topLeft = Offset(ex - erx * 1.14f, ey - ery * 1.14f),
                                size = Size(erx * 2.28f, ery * 2.28f),
                            )
                            drawOval(
                                color = PLUSH_CLOSED_EYE_COLOR.copy(alpha = eye.alpha),
                                topLeft = Offset(ex - erx * 0.72f, ey - ery * 0.76f),
                                size = Size(erx * 1.44f, ery * 1.52f),
                            )
                            drawCircle(
                                color = Color.White.copy(alpha = eye.alpha * 0.92f),
                                radius = (min(erx, ery) * 0.30f).coerceAtLeast(0.8f),
                                center = Offset(ex - erx * 0.24f, ey - ery * 0.26f),
                            )
                        }
                    }
                }
            }

            // 6. State ornaments (Thinking 3 pulsing dots, Waiting #2496e8 notify ball, Asleep drifting Zs, Alert dot)
            when (plushState) {
                PlushState.THINKING -> {
                    val dotXs = floatArrayOf(-0.557f, -0.013f, 0.532f)
                    for (idx in 0 until 3) {
                        val pulse = if (reducedMotion) 0.5f else {
                            ((sin(2.0 * PI * ((elapsedSec + idx * 0.5) / 1.5)) + 1.0) * 0.5).toFloat()
                        }
                        val dx = cx + (0.28f + dotXs[idx] * 0.22f) * minSide
                        val dy = cy - 0.38f * minSide
                        val r = minSide * 0.044f * (1f + 0.25f * pulse)
                        drawCircle(color = PLUSH_EYE_PAPER_COLOR, radius = r * 1.25f, center = Offset(dx, dy))
                        drawCircle(color = inkColor, radius = r, center = Offset(dx, dy))
                    }
                }
                PlushState.WAITING -> {
                    val r = (minSide * 0.145f).coerceAtLeast(3.5f)
                    val bx = this.size.width - r * 1.05f
                    val by = r * 1.05f
                    drawCircle(color = ringColor ?: Color.White, radius = r * 1.32f, center = Offset(bx, by))
                    drawCircle(color = PLUSH_NOTIFY_BALL_COLOR, radius = r, center = Offset(bx, by))
                }
                PlushState.ALERT -> {
                    val r = (minSide * 0.145f).coerceAtLeast(3.5f)
                    val bx = this.size.width - r * 1.05f
                    val by = r * 1.05f
                    drawCircle(color = ringColor ?: Color.White, radius = r * 1.32f, center = Offset(bx, by))
                    drawCircle(color = PLUSH_ALERT_DOT_COLOR, radius = r, center = Offset(bx, by))
                }
                PlushState.ASLEEP -> {
                    drawDriftingSleepZs(cx, cy, minSide, if (reducedMotion) 0.6 else elapsedSec)
                }
                else -> Unit
            }
        }

        if (showActiveDot && plushState == PlushState.IDLE) {
            val palette = LocalTelegramPalette.current
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.25f)
                    .clip(CircleShape)
                    .background(palette.secretGreen)
                    .border(1.8.dp, ringColor ?: palette.surfaceColor, CircleShape),
            )
        }
    }
}

private fun DrawScope.drawClosedSleepEyes(cx: Float, cy: Float, faceRadius: Float) {
    val strokeW = (faceRadius * 0.20f).coerceIn(1.2f, 3.6f)
    val eyeOffsetX = faceRadius * 0.38f
    val eyeY = cy + faceRadius * 0.04f
    val halfW = faceRadius * 0.22f
    val bend = faceRadius * 0.18f
    listOf(-1f, 1f).forEach { sign ->
        val ex = cx + sign * eyeOffsetX
        val path = Path().apply {
            moveTo(ex - halfW, eyeY)
            quadraticBezierTo(ex, eyeY + bend, ex + halfW, eyeY)
        }
        drawPath(
            path = path,
            color = PLUSH_CLOSED_EYE_COLOR,
            style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun DrawScope.drawDriftingSleepZs(cx: Float, cy: Float, minSide: Float, elapsedSec: Double) {
    val strokeW = (minSide * 0.028f).coerceIn(1.0f, 2.2f)
    for (idx in 0 until 3) {
        val life = ((elapsedSec + idx * 1.0) % 3.0) / 3.0
        val alpha = (sin(life * PI) * 0.85).toFloat().coerceIn(0f, 1f)
        val zx = cx + (0.20f + life.toFloat() * 0.24f) * minSide
        val zy = cy - (0.22f + life.toFloat() * 0.24f) * minSide
        val zs = minSide * (0.06f + idx * 0.015f)
        val p = Path().apply {
            moveTo(zx - zs, zy - zs)
            lineTo(zx + zs, zy - zs)
            lineTo(zx - zs, zy + zs)
            lineTo(zx + zs, zy + zs)
        }
        drawPath(
            path = p,
            color = PLUSH_EYE_PAPER_COLOR.copy(alpha = alpha),
            style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

// ============================================================================
// Multi-Bot Group Overlapping Plush Header Cluster (`F20`, max 3 at `-16.dp`)
// ============================================================================

@Immutable
data class PlushClusterMember(
    val idSeed: String,
    val shape: String? = null,
    val colorName: String? = null,
    val expression: String? = null,
    val plushState: PlushState = PlushState.IDLE,
)

@Composable
fun MultiBotPlushHeaderCluster(
    members: List<PlushClusterMember>,
    avatarSize: Dp = 38.dp,
    overlapDp: Dp = 16.dp,
    ringKind: SidebarPlushRingKind = SidebarPlushRingKind.RAISED,
    isDark: Boolean = LocalTelegramPalette.current.isDark,
    reducedMotion: Boolean = LocalTelegramPalette.current.settings.chatDetails.reducedMotion,
    modifier: Modifier = Modifier,
) {
    val visible = members.take(3)
    if (visible.isEmpty()) return
    val totalWidth = avatarSize + (avatarSize - overlapDp).coerceAtLeast(8.dp) * (visible.size - 1)
    Box(
        modifier = modifier
            .width(totalWidth)
            .height(avatarSize)
            .testTag("multi-bot-plush-cluster"),
        contentAlignment = Alignment.CenterStart,
    ) {
        visible.forEachIndexed { idx, member ->
            val xOffset = (avatarSize - overlapDp).coerceAtLeast(8.dp) * idx
            Box(modifier = Modifier.offset(x = xOffset)) {
                FlowerFruitPlushAvatar(
                    seed = member.idSeed,
                    shape = member.shape,
                    colorName = member.colorName,
                    expression = member.expression,
                    plushState = member.plushState,
                    size = avatarSize,
                    ringKind = ringKind,
                    isDark = isDark,
                    reducedMotion = reducedMotion,
                )
            }
        }
    }
}
