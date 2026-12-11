package dev.asmrmoon.ui.navigation

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.ui.components.LocalArtwork
import dev.asmrmoon.ui.theme.MoonlightTheme

@Composable
fun MoonScreen(vm: MoonViewModel, expandRequest: Boolean = false, inboxRequest: Boolean = false, consumed: () -> Unit = {}) {
    val appearance by vm.settings.appearance.collectAsStateWithLifecycle()
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    MoonlightTheme(appearance) {
        CompositionLocalProvider(LocalArtwork provides artwork) { AppShell(vm, expandRequest, inboxRequest, consumed) }
    }
}
