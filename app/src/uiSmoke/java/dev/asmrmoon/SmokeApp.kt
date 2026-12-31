package dev.asmrmoon

import dev.asmrmoon.data.remote.NetworkClient
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.playback.parseSubtitles
import dev.asmrmoon.model.BufferDuration
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** UI 验收使用确定的访客目录。即便新增接口也不会透传到外网。 */
class SmokeApp : MoonApp() {
    /** 为本地播放验收写入可移走的短音频。站点替身为 240 秒，两者可以独立辨别。 */
    val samplePath = "/samples/testSample.wav"
    fun localSample() = runBlocking {
        check(packageName == "dev.asmrmoon.uitest")
        val file = java.io.File(filesDir, "offline/testSample.wav")
        file.parentFile!!.mkdirs()
        file.writeBytes(silence(30))
        val uri = androidx.core.content.FileProvider.getUriForFile(this@SmokeApp, "$packageName.downloads", file)
        library.offline().save(listOf(dev.asmrmoon.data.local.entity.Offline(samplePath, uri.toString(),
            file.name, file.length(), System.currentTimeMillis(), "", file.absolutePath)))
        file
    }

    fun removeSample() = runBlocking {
        library.offline().find(samplePath)?.let { library.offline().remove(it) }
    }
    /** 使用与正常页面相同的服务入口。验收进程没有联网权限，分页首请求故意失败。 */
    val pageReads = AtomicInteger()
    @Volatile private var navigationFixture = false

    /** 隔离的本机目录索引只用于导航测试。控制器始终暂停，无需用户文件和读取权限。 */
    fun navigationMedia(): String = runBlocking {
        check(packageName == "dev.asmrmoon.uitest")
        navigationFixture = true
        val dao = library.deviceMedia()
        val folder = "local:00000000-0000-0000-0000-000000000101"
        val file = "local:00000000-0000-0000-0000-000000000102"
        dao.saveFolder(dev.asmrmoon.data.local.entity.DeviceFolder(folder, "fixture", "folder", "导入目录"))
        dao.save(dev.asmrmoon.data.local.entity.DeviceMedia(file, "fixture", "media", "导入样本.wav",
            MediaType.AUDIO, folderId = folder, metadataRead = true, artist = "导入艺术家"))
        file
    }
    fun playQueue(paths: List<String>, index: Int = 0, single: Boolean = false, paged: Boolean = false) {
        checkNotNull(memory.manager).start(paths[index], paths, false, true, single,
            if (paged) dev.asmrmoon.playback.QueuePage(2, 1, "/分页") else null)
    }
    fun insertQueue(paths: List<String>) = checkNotNull(memory.manager).add(paths, false).added
    fun editQueue(id: String, anchor: String) {
        val manager = checkNotNull(memory.manager)
        manager.move(memory.plan?.current, id, anchor, false)
        manager.remove(id)
        manager.restore(id)
    }
    /** 只管理独立验收包内的固定歌单样本，复跑时也能从已中断的手势恢复。 */
    fun playlistFixture(paths: List<String>, test: () -> Unit) = runBlocking {
        check(packageName == "dev.asmrmoon.uitest")
        val names = listOf("手势样本", "收录甲", "收录乙")
        val original = preferences.destination.first()
        val previous = playlists.items.first().filter { it.name in names }
        val marked = paths.take(2).map { dev.asmrmoon.model.MediaEntry(it, MediaType.AUDIO) }
        val liked = localFavoritePaths()
        marked.forEach { favorites.setFavorite(it, false) }
        playlists.deleteAll(previous.mapTo(hashSetOf()) { it.id })
        preferences.setDestination(FavoriteDestination.LOCAL)
        val ids = names.mapIndexed { i, name -> playlists.create(name, if (i == 0) paths else emptyList()) }
        try {
            test()
            val lists = playlists.items.first().filter { it.id in ids }
            check(lists.map { it.name } == listOf("收录甲", "收录乙", "手势样本"))
            check(localFavoritePaths().intersect(paths.take(2).toSet()).isEmpty())
            check(lists.take(2).all { it.paths == listOf(paths[1], paths[0]) })
            check(lists.last().paths.take(4) == listOf(paths[1], paths[2], paths[3], paths[0]))
        } finally {
            marked.forEach { favorites.setFavorite(it, it.path in liked) }
            playlists.deleteAll(ids.toSet())
            preferences.setDestination(original)
        }
    }

