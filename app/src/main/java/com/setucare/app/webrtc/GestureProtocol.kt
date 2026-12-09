package com.setucare.app.webrtc

import org.json.JSONObject

enum class SwipeDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

sealed interface DataChannelControlEvent {
    data class Tap(val x: Float, val y: Float) : DataChannelControlEvent
    data class Swipe(
        val direction: SwipeDirection,
        val x: Float = 0.5f,
        val y: Float = 0.5f
    ) : DataChannelControlEvent
    data class Privacy(val paused: Boolean) : DataChannelControlEvent
}

/**
 * Encodes and decodes SetuCare remote guidance events carried over the WebRTC DataChannel.
 */
object GestureProtocol {

    fun encodeTap(normalizedX: Float, normalizedY: Float): String {
        return JSONObject().apply {
            put("type", "TAP")
            put("x", normalizedX.coerceIn(0f, 1f).toDouble())
            put("y", normalizedY.coerceIn(0f, 1f).toDouble())
        }.toString()
    }

    fun encodeSwipe(
        direction: SwipeDirection,
        normalizedX: Float = 0.5f,
        normalizedY: Float = 0.5f
    ): String {
        return JSONObject().apply {
            put("type", "SWIPE")
            put("direction", direction.name)
            put("x", normalizedX.coerceIn(0f, 1f).toDouble())
            put("y", normalizedY.coerceIn(0f, 1f).toDouble())
        }.toString()
    }

    fun encodePrivacy(paused: Boolean): String {
        return JSONObject().apply {
            put("type", "PRIVACY")
            put("paused", paused)
        }.toString()
    }

    fun decode(raw: String): DataChannelControlEvent? {
        return try {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "TAP" -> {
                    val x = obj.optDouble("x", -1.0).toFloat()
                    val y = obj.optDouble("y", -1.0).toFloat()
                    if (x in 0f..1f && y in 0f..1f) {
                        DataChannelControlEvent.Tap(x = x, y = y)
                    } else {
                        null
                    }
                }
                "SWIPE" -> {
                    val direction = when (obj.optString("direction").uppercase()) {
                        "UP" -> SwipeDirection.UP
                        "DOWN" -> SwipeDirection.DOWN
                        "LEFT" -> SwipeDirection.LEFT
                        "RIGHT" -> SwipeDirection.RIGHT
                        else -> return null
                    }
                    val x = obj.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
                    val y = obj.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                    DataChannelControlEvent.Swipe(direction = direction, x = x, y = y)
                }
                "PRIVACY" -> {
                    DataChannelControlEvent.Privacy(paused = obj.optBoolean("paused", false))
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
