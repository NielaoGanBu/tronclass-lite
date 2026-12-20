package top.nyqking.kb.ui

import androidx.compose.runtime.Composable

// The ordinary build has no merchant adapter, Alipay SDK, or provider-facing code.
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun rememberZhuliPanel(profile: String?, foreground: Boolean, resumeCount: Int): ZhuliPanel? = null

@Composable
internal fun ZhuliAttribution() = Unit
