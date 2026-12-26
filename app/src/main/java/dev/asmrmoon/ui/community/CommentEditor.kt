package dev.asmrmoon.ui.community

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.asmrmoon.data.repository.Discussion
import dev.asmrmoon.data.repository.Face
import dev.asmrmoon.data.repository.Mention
import dev.asmrmoon.data.repository.encodeComment
import dev.asmrmoon.data.repository.faces
import dev.asmrmoon.model.Comment
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 由当前账号的资源评论页持有，收起面板或改换回复对象不丢失正文和选区。图片不写入系统保存状态。 */
internal class CommentDraft {
    var field by mutableStateOf(TextFieldValue())
    var faces by mutableStateOf<List<Face>>(emptyList())
    val selected = mutableListOf<Mention>()
    var image by mutableStateOf<ByteArray?>(null)
        private set
    var uploaded: String? = null

    /** 更换或移除图片时丢弃上次的上传地址，避免重试发错附件。 */
    fun attach(bytes: ByteArray?) {
        image = bytes
        uploaded = null
    }

    /** 普通工具替换选区，提及候选还要覆盖光标前的搜索词。 */
    fun insert(value: String, start: Int = field.selection.min) {
        val text = field.text.replaceRange(start, field.selection.max, value)
        field = TextFieldValue(text, TextRange(start + value.length))
    }

    /** 仅在发表或回复成功后调用。 */
    fun clear() {
        field = TextFieldValue()
        selected.clear()
        faces = emptyList()
        attach(null)
    }
}

