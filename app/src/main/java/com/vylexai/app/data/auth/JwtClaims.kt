package com.vylexai.app.data.auth

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Reads claims from a JWT payload without verifying it (the coordinator does that). */
internal object JwtClaims {
    fun subject(token: String?): String? {
        val payload = token?.split('.')?.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val json = String(Base64.getUrlDecoder().decode(payload), Charsets.UTF_8)
            Json.parseToJsonElement(json).jsonObject["sub"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }
}
