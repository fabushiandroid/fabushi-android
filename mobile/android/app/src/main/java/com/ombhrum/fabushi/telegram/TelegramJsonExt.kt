package com.ombhrum.fabushi.telegram

import org.json.JSONObject

/** Compatibility JSON helper preserved for [com.ombhrum.fabushi.FabushiPayBilling]. */
internal fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key, "").takeIf { it.isNotBlank() } else null
