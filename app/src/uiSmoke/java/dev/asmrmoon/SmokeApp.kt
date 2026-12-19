package dev.asmrmoon

import dev.asmrmoon.data.remote.NetworkClient
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import dev.asmrmoon.playback.parseSubtitles
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** UI 验收使用确定的访客目录。即便新增接口也不会透传到外网。 */
class SmokeApp : MoonApp() {
    val shareRequests = AtomicInteger()
    val streams = AtomicInteger()
    override val http by lazy {
        NetworkClient.publicClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (url.host != "asmrmoon.com" || !url.isHttps) throw IOException("测试只响应预置接口")
            if (url.encodedPath.startsWith("/api/public/share/")) shareRequests.incrementAndGet()
            if (url.encodedPath == "/sp/offline" && url.queryParameter("type") == "preview") {
                streams.incrementAndGet()
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(silence().toResponseBody("audio/wav".toMediaType())).build()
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
            val data = when (url.encodedPath) {
                "/api/public/settings" -> "{}"
                "/api/label/list" -> """{"content":[]}"""
                "/api/public/share/info" ->
                    """{"share_id":"offline","allow_preview":true,"has_password":false,"authed":true}"""
                "/api/public/share/get" ->
                    """{"item":{"name":"离线样本.wav","path":"/","is_dir":false,"preview_url":"/sp/offline?type=preview"}}"""
                "/api/fs/get" -> {
                    val buffer = Buffer()
                    request.body?.writeTo(buffer)
                    val ext = JSONObject(buffer.readUtf8()).getString("path").substringAfterLast('.')
                    """{"raw_url":"https://asmrmoon.com/sample.$ext"}"""
                }
                "/api/fs/list" -> {
                    val buffer = Buffer()
                    request.body?.writeTo(buffer)
                    when (JSONObject(buffer.readUtf8()).optString("path")) {
                        "/" -> """{"content":[{"name":"回归目录","is_dir":true}],"total":1}"""
                        "/回归目录" -> """{"content":[{"name":"夜风.mp3"},{"name":"细雨.mp3"},{"name":"说明.txt"},{"name":"样图.png"}],"total":4}"""
                        else -> """{"content":[],"total":0}"""
                    }
                }
                else -> throw IOException("离线验收未预置此请求")
            }
            val json = """{"code":200,"data":$data}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toResponseBody("application/json".toMediaType())).build()
        }.build()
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

    /** 生成 20 秒、8 kHz、单声道 16 位静音样本，真实经过 Media3 解析和渲染。 */
    private fun silence(): ByteArray {
        val samples = ByteArray(20 * 8_000 * 2)
        return Buffer().writeUtf8("RIFF").writeIntLe(36 + samples.size).writeUtf8("WAVEfmt ")
            .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(8_000).writeIntLe(16_000)
            .writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(samples.size)
            .write(samples).readByteArray()
    }
}
