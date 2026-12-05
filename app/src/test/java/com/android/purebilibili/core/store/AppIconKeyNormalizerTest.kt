package com.android.purebilibili.core.store

import kotlin.test.Test
import kotlin.test.assertEquals

class AppIconKeyNormalizerTest {

    @Test
    fun normalizeAppIconKey_mapsLegacyKeysToCanonicalKeys() {
        assertEquals("icon_blue_snow_maid", normalizeAppIconKey("蓝雪女仆"))
        assertEquals("icon_blue_snow_maid_announcement", normalizeAppIconKey("蓝雪女仆·喇叭"))
        assertEquals("icon_blue_snow_maid_front", normalizeAppIconKey("蓝雪女仆·正面"))
        assertEquals("icon_bilipai", normalizeAppIconKey("BiliPai"))
        assertEquals("icon_bilipai_pink", normalizeAppIconKey("BiliPai Pink"))
        assertEquals("icon_bilipai_white", normalizeAppIconKey("BiliPai 白"))
        assertEquals("icon_bilipai_monet", normalizeAppIconKey("bilipai_monet"))
    }

    @Test
    fun normalizeAppIconKey_fallsBackToDefaultForUnknownOrBlankValues() {
        val fallbackKeys = listOf(
            null, "", "   ", "default", "non-existent", "icon_retro", "Flat Material", "Blue", "Neon", "Pink",
            "Telegram Purple", "Green", "Telegram Blue Coin", "Yuki", "Anime", "Headphone", "Flat", "Telegram Blue",
            "Telegram Dark",
        )
        for (key in fallbackKeys) {
            assertEquals("icon_bilipai_pink", normalizeAppIconKey(key), "Launcher icon for key: $key")
        }
    }

    @Test
    fun normalizeAppIconKey_preservesExistingCanonicalChoices() {
        assertEquals("icon_blue_snow_maid", normalizeAppIconKey("icon_blue_snow_maid"))
        assertEquals("icon_blue_snow_maid_front", normalizeAppIconKey("icon_blue_snow_maid_front"))
        assertEquals("icon_blue_snow_maid_announcement", normalizeAppIconKey("icon_blue_snow_maid_announcement"))
        assertEquals("icon_3d", normalizeAppIconKey("icon_3d"))
        assertEquals("icon_bilipai", normalizeAppIconKey("icon_bilipai"))
        assertEquals("icon_bilipai_pink", normalizeAppIconKey("icon_bilipai_pink"))
        assertEquals("icon_bilipai_white", normalizeAppIconKey("icon_bilipai_white"))
        assertEquals("icon_bilipai_monet", normalizeAppIconKey("icon_bilipai_monet"))
    }

    @Test
    fun resolveAppIconAppearance_defaultsUnknownValuesToFollowSystem() {
        assertEquals(AppIconAppearance.FOLLOW_SYSTEM, resolveAppIconAppearance(0))
        assertEquals(AppIconAppearance.LIGHT, resolveAppIconAppearance(1))
        assertEquals(AppIconAppearance.DARK, resolveAppIconAppearance(2))
        assertEquals(AppIconAppearance.FOLLOW_SYSTEM, resolveAppIconAppearance(99))
    }

    @Test
    fun supportsAppIconAppearance_forMaidAndPlayWindowArtwork() {
        assertEquals(true, supportsAppIconAppearance("icon_blue_snow_maid"))
        assertEquals(true, supportsAppIconAppearance("icon_blue_snow_maid_announcement"))
        assertEquals(true, supportsAppIconAppearance("icon_blue_snow_maid_front"))
        assertEquals(true, supportsAppIconAppearance("icon_3d"))
        assertEquals(false, supportsAppIconAppearance("icon_bilipai"))
    }
}
