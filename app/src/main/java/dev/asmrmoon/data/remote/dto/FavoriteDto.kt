package dev.asmrmoon.data.remote.dto

class LabelPage(val content: List<SiteLabel>?)
class SiteLabel(val id: Long, val name: String?)
class FavoriteAuthor(val author: String?, val count: Int)
class Reorder(val path: String, val prev_path: String, val next_path: String)
class FavoritePage(val content: List<SiteItem>?, val has_more: Boolean)
class SiteItem(val id: Long, val path: String?, val type: Int, val is_dir: Boolean, val thumb: String?, val modified: String? = null,
    val locked: RemoteLock? = null, val label_list: List<SiteLabel?>? = null, val size: Long? = null)
class FavoritePaths(val paths: List<String>)
class FavoriteStatus(val favorited: List<String>?)
class RemoveFavorite(val path: String)
data class AddFavorite(val path: String, val name: String, val size: Long, val type: Int,
    val is_dir: Boolean, val sign: String, val thumb: String, val duration: Int = 0, val password: String = "") {
    override fun toString() = "AddFavorite(已隐藏凭据)"
}
