package com.android.purebilibili.feature.onboarding

import com.android.purebilibili.R
import kotlin.test.Test
import kotlin.test.assertEquals

class OnboardingHeroIconPolicyTest {

    @Test
    fun defaultIconUsesBiliPaiPinkRoundResource() {
        val spec = resolveOnboardingHeroIconSpec("")

        assertEquals(R.mipmap.ic_launcher_bilipai_pink_round, spec.iconRes)
        assertEquals(1f, spec.imageScale)
    }

    @Test
    fun unknownIconFallsBackToDefaultIconSpec() {
        val defaultSpec = resolveOnboardingHeroIconSpec("icon_bilipai_pink")
        val unknownSpec = resolveOnboardingHeroIconSpec("missing_icon")

        assertEquals(defaultSpec, unknownSpec)
    }

    @Test
    fun nonDefaultIconKeepsOriginalScale() {
        val spec = resolveOnboardingHeroIconSpec("icon_bilipai")

        assertEquals(R.mipmap.ic_launcher_bilipai_round, spec.iconRes)
        assertEquals(1f, spec.imageScale)
    }
}