    fun localQueue() = memory.localOnly(samplePath)
    fun source() = memory.opened.local.value[samplePath]
    fun pressure() = playbackPressure.value
    /** 仅隔离包使用，验证切换清理触发条件时的取消与二次确认。 */
    fun retention(days: Int) = runBlocking { preferences.changeDownloads { it.copy(retentionDays = days) } }
    val shareRequests = AtomicInteger()
    val streams = AtomicInteger()
    val downloadsRead = AtomicInteger()
    val retryPath = "/回归目录/重试样本.wav"
    /** 隔离导航验收专用，其他目录样本不展示标签。 */
    @Volatile var showTags = false
    // 取流和作品资料共用 fs/get。负数表示尚未取流，静音样本就绪后才让首次资料请求失败。
    val detailRequests = AtomicInteger(-1)
    @Volatile var inspectDeviceRequests = false
    /** 密码回填验收先拒绝一次登录，避免只验证成功分支，其他场景默认正常响应。 */
    @Volatile var rejectPasswordLogin = false
    internal val deviceRequests = AtomicInteger()
    internal val hlsSample = OfflineHlsSample()
    val pageAttempts = AtomicInteger()
    @Volatile var replies = false
    @Volatile internal var commentFixture: CommentFixture? = null
    @Volatile var reorderBody = ""

    /** 两页模拟收藏使用固定编号。首屏先出现子树，第二页才返回父目录和同前缀的独立作品。 */
    private class FavoriteGroups(val original: List<Favorite>, val grid: Boolean,
        val destination: FavoriteDestination, now: Long, private val recovery: Boolean) {
        val parent = Favorite("/回归目录", MediaType.FOLDER, now)
        val rows = listOf(
            Favorite("/回归目录/专辑", MediaType.FOLDER, now - 1),
            Favorite("/回归目录/专辑/夜风.mp3", MediaType.AUDIO, now - 2),
            Favorite("/回归目录/日光.mp4", MediaType.VIDEO, now - 3),
            parent,
            Favorite("/回归目录外/独立.mp3", MediaType.AUDIO, now - 4),
        )
        // 恢复测试只扩展站点第二页，让末端分组在首屏不可见，不给本地数据库添加占位行。
        val siteRows = if (!recovery) rows else rows + List(24) {
            Favorite("/站点曲目/练习$it.mp3", MediaType.AUDIO, now - 5 - it)
        } + listOf(
            Favorite("/末尾分组", MediaType.FOLDER, now - 29),
            Favorite("/末尾分组/林间风声.mp3", MediaType.AUDIO, now - 30),
        )
        val removed = CopyOnWriteArrayList<String>()
        val cursors = CopyOnWriteArrayList<String>()

        /** 按请求游标分页。刷新时只扣除明确移除的路径，禁止父目录删除影响子项。 */
        fun page(cursor: String?): String {
            val range = when (cursor) {
                "0" -> 0..2
                "3" -> 3..siteRows.lastIndex
                else -> throw IOException("未预置的收藏游标")
            }
            // 失败请求也计入游标轨迹，从而区分「原页重试」和「从首屏重新加载」。
            cursors.add(checkNotNull(cursor))
            if (recovery && cursor == "3" && cursors.count { it == cursor } == 1)
                throw IOException("第二页临时失败")
            val items = JSONArray()
            for (index in range) {
                val item = siteRows[index]
                if (item.path in removed) continue
                val type = when (item.kind) {
                    MediaType.FOLDER -> 1
                    MediaType.AUDIO -> 3
                    else -> 2
                }
                items.put(JSONObject().put("id", index + 1).put("path", item.path).put("type", type))
            }
            return JSONObject().put("content", items).put("has_more", cursor == "0").toString()
        }
    }

    @Volatile private var favoriteGroups: FavoriteGroups? = null
    val removedSitePaths: List<String> get() = checkNotNull(favoriteGroups).removed.toList()
    val favoritePageCursors: List<String> get() = checkNotNull(favoriteGroups).cursors.toList()
    fun siteFavoritePaths() = checkNotNull(favoriteGroups).run { siteRows.map { it.path }.toSet() - removed.toSet() }
    fun localFavoritePaths() = runBlocking { library.favorites().observe().first().map { it.path }.toSet() }
    fun favoriteGrid(enabled: Boolean) = runBlocking { preferences.setGrid(enabled) }

