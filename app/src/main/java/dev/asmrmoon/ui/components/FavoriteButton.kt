package dev.asmrmoon.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.roseTint

/** 只在目标包含站点时查询可见资源的收藏状态，账号变化后重新检查。 */
@Composable
internal fun favoriteChecked(shell: Shell, item: MediaEntry, knownSite: Boolean, target: FavoriteDestination?): Boolean {
    val destination = target ?: shell.vm.settings.destination.collectAsStateWithLifecycle().value
    val local = item.path in shell.liked
    if (item.origin == MediaOrigin.DEVICE || destination == FavoriteDestination.LOCAL) return local
    if (knownSite) return destination == FavoriteDestination.SITE || local
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val site = shell.vm.library.site
    val membership by site.membership.collectAsStateWithLifecycle()
    LaunchedEffect(user, item.path) { if (user != null) site.observe(item.path) }
    val online = user != null && membership[item.path] == true
    return online && (destination == FavoriteDestination.SITE || local)
}

/** 列表、详情和迷你播放器共用同一收藏操作。 */
@Composable
internal fun FavoriteButton(shell: Shell, item: MediaEntry, knownSite: Boolean = false,
    target: FavoriteDestination? = LocalLibrarySection.current?.destination) {
    // 本机只收藏文件。失效记录允许取消收藏，不新建失效收藏。
    if (item.origin == MediaOrigin.DEVICE &&
        (item.kind == MediaType.FOLDER || item.unavailable && item.path !in shell.liked)) return
    val saved = favoriteChecked(shell, item, knownSite, target)
    CompositionLocalProvider(LocalContentColor provides if (saved) roseTint else LocalContentColor.current) {
        Glyph(if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (saved) "取消收藏" else "收藏") {
            shell.favorite(item, knownSite, target)
        }
    }
}
