package dev.asmrmoon.playback

import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import dev.asmrmoon.data.repository.AttachmentProblem
import dev.asmrmoon.domain.attachmentText

/** 仅在当前会话内绑定逻辑路径，选择字幕不替换 MediaItem，不打断缓冲或重建队列。 */
internal class ExternalSubtitles(val video: String, val path: String, val textAt: (Long) -> String)

/** Media3 负责字幕语法与时间索引，界面统一呈现纯文本。IO 与解析都由调用方调离主线程。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun parseSubtitles(video: String, path: String, bytes: ByteArray): ExternalSubtitles {
    val text = attachmentText(bytes)
    val extension = path.substringAfterLast('.').lowercase()
    // 1、过多重叠的 ASS 对白会产生大量中间事件，另设条数上限。
    if (text.lineSequence().any { it.length > 16384 } ||
        extension == "ass" && text.lineSequence().count { it.startsWith("Dialogue:", true) } > 2000 ||
        text.lineSequence().count { "-->" in it } > 8000) throw AttachmentProblem("字幕内容过长")
    val parser: SubtitleParser = when (extension) {
        "srt" -> SubripParser()
        "vtt" -> WebvttParser()
        "ass" -> SsaParser()
        else -> throw AttachmentProblem("不支持此字幕格式")
    }
    val utf8 = text.toByteArray()
    val timeline = parser.parseToLegacySubtitle(utf8, 0, utf8.size)
    if (timeline.eventTimeCount == 0) throw AttachmentProblem("没有可显示的字幕")
    // 2、用播放器的毫秒位置查找微秒索引。暂停拖动、倍速和回退无需单独维护字幕时钟。
    return ExternalSubtitles(video, path) { position ->
        timeline.getCues(position * 1000).take(3).mapNotNull { it.text?.toString()?.take(512) }.joinToString("\n")
    }
}
