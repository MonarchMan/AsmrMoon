package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.MediaType

/** 变更包含版本更新和恢复，失效数是同步结束后的总量，失败数按独立授权统计。 */
internal data class DeviceRefreshResult(val added: Int, val updated: Int, val unavailable: Int, val failed: Int)

/** 只允许将固定文案传给界面，不携带原始地址和提供方错误。 */
internal class DeviceRelinkIssue(message: String) : IllegalArgumentException(message)

/** 同一条记录即使选中了同名、同大小的文件也需要重读元数据。新位置先作为单选文件，扫描后再归组。 */
internal fun DeviceMedia.relinked(item: DeviceMedia, duplicate: Boolean): DeviceMedia {
    if (!unavailable) throw DeviceRelinkIssue("文件已恢复，无需重新定位")
    if (item.kind != kind) throw DeviceRelinkIssue(if (kind == MediaType.AUDIO) "请选择一个音频文件" else "请选择一个视频文件")
    if (duplicate) throw DeviceRelinkIssue("该文件已在本地媒体中")
    return item.copy(id = id, addedAt = addedAt, revision = revision + 1)
}

/** 增量提交不含未变化的行。扫描期间文件元数据若已补齐，提交时按版本保护。 */
internal data class DeviceDelta(val folders: List<DeviceFolder>, val files: List<DeviceMedia>, val result: DeviceRefreshResult)

/** 同一次刷新汇总所有根目录，再判断缺失，避免从另一个授权根可见的文件被误判失效。 */
internal class DeviceRefresh(private val before: DeviceTree) {
    private val directories = before.folders.associateByTo(linkedMapOf()) { it.id }
    private val visible = hashSetOf<String>()
    private val retry = hashSetOf<String>()
    private val treeFiles = linkedMapOf<Pair<String, String>, DeviceMedia>()
    private val direct = mutableMapOf<String, DeviceMedia>()
    private var failures = 0

    /** 已发现的新目录也作为下一个授权根的候选，确保重叠部分不会生成第二个目录 ID。 */
    fun knownFolders() = directories.values.toList()

    /** 文档 ID 只在相同提供方内唯一。 */
    fun include(tree: DeviceTree) {
        for (dir in tree.folders) {
            directories[dir.id] = dir
            visible.add(dir.id)
        }
        for (file in tree.files) treeFiles[file.authority to file.documentId] = file
    }

    /** 临时失败的树沿用已有状态，避免提供方加载中的空列表造成成批误报。 */
    fun failedTree(root: DeviceFolder, unavailable: Boolean) {
        failures++
        if (!unavailable) retry.add(root.id)
    }

    fun covered(file: DeviceMedia): Boolean = (file.authority to file.documentId) in treeFiles
    fun includeDirect(id: String, file: DeviceMedia) { direct[id] = file }
    fun failedFile() { failures++ }

    /** 1、完整快照优先。独立单选或独立子树可读时，即使父授权丢失也保留播放入口。 */
    fun changes(sameFile: (DeviceMedia, DeviceMedia) -> Boolean): DeviceDelta {
        val known = before.files.associateBy { it.authority to it.documentId }
        val visited = hashSetOf<String>()
        val changed = mutableListOf<DeviceMedia>()
        val candidates = direct.entries.groupBy { it.value.fileName to it.value.size }
        val oldById = before.files.associateBy { it.id }
        var added = 0
        for (file in treeFiles.values) {
            // 1.a、跨提供方仅合并已核实为同一文件的单选记录。同名、同大小本身不是充分条件。
            val old = known[file.authority to file.documentId]
                ?: candidates[file.fileName to file.size]?.firstOrNull {
                    it.key !in visited && sameFile(it.value, file)
                }?.let { oldById[it.key] }
            if (old == null) {
                added++
                changed.add(file)
            } else {
                visited.add(old.id)
                val merged = old.copy(authority = file.authority, documentId = file.documentId).mergeDocument(file)
                if (merged != old) changed.add(merged)
            }
        }

        // 2、目录暂不可读时保留其旧子树。明确失效时保留 ID 和旧资料，只有确实恢复才重新提取。
        val children = before.folders.groupBy { it.parentId }
        val pending = ArrayDeque(retry)
        while (pending.isNotEmpty()) {
            for (dir in children[pending.removeFirst()].orEmpty()) {
                if (dir.id !in visible && retry.add(dir.id)) pending.add(dir.id)
            }
        }
        var unavailable = 0
        for (old in before.files) {
            if (old.id in visited) continue
            val file = direct[old.id]
            val row = when {
                old.folderId in retry && !old.unavailable -> old
                file != null -> old.copy(authority = file.authority, documentId = file.documentId,
                    treeUri = null, folderId = null).mergeDocument(file)
                old.folderId in retry -> old
                else -> old.copy(unavailable = true)
            }
            if (row.unavailable) unavailable++
            if (row != old) changed.add(row)
        }

        // 3、独立授权的子目录若已脱离旧父目录，从本地媒体根层继续展示。
        val previous = before.folders.associateBy { it.id }
        val folders = directories.values.mapNotNull { folder ->
            val row = when {
                folder.id in visible && folder.treeUri != null && folder.parentId !in visible -> folder.copy(parentId = null)
                folder.id in visible || folder.id in retry -> folder
                else -> folder.copy(unavailable = true)
            }
            row.takeIf { it != previous[folder.id] }
        }
        val updated = changed.count { !it.unavailable } - added
        return DeviceDelta(folders, changed, DeviceRefreshResult(added, updated, unavailable, failures))
    }
}