    /** 仅在离线包暂存首页样本，直接写历史，不启动播放。父目录的子项排在最前，用于验证先归组再截取。 */
    fun withListenPreview(checkUi: () -> Unit) = runBlocking {
        check(packageName == "dev.asmrmoon.uitest")
        val dao = library.favorites()
        val saved = dao.observe().first()
        val recent = history.recent.value
        val now = System.currentTimeMillis()
        val rows = listOf(
            Favorite("/听听验收/收藏1/归组子项.mp3", MediaType.AUDIO, now),
            Favorite("/听听验收/收藏1", MediaType.FOLDER, now - 1),
        ) + (2..12).map { Favorite("/听听验收/列表/收藏$it.mp3", MediaType.AUDIO, now - it) }
        try {
            for (row in rows) dao.add(row)
            history.clearRecent()
            for (i in 18 downTo 1) history.record("/听听验收/作者$i/作品$i.mp3")
            checkUi()
        } finally {
            for (row in rows) if (saved.none { it.path == row.path }) dao.remove(row.path)
            history.clearRecent()
            recent.asReversed().forEach(history::record)
        }
    }

    /** 临时固定为本地收藏，确保从站点列表打开的详情不会误用全局默认值。 */
    fun seedFavoriteGroups(recovery: Boolean = false) = runBlocking {
        check(packageName == "dev.asmrmoon.uitest" && favoriteGroups == null)
        val dao = library.favorites()
        val fixture = FavoriteGroups(dao.observe().first(), preferences.grid.first(),
            preferences.destination.first(), System.currentTimeMillis(), recovery)
        favoriteGroups = fixture
        preferences.setGrid(false)
        preferences.setDestination(FavoriteDestination.LOCAL)
        // 常规回归也会在这个测试目录中收藏单曲，暂存它们，保证用例按任意顺序运行。
        fixture.original.filter { it.path.startsWith("/回归目录/") }.forEach { dao.remove(it.path) }
        for (row in fixture.rows) {
            dao.remove(row.path)
            dao.add(row)
        }
    }

    /** 仅恢复样本覆盖的路径，即使和前一项验收同名也保留原始收藏时间。 */
    fun clearFavoriteGroups() = runBlocking {
        val fixture = favoriteGroups ?: return@runBlocking
        favoriteGroups = null
        val dao = library.favorites()
        for (row in fixture.rows) dao.remove(row.path)
        fixture.original.forEach { dao.add(it) }
        preferences.setGrid(fixture.grid)
        preferences.setDestination(fixture.destination)
    }

