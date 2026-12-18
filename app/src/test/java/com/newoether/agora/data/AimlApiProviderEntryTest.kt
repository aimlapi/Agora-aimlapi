package com.newoether.agora.data

import com.newoether.agora.ui.onboarding.onboardingProviders
import com.newoether.agora.util.Constants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AimlApiProviderEntryTest {
    @Test
    fun aimlApiIsABuiltInCatalogAndOnboardingChoiceAfterOpenCodeGo() {
        assertEquals("AI/ML API", Constants.PROVIDER_AIMLAPI)
        val catalogIndex = BUILT_IN_REMOTE_PROVIDERS.indexOf(Constants.PROVIDER_AIMLAPI)
        assertEquals(BUILT_IN_REMOTE_PROVIDERS.indexOf(Constants.PROVIDER_OPENCODE_GO) + 1, catalogIndex)
        val onboardingIndex = onboardingProviders.indexOf(Constants.PROVIDER_AIMLAPI)
        assertEquals(onboardingProviders.indexOf(Constants.PROVIDER_OPENCODE_GO) + 1, onboardingIndex)
    }

    @Test
    fun keylessOptionsStillLeadOnboarding() {
        assertEquals(
            listOf(Constants.PROVIDER_CHATGPT, Constants.PROVIDER_DEEPSEEK_ACCOUNT, Constants.PROVIDER_LOCAL),
            onboardingProviders.take(3),
        )
    }

    @Test
    fun existingProviderListsDoNotGainTheNewEntry() {
        val stored = resolveProviderList(
            stored = listOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_OPEN_ROUTER),
            customNames = emptyList(),
            configuredBuiltIns = setOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_OPEN_ROUTER),
        )
        assertEquals(listOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_OPEN_ROUTER), stored)

        val legacy = resolveProviderList(
            stored = null,
            customNames = emptyList(),
            configuredBuiltIns = setOf(Constants.PROVIDER_OPENAI),
        )
        assertFalse(Constants.PROVIDER_AIMLAPI in legacy)

        val withKey = resolveProviderList(
            stored = null,
            customNames = emptyList(),
            configuredBuiltIns = setOf(Constants.PROVIDER_AIMLAPI),
        )
        assertTrue(Constants.PROVIDER_AIMLAPI in withKey)
    }

    @Test
    fun customProvidersCannotShadowTheBuiltInName() {
        assertFalse(CustomProviderNamePolicy.isAllowed("ai/ml api"))
        assertFalse(CustomProviderNamePolicy.isAllowed(" AI/ML API "))
    }
}