/** 发表与回复共用底部编辑器，其他操作不读取或清理发言草稿。提交由页面协调权限与局部更新。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Editor(
    session: Discussion, action: String, target: Comment?, draft: CommentDraft, prepare: suspend (Uri) -> ByteArray,
    cancelReply: () -> Unit, close: () -> Unit, submit: suspend (String, Comment?, String) -> Unit, done: () -> Unit,
) {
    if (action != "回复" && action != "发表") {
        if (target != null) key(action, target.id) {
            ConfirmCommentAction(action, target, close, submit, done)
        }
        return
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try { draft.attach(prepare(uri)); error = null }
                catch (e: Exception) { ensureActive(); error = "无法读取图片" }
                finally { busy = false }
            }
        }
    }
    val field = draft.field
    val length = field.text.codePointCount(0, field.text.length)
    val blockedImage = draft.image != null && !session.allowImages
    val canSend = !busy && !blockedImage && length <= session.maxLength &&
        (field.text.isNotBlank() || draft.image != null) && (action != "回复" || target != null)
    fun send() {
        if (!canSend || busy) return
        busy = true
        error = null
        scope.launch {
            try {
                // 1、确认发送才上传图片。提及和表情编码后的真实长度可能大于输入框计数。
                var content = encodeComment(field.text, draft.selected, draft.faces)
                if (content.codePointCount(0, content.length) <= session.maxLength) {
                    draft.image?.let { image ->
                        val url = draft.uploaded ?: session.upload(image).also { draft.uploaded = it }
                        content += "\n![]($url)"
                    }
                }
                if (content.codePointCount(0, content.length) > session.maxLength) {
                    error = "加上图片或提及后内容过长，请缩短评论"
                    return@launch
                }
                // 2、失败时保留文字和已上传的地址。成功只清理本次发言草稿。
                submit(action, target, content)
                draft.clear()
                done()
            } catch (e: Exception) {
                ensureActive()
                error = describe(e)
            } finally { busy = false }
        }
    }

    val short = isShortLandscape()
    val sheet = rememberBottomSheetState(initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || !busy })
    fun dismiss() {
        if (busy) return
        draft.field = draft.field.copy(composition = null)
        close()
    }
    // 3、面板独立管理键盘和系统栏。横屏键盘上方可能只剩一行，所有操作共用一个滚动区。
    ModalBottomSheet(onDismissRequest = ::dismiss, sheetState = sheet, sheetGesturesEnabled = !busy,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !busy, shouldDismissOnClickOutside = !busy),
        contentWindowInsets = { WindowInsets.safeDrawing }, containerColor = colors.surface,
        dragHandle = if (short) null else ({ BottomSheetDefaults.DragHandle() }),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), scrimColor = Color.Black.copy(alpha = .32f)) {
        val focus = LocalFocusManager.current
        val requester = remember { FocusRequester() }
        LaunchedEffect(sheet) {
            snapshotFlow { sheet.currentValue }.first { it == SheetValue.Expanded }
            if (!preview && !busy) requester.requestFocus()
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(bottom = if (short) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NameText(if (target == null) "写评论" else "回复 ${target.author?.name?.ifBlank { null } ?: "匿名"}",
                    Modifier.weight(1f), fontSize = MaterialTheme.typography.titleMedium.fontSize)
                TextButton({
                    focus.clearFocus()
                    scope.launch { sheet.hide(); if (!sheet.isVisible) dismiss() }
                }, enabled = !busy) { Text("收起") }
                Button(::send, enabled = canSend) { Text(if (busy) "处理中" else "发送") }
            }
            if (target != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val quoted = remember(target.html) { plain(target.html?.take(1024)) }
                NameText(quoted, Modifier.weight(1f), color = colors.onSurfaceVariant)
                TextButton(cancelReply, enabled = !busy) { Text("取消回复") }
            }
            (if (blockedImage) "当前页面不允许图片，请移除后再发送" else error)?.let {
                Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            if (preview) {
                val content = remember(field.text) { previewComment(field.text) }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = colors.surfaceVariant) {
                    if (content.isBlank()) Text(if (draft.image == null) "尚未输入内容" else "图片评论", Modifier.padding(12.dp))
                    else Text(content, Modifier.padding(12.dp))
                }
            } else {
                OutlinedTextField(field, { draft.field = it; error = null }, Modifier.fillMaxWidth().focusRequester(requester),
                    enabled = !busy, label = { Text("评论内容") }, minLines = if (short) 1 else 2, maxLines = 5,
                    shape = RoundedCornerShape(16.dp))
                CommentTools(session, draft, busy, { picker.launch("image/*") }) { error = it }
            }
            draft.image?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(it, "待发送图片", Modifier.size(76.dp))
                    if (!preview) TextButton({ draft.attach(null); error = null }, enabled = !busy) { Text("移除图片") }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedPicker(listOf("撰写", "预览"), if (preview) 1 else 0) { index ->
                    if (!busy) {
                        if (index == 1) focus.clearFocus()
                        preview = index == 1
                    }
                }
                Text("$length / ${session.maxLength}", Modifier.weight(1f),
                    color = if (length > session.maxLength) colors.error else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private val mentionWord = Regex("""@[^@\s]{0,32}$""")

/** 只请求当前光标前的提及词。候选随词更新，输入法组词期间不搜索也不替换选区。 */
@Composable
private fun CommentTools(session: Discussion, draft: CommentDraft, busy: Boolean, pickImage: () -> Unit,
    onError: (String?) -> Unit) {
    val field = draft.field
    val editing = !busy && field.composition == null
    val mention = if (editing && field.selection.collapsed) mentionWord.find(field.text.take(field.selection.start)) else null
    var choices by remember(mention?.value) { mutableStateOf<List<Mention>>(emptyList()) }
    var showFaces by remember { mutableStateOf(false) }
    LaunchedEffect(session, mention?.value) {
        if (mention != null) {
            delay(300)
            try { choices = session.mentions(mention.value.drop(1)) }
            catch (e: Exception) { ensureActive(); onError(describe(e)) }
        }
    }
    LaunchedEffect(session, showFaces) {
        if (showFaces && draft.faces.isEmpty()) {
            try { draft.faces = session.emoji().faces() }
            catch (e: Exception) { ensureActive(); onError(describe(e)) }
        }
    }
    if (mention != null && choices.isNotEmpty()) LazyRow {
        items(choices) { person ->
            TextButton({
                draft.selected.removeAll { it.name == person.name }
                draft.selected.add(person)
                draft.insert("@${person.name} ", mention.range.first)
            }, enabled = editing) { Text("@${person.name}") }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ draft.insert("@") }, enabled = editing) { Text("@ 提及") }
        TextButton({ showFaces = !showFaces }, enabled = !busy) { Text("表情") }
        if (session.allowImages) TextButton(pickImage, enabled = !busy) { Text("图片") }
        CommentFormat.entries.forEach { tool ->
            TextButton({ draft.field = field.formatComment(tool); onError(null) }, enabled = editing) { Text(tool.title) }
        }
    }
    if (showFaces) LazyRow {
        items(draft.faces) { face ->
            TextButton({ draft.insert(face.value) }, enabled = editing) {
                if (face.image == null) Text(face.value) else AsyncImage(face.image, face.label, Modifier.size(36.dp))
            }
        }
    }
}

/** 举报原因按本次目标独立保存。赞踩重复点击表示取消，所有操作都须明确确认。 */
@Composable
private fun ConfirmCommentAction(action: String, target: Comment, close: () -> Unit,
    submit: suspend (String, Comment?, String) -> Unit, done: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val undo = action == "赞" && target.my_vote == 1 || action == "踩" && target.my_vote == -1
    FormDialog(onDismissRequest = { if (!busy) close() }, title = { Text(if (undo) "取消$action" else action) },
        text = {
            Column {
                Text(remember(target.html) { plain(target.html?.take(1024)) }, maxLines = 3)
                if (action == "举报") OutlinedTextField(reason, { reason = it; error = null },
                    enabled = !busy, label = { Text("举报原因") }, maxLines = 5)
                error?.let { Text(it, color = colors.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && (action != "举报" || reason.isNotBlank()), onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    try { submit(action, target, reason); done() }
                    catch (e: Exception) { ensureActive(); error = describe(e) }
                    finally { busy = false }
                }
            }) { Text(if (busy) "提交中" else "确认") }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("取消") } })
}
