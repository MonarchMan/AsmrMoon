package dev.asmrmoon

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.session.MediaController
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.playback.queueItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Request
import okio.Buffer

/** 检查站点替身收到的 URL 与可重复读取的请求体，包含编码后的文档地址与本机标识。 */
internal fun Request.containsDeviceReference(): Boolean {
    val buffer = Buffer()
    body?.takeUnless { it.isOneShot() || it.isDuplex() }?.writeTo(buffer)
    val text = Uri.decode(url.toString() + "\n" + buffer.readUtf8()).orEmpty()
    return listOf("local:", "content:", "moon://device", "Moon-Audio", "Moon-Video").any { text.contains(it, true) }
}

/**
 * 仅在显式指定验收阶段且隔离包已获两份静音样本的持久授权时运行。
 * 第二次启动只核验服务冷恢复，不能由测试主动重建队列、选曲或写断点。
 */
fun SmokeApp.verifyDevicePlayback(player: MediaController, restoreOnly: Boolean, report: (String) -> Unit) =
    runBlocking(Dispatchers.IO) {
        check(packageName == "dev.asmrmoon.uitest" && inspectDeviceRequests)
        report("核对已授权的本机音频和视频样本")
        val files = deviceMedia.entries.first()
        val audio = files.single { it.name == "Moon-Audio.m4a" && it.kind == MediaType.AUDIO }
        val video = files.single { it.name == "Moon-Video.mp4" && it.kind == MediaType.VIDEO }
        check(deviceMedia.uriFor(audio.path) != null && deviceMedia.uriFor(video.path) != null)
        val order = listOf("/samples/online.wav", samplePath, audio.path, video.path)

        /** 统一在主线程访问控制器。必须观察到实际进度推进，不能以 seek 的预估位置作为播放成功。 */
        suspend fun await(description: String, condition: MediaController.() -> Boolean) {
            report(description)
            withTimeout(12_000) {
                while (!withContext(Dispatchers.Main) {
                    check(player.playerError == null)
                    player.condition()
                }) delay(80)
            }
        }

        if (!restoreOnly) {
            // 1、复用站点替身和验收包私有的 30 秒静音下载，两个本机样本只读。
            report("创建包含在线、下载和本机音视频的混合队列")
            if (library.offline().find(samplePath) == null) localSample()
            withTimeout(10_000) { downloads.files.first { samplePath in it } }
            withContext(Dispatchers.Main) {
                player.setMediaItems(order.map { queueItem(it, localOnly = it == samplePath) }, 0, 0)
                player.prepare()
                player.play()
            }
            await("站点替身应使用在线入口") {
                isPlaying && currentPosition > 350 && duration == 240_000L && memory.opened.local.value[order[0]] == false
            }
            withContext(Dispatchers.Main) { player.seekToNextMediaItem() }
            await("下载样本应保留纯离线约束") {
                isPlaying && currentPosition > 350 && duration == 30_000L && localQueue() && source() == true
            }

            // 2、跳转后分别核对轨道和实际数据来源。切走音频时保存它的断点，最后停在视频中段。
            withContext(Dispatchers.Main) { player.seekToNextMediaItem() }
            await("读取本机音轨并恢复下载速度") {
                currentMediaItem?.mediaId == audio.path && isPlaying && currentPosition > 350 &&
                    currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && memory.opened.local.value[audio.path] == true &&
                    pressure() == 0
            }
            withContext(Dispatchers.Main) { player.seekTo(12_000) }
            await("本机音频拖动后继续播放") { currentPosition in 12_350L..20_000L && isPlaying }
            withContext(Dispatchers.Main) { player.seekToNextMediaItem() }
            await("读取本机视频轨道并保存前一首断点") {
                currentMediaItem?.mediaId == video.path && isPlaying && currentPosition > 350 &&
                    currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && memory.opened.local.value[video.path] == true &&
                    memory.position(audio.path) in 12_000L..20_000L && pressure() == 0
            }
            withContext(Dispatchers.Main) { player.seekTo(24_000) }
            await("本机视频拖动后继续播放") { currentPosition in 24_350L..32_000L && isPlaying }
            withContext(Dispatchers.Main) { player.pause() }
        }

        // 3、首次运行与下一进程检查相同条件。保留暂停队列，供后续手动点播验证。
        await("核对混合队列顺序、纯离线来源、标题和两个独立断点") {
            !playWhenReady && currentMediaItem?.mediaId == video.path && localQueue() &&
                List(mediaItemCount) { getMediaItemAt(it).mediaId } == order &&
                currentMediaItem?.mediaMetadata?.title?.toString() == video.title &&
                currentPosition in 24_000L..32_000L && memory.position(video.path) in 24_000L..32_000L &&
                memory.position(audio.path) in 12_000L..20_000L
        }
        report("本机标识、授权地址和文件名不得传给站点")
        check(deviceRequests.get() == 0)
    }
