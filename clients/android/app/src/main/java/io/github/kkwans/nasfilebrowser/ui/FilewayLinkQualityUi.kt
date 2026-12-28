package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.kkwans.nasfilebrowser.core.LinkQualityTier

/** Calibrated, low-fatigue semantic colors for ranked connection quality tiers. */
@Composable
internal fun LinkQualityTier.accentColor(): Color {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (this) {
        LinkQualityTier.LOCAL_LAN -> if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
        LinkQualityTier.LAN_P2P -> if (isDark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
        LinkQualityTier.IPV6_P2P -> if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
        LinkQualityTier.IPV4_P2P -> if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
        LinkQualityTier.CUSTOM_DERP -> if (isDark) Color(0xFF818CF8) else Color(0xFF4F46E5)
        LinkQualityTier.OFFICIAL_DERP -> if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309)
    }
}

internal fun LinkQualityTier.ladderLabel(): String = when (this) {
    LinkQualityTier.LOCAL_LAN -> "内网"
    LinkQualityTier.LAN_P2P -> "LAN"
    LinkQualityTier.IPV6_P2P -> "IPv6"
    LinkQualityTier.IPV4_P2P -> "IPv4"
    LinkQualityTier.CUSTOM_DERP -> "自建"
    LinkQualityTier.OFFICIAL_DERP -> "官方"
}
