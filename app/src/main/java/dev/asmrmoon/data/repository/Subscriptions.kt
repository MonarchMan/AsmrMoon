package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.util.UUID

/** 基线只记录观察到的版本。超出单次配额的作品不写入基线，下次仍然可领取。 */
internal data class ScanPlan(val observed: List<SeenFile>, val selected: List<SeenFile>, val left: Int)

/** 订阅结果会保存到本机，只使用固定文案和状态码，避免记录站点原始响应、路径或凭据。 */
internal fun Exception.subscriptionMessage(): String {
    val status = when (this) {
        is PasswordRequired -> return "目录需要密码，无法自动检查"
        is SiteError -> status
        is HttpException -> code()
        else -> null
    }
    return when (status) {
        401 -> "登录已失效，请重新登录后检查"
        403 -> "无权读取订阅目录，请检查访问权限"
        404 -> "订阅目录不存在，请确认目录是否已移动"
        429 -> "检查过于频繁，请稍后重试"
        else -> downloadMessage("订阅检查失败，请稍后重试")
    }
}

internal fun planScan(rule: Subscription, previous: List<SeenFile>, listing: List<SeenFile>): ScanPlan {
    val files = listing.filter { it.path.startsWith(rule.path + "/") && it.subscriptionId == rule.id &&
        classify(it.path, false) in setOf(MediaType.AUDIO, MediaType.VIDEO, MediaType.HLS) }.distinctBy { it.path }
    if (!rule.initialized) return ScanPlan(files, emptyList(), 0)
    val old = previous.associateBy { it.path }
    val candidates = files.filter { row ->
        val known = old[row.path]
        val audio = classify(row.path, false) == MediaType.AUDIO
        val included = rule.filter == "all" || rule.filter == if (audio) "audio" else "video"
        included && (known == null || row.size != null && known.size != null && row.size != known.size ||
            row.modified != null && known.modified != null && row.modified > known.modified)
    }.sortedByDescending { it.modified }
    val chosen = candidates.take(rule.batch.coerceIn(1, 20))
    val deferred = candidates.drop(chosen.size).mapTo(hashSetOf()) { it.path }
    val updates = files.filter { it.path !in deferred }.map { current ->
        val before = old[current.path]
        current.copy(size = current.size ?: before?.size,
            modified = listOfNotNull(current.modified, before?.modified).maxOrNull())
    }.filter { it != old[it.path] }
    return ScanPlan(updates, chosen, deferred.size)
}

/** 订阅检查和手动增量共用站点遍历及下载队列，网络阶段不持有发布锁。 */
internal class Subscriptions(
    private val dao: OfflineDao, private val gate: Mutex, private val queue: DownloadQueue,
    private val network: DownloadRepository, private val links: Flow<DownloadLink>,
    private val owner: StateFlow<String?>, private val protected: (String) -> Boolean
) {
    val rules = combine(dao.subscriptions(), owner) { rows, who -> rows.filter { it.owner == who } }
    private val scanning = Mutex()
    val checking = MutableStateFlow<String?>(null)

    /** 1、禁止重叠订阅，避免多个作者根对同一作品反复排队。 */
    suspend fun save(rule: Subscription) = gate.withLock {
        if (rule.owner != owner.value || rule.owner == "已保存的账号") throw ExportProblem("请等待账号恢复")
        if (!rule.path.startsWith('/') || !rule.path.drop(1).split('/').all(::safeDownloadName) ||
            protected(rule.path)) throw ExportProblem("此目录不支持自动订阅")
        require(rule.filter in setOf("all", "audio", "video") && rule.batch in 1..20)
        val current = rules.first()
        if (current.any { it.id != rule.id && (it.path == rule.path ||
                it.path.startsWith(rule.path + "/") || rule.path.startsWith(it.path + "/")) })
            throw ExportProblem("已订阅该目录或其上下级，请在订阅管理中查看")
        val existing = current.find { it.id == rule.id }
        dao.saveRule(existing?.copy(filter = rule.filter, batch = rule.batch, enabled = rule.enabled) ?: rule)
    }

    /** 2、退订仅撤销该规则派发的未完成任务，手动任务、已发布文件与播放断点保留。 */
    suspend fun remove(id: String) = gate.withLock {
        val rule = rules.first().find { it.id == id } ?: return@withLock
        dao.tasks().first().filter { it.subscriptionId == id }.forEach { queue.cancelLocked(it.id) }
        dao.removeRule(rule)
    }

    /** 3、只在 Wi-Fi 下扫描。网络条件变化、账号变更或暂停检查时丢弃未完成快照。 */
    suspend fun scan(id: String): Boolean = withContext(Dispatchers.IO) {
        scanning.withLock {
            val rule = rules.first().find { it.id == id && it.enabled } ?: return@withLock false
            checking.value = id
            try {
                if (links.first() != DownloadLink.WIFI) throw ExportProblem("等待 Wi-Fi 后检查")
                if (dao.tasks().first().any { it.subscriptionId == id }) throw ExportProblem("请先处理上次的订阅任务")
                val listing = mutableListOf<SeenFile>()
                coroutineScope {
                    val job = currentCoroutineContext().job
                    val watcher = launch {
                        links.first { it != DownloadLink.WIFI }
                        job.cancel(CancellationException("网络已切换"))
                    }
                    try {
                        network.walk(MediaEntry(rule.path, MediaType.FOLDER), {
                            if (owner.value != rule.owner || protected(rule.path)) throw ExportProblem("请重新确认访问权限")
                        }, subscriptionProtected = protected) { path, folder, version ->
                            if (!folder) listing.add(SeenFile(id, path, version.size, version.modified))
                        }
                    } finally { watcher.cancel() }
                }
                val plan = planScan(rule, dao.observed(id), listing)
                gate.withLock commit@{
                    if (rules.first().none { it == rule } || links.first() != DownloadLink.WIFI) return@commit false
                    val pending = dao.tasks().first()
                    if (pending.any { it.path == rule.path || it.covers(rule.path, rule.owner) ||
                            plan.selected.any { row -> it.covers(row.path, rule.owner) } })
                        throw ExportProblem("已有下载任务，稍后再检查")
                    val now = System.currentTimeMillis()
                    val task = if (plan.selected.isEmpty()) null else Transfer(UUID.randomUUID().toString(), rule.path,
                        MediaType.FOLDER, rule.owner, now, subscriptionId = id)
                    val children = plan.selected.map { TransferFile(requireNotNull(task).id, it.path, it.size, it.modified) }
                    val message = when {
                        !rule.initialized -> "已记录 ${plan.observed.size} 个作品，等待更新"
                        task == null -> "暂无更新"
                        else -> "已加入 ${children.size} 个" + if (plan.left > 0) "，剩余 ${plan.left} 个下次处理" else ""
                    }
                    dao.commitScan(rule.copy(initialized = true, checkedAt = now, message = message), plan.observed, task, children)
                    if (task != null) queue.wakeUp()
                    task != null
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                gate.withLock {
                    // 网络切换只中止本次扫描。等待恢复时不推进基线，也不覆盖暂停或编辑后的规则。
                    if (rules.first().any { it == rule }) {
                        val message = if (e is CancellationException) "等待 Wi-Fi 后检查" else e.subscriptionMessage()
                        dao.saveRule(rule.copy(message = message))
                    }
                }
                false
            } finally { checking.value = null }
        }
    }
}
