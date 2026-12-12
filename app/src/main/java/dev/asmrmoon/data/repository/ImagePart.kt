package dev.asmrmoon.data.repository

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/** 只上传重新编码的图片，不透传本地文件名。 */
internal fun ByteArray.asJpeg() = MultipartBody.Part.createFormData("file", "image.jpg",
    toRequestBody("image/jpeg".toMediaType()))