    override val http by lazy {
        NetworkClient.publicClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            // 在过滤未预置接口前检查本机引用。只记录计数，禁止把授权地址或请求内容打进验收报告。
            if (inspectDeviceRequests && request.containsDeviceReference()) deviceRequests.incrementAndGet()
            val url = request.url
            if (url.host !in setOf("asmrmoon.com", "moonchat.asmrmoon.com") || !url.isHttps)
                throw IOException("测试只响应预置接口")
            hlsSample.response(request)?.let { return@addInterceptor it }
            if (url.encodedPath.startsWith("/api/public/share/")) shareRequests.incrementAndGet()
            if (url.encodedPath == "/sample.wav" || url.encodedPath == "/retry.wav") {
                if (url.encodedPath == "/retry.wav") detailRequests.compareAndSet(-1, 0)
                downloadsRead.incrementAndGet()
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(silence().toResponseBody("audio/wav".toMediaType())).build()
            }
            if (url.encodedPath == "/sp/offline" && url.queryParameter("type") == "preview") {
                streams.incrementAndGet()
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(silence(360).toResponseBody("audio/wav".toMediaType())).build()
            }
            if (url.encodedPath == "/sample.txt" || url.encodedPath == "/sample.png") {
                val bytes = if (url.encodedPath.endsWith("txt")) "离线附件正文".toByteArray()
                else ByteArrayOutputStream().use { stream ->
                    Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(0xff5d63a0.toInt())
                        compress(Bitmap.CompressFormat.PNG, 100, stream)
                        recycle()
                    }
                    stream.toByteArray()
                }
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(bytes.toResponseBody()).build()
            }
            val data = commentFixture?.respond(request) ?: when (url.encodedPath) {
                // 仅在无网络权限的验收包内使用，模拟第二页失败和跨类型收藏的相邻关系。
                "/api/auth/login/hash" -> """{"token":"fixture"}"""
                "/api/auth/logout" -> "{}"
                "/api/me" -> """{"username":"fixture","disabled":false}"""
                "/api/moonchat/user_ticket" -> """{"ticket":"fixture","expires_at":4096000000}"""
                "/api/v1/me" -> """{"settings":{"notify":{"reply":$replies}}}"""
                "/api/v1/me/comments" -> """{"items":[]}"""
                "/api/v1/me/settings" -> {
                    val body = Buffer()
                    request.body?.writeTo(body)
                    replies = JSONObject(body.readUtf8()).getJSONObject("notify").getBoolean("reply")
                    """{"notify":{"reply":$replies}}"""
                }
                "/api/v1/notifications/unread_count" -> """{"count":0}"""
                "/api/v1/notifications" -> if (url.queryParameter("cursor") == null) {
                    """{"items":[{"id":"a","read":true,"kind":"system"}],"next_cursor":"cursor2"}"""
                } else {
                    if (url.queryParameter("cursor") != "cursor2" || pageAttempts.incrementAndGet() == 1)
                        throw IOException("第二页临时失败")
                    """{"items":[{"id":"b","read":true,"kind":"mention"}]}"""
                }
                "/api/favorite/authors" -> """[{"author":"收藏作者甲","count":3},{"author":"收藏作者乙","count":1}]"""
                "/api/favorite/list" -> favoriteGroups?.page(url.queryParameter("cursor"))
                    ?: """{"content":[{"id":101,"path":"/a.mp4","type":2},{"id":102,"path":"/b.mp3","type":3},{"id":103,"path":"/c.mp4","type":2}],"has_more":false}"""
                "/api/favorite/remove" -> {
                    val fixture = favoriteGroups ?: throw IOException("未启用收藏样本")
                    val body = Buffer()
                    request.body?.writeTo(body)
                    fixture.removed.add(JSONObject(body.readUtf8()).getString("path"))
                    "{}"
                }
                "/api/favorite/reorder" -> {
                    val body = Buffer()
                    request.body?.writeTo(body)
                    reorderBody = body.readUtf8()
                    "{}"
                }
                "/api/public/settings" -> "{}"
                "/api/label/list" -> if (showTags)
                    """{"content":[{"id":303,"name":"测试 / 标签 #1%"},{"id":304,"name":"标签乙"}]}"""
                    else """{"content":[]}"""
                "/api/label_file_binding/get_file_by_label" ->
                    """[{"id":305,"path":"/测试/作者 #1%","type":1,"is_dir":true},{"id":306,"path":"/测试/曲目.wav","type":3}]"""
                "/api/public/share/info" ->
                    """{"share_id":"offline","allow_preview":true,"has_password":false,"authed":true}"""
                "/api/public/share/get" ->
                    """{"item":{"name":"离线样本.wav","path":"/","is_dir":false,"preview_url":"/sp/offline?type=preview"}}"""
                "/api/fs/get" -> {
                    val buffer = Buffer()
                    request.body?.writeTo(buffer)
                    val path = JSONObject(buffer.readUtf8()).getString("path")
                    when (path) {
                        hlsSample.path -> hlsSample.metadata()
                        retryPath -> retryMetadata()
                        // 详情首屏放不下评论入口，返回时才可区分保持阅读位置与重建回顶。
                        "/测试/作者 #1%/音轨46.wav" -> JSONObject()
                            .put("raw_url", "https://asmrmoon.com/sample.wav")
                            .put("readme", (1..18).joinToString("\n") { "独立详情的阅读位置样本 $it" })
                            .toString()
                        else -> """{"raw_url":"https://asmrmoon.com/sample.${path.substringAfterLast('.')}"}"""
                    }
                }
                "/api/fs/search" -> """{"content":[{"name":"moonlight.wav","parent":"/回归目录"}],"total":1}"""
                "/api/fs/list" -> {
                    val buffer = Buffer()
                    request.body?.writeTo(buffer)
                    val params = JSONObject(buffer.readUtf8())
                    val path = params.optString("path")
                    when (path) {
                        "/中文音声" -> updateSample(null)
                        in (1..11).map { "/中文音声/样本作者$it" } -> updateSample(path.substringAfterLast("作者").toInt())
                        "/测试/作者 #1%" -> {
                            val start = (params.getInt("page") - 1) * 40
                            val entries = JSONArray()
                            for (n in start + 1..minOf(start + 40, 46)) entries.put(JSONObject().put("name", "音轨$n.wav"))
                            JSONObject().put("total", 46).put("content", entries).toString()
                        }
                        "/测试/作者 #1%/合辑" -> """{"content":[{"name":"合辑作品.wav"},{"name":"同级作品.wav"}],"total":2}"""
                        "/" -> """{"content":[{"name":"回归目录","is_dir":true}],"total":1}"""
                        "/分页" -> {
                            if (pageReads.incrementAndGet() == 1) throw IOException("模拟续页断网")
                            """{"content":[{"name":"跨页.wav"},{"name":"视频.mp4"},{"name":"跨页.wav"}],"total":43}"""
                        }
                        "/回归目录" -> if (navigationFixture)
                            """{"content":[{"name":"夜风.mp3","modified":"2025-06-01"},{"name":"细雨.mp3","size":4194304},{"name":"moonlight.wav"}],"total":3}"""
                        else """{"content":[{"name":"夜风.mp3","modified":"2025-06-01"},{"name":"细雨.mp3","size":4194304},{"name":"说明.txt"},{"name":"样图.png"}],"total":4}"""
                        else -> """{"content":[],"total":0}"""
                    }
                }
                else -> throw IOException("离线验收未预置此请求")
            }
            val json = if (rejectPasswordLogin && url.encodedPath == "/api/auth/login/hash") {
                """{"code":401,"message":"unauthorized"}"""
            } else """{"code":200,"data":$data}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toResponseBody("application/json".toMediaType())).build()
        }.build()
    }

    /** 十一位作者各有四条静音音轨。只有被全部预览排除的末位作者含有视频。 */
    private fun updateSample(author: Int?): String {
        val items = JSONArray()
        fun row(name: String, minute: Int, folder: Boolean = false) {
            items.put(JSONObject().put("name", name).put("is_dir", folder)
                .put("modified", "2025-06-01T06:${minute}:00Z"))
        }
        if (author == null) {
            for (n in 1..11) row("样本作者$n", 54 - n, true)
        } else {
            for (n in 1..4) row("试听$author-$n.wav", 50 - author + n)
            if (author == 11) row("末位短片.mp4", 20)
        }
        return JSONObject().put("total", items.length()).put("content", items).toString()
    }

    /** 仅对重试样本模拟一次失败。成功时保留足够长的正文，便于验证滚到顶部后继续下滑收起。 */
    private fun retryMetadata(): String {
        if (detailRequests.get() >= 0) {
            when (detailRequests.incrementAndGet()) {
                1 -> throw IOException("作品资料暂时不可用")
                2 -> Thread.sleep(600) // 只延迟验收包的网络工作线程，供真机观察加载环。
            }
        }
        return JSONObject().put("raw_url", "https://asmrmoon.com/retry.wav")
            .put("header", "作品资料已恢复")
            .put("readme", (1..24).joinToString("\n") { "第 ${it} 段 · 静音样本的作品说明" }).toString()
    }

    /** 在真机调用 Media3 的解析器，验证出现、消失及向前拖回后的时间索引。 */
    fun verifyCaptions() {
        val examples = mapOf(
            "srt" to "1\n00:00:01,000 --> 00:00:02,000\n字幕\n\n",
            "vtt" to "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n字幕\n\n",
            "ass" to "[Script Info]\nTitle: Smoke\n[Events]\nFormat: Start, End, Text\nDialogue: 0:00:01.00,0:00:02.00,字幕\n"
        )
        examples.forEach { (ext, text) ->
            val result = parseSubtitles("/样本.mp4", "/样本.$ext", text.toByteArray())
            check(result.textAt(0).isEmpty() && result.textAt(1500) == "字幕")
            check(result.textAt(2100).isEmpty() && result.textAt(1200) == "字幕")
        }
    }

    /** 仅供验收线程修改隔离包的偏好，复用正常应用的持久化路径。 */
    fun setBufferMinutes(minutes: Int) = runBlocking {
        preferences.setBufferDuration(BufferDuration.fromMinutes(minutes))
    }

    /** 分享预览使用长于五分钟上限的静音样本，避免把播到文件末尾当作停止预读。 */
    private fun silence(seconds: Int = 240): ByteArray {
        val samples = ByteArray(seconds * 8_000 * 2)
        return Buffer().writeUtf8("RIFF").writeIntLe(36 + samples.size).writeUtf8("WAVEfmt ")
            .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(8_000).writeIntLe(16_000)
            .writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(samples.size)
            .write(samples).readByteArray()
    }
}
