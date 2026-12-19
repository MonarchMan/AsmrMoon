package dev.asmrmoon.playback

import androidx.media3.common.PlaybackException

/** 仅跳过与当前文件有关的故障。明确的站点或 HTTP 状态优先于底层解析错误。 */
internal fun isTrackFailure(code: Int, status: Int?, missing: Boolean): Boolean = when {
    status != null -> status == 404 || status == 410
    missing -> true
    else -> when (code) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> true
        else -> false
    }
}

/** 一轮最多尝试三首不同的作品。队列较短时遇到已失败的路径就提前停止。 */
internal class FailedTracks {
    private val failed = mutableSetOf<String>()
    private var expected: String? = null

    /** 自动换曲只允许下一目标继承本轮计数一次。手动重新点播（包括重试同一首）独立计数。 */
    fun beginFailure(path: String?) {
        if (expected == null || expected != path) reset()
        expected = null
    }

    /** 自动跳转前后若被用户切到另一首，则后续错误不应继续上一轮。 */
    fun movedTo(path: String?) {
        if (path != expected) reset()
    }

    /** 只在真正执行跳转时调用，取消等待或手动重试不会占用名额。 */
    fun advance(current: String, next: String): Boolean {
        if (current == next || next in failed || failed.size >= 2) return false
        if (!failed.add(current)) return false
        expected = next
        return true
    }

    /** 正常播完或持续播放成功后，允许下一轮独立恢复。 */
    fun reset() {
        failed.clear()
        expected = null
    }
}
