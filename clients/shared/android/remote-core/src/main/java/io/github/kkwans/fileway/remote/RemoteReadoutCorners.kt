package io.github.kkwans.fileway.remote

import org.json.JSONObject

/** Insets in percent of the corresponding screen axis. Positive dx moves right on either side. */
data class RemoteReadoutCorners(
    val leftX: Int = 2, val leftY: Int = 2, val rightX: Int = 2, val rightY: Int = 2,
) {
    init {
        require(leftX in range && leftY in range && rightX in range && rightY in range)
    }

    fun move(left: Boolean, dx: Int, dy: Int) = if (left) {
        copy(leftX = (leftX + dx).coerceIn(range), leftY = (leftY + dy).coerceIn(range))
    } else {
        copy(rightX = (rightX - dx).coerceIn(range), rightY = (rightY + dy).coerceIn(range))
    }

    fun json(): JSONObject = JSONObject()
        .put("leftX", leftX).put("leftY", leftY).put("rightX", rightX).put("rightY", rightY)

    fun withSide(left: Boolean, source: RemoteReadoutCorners) = if (left) {
        copy(leftX = source.leftX, leftY = source.leftY)
    } else {
        copy(rightX = source.rightX, rightY = source.rightY)
    }

    companion object {
        private val range = 0..12

        fun from(value: Any?): RemoteReadoutCorners? {
            if (value !is JSONObject || value.length() != 4) return null
            fun axis(key: String) = (value.opt(key) as? Int)?.takeIf { it in range }
            return RemoteReadoutCorners(
                axis("leftX") ?: return null, axis("leftY") ?: return null,
                axis("rightX") ?: return null, axis("rightY") ?: return null,
            )
        }
    }
}
