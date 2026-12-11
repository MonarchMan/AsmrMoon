package dev.asmrmoon.data.remote.dto

import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify

class StartPlay(val file_path: String, val duration: Double, val sign: String, val source: String) {
    val file_name = file_path.substringAfterLast('/')
    val file_type = if (classify(file_name, false) == MediaType.AUDIO) "audio" else "video"
}
class StartResult(val session_id: String?)
class PlayUpdate(val session_id: String, val duration: Double, val played_delta: Double,
    val current_time: Double? = null, val final_time: Double? = null, val max_position: Double? = null)
class Replay(val session_id: String)
