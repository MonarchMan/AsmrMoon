package dev.asmrmoon.ui.navigation

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.ui.components.LocalArtwork
import dev.asmrmoon.ui.theme.MoonlightTheme

/** 先保留启动窗口的底色。外观就绪后再创建导航和消费入口请求，不等待网络或播放器。 */
@Composable
fun MoonScreen(vm: MoonViewModel, expandRequest: Boolean = false, inboxRequest: Boolean = false, consumed: () -> Unit = {}) {
    val appearance = vm.settings.appearance.collectAsStateWithLifecycle().value ?: return
    val artwork by vm.artwork.collectAsStateWithLifecycle()
    MoonlightTheme(appearance) {
        CompositionLocalProvider(LocalArtwork provides artwork) { AppShell(vm, expandRequest, inboxRequest, consumed) }
    }
}
