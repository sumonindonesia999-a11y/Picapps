package com.example.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object ImageHelper {

    suspend fun copyAndDownscaleAttachment(context: Context, uri: Uri): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val inputStream = context.contentResolver.openInputStream(uri) ?: return@withContext null
                val rawBitmap = inputStream.use { BitmapFactory.decodeStream(it) } ?: return@withContext null
                val scaled = scaleBitmap(rawBitmap, maxDimension = 1024)
                val dir = File(context.filesDir, "attachments").apply { mkdirs() }
                val file = File(dir, "att_${UUID.randomUUID()}.jpg")
                FileOutputStream(file).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                if (scaled !== rawBitmap) rawBitmap.recycle()
                file.absolutePath
            }.getOrNull()
        }

    suspend fun saveGeneratedBitmap(context: Context, bitmap: Bitmap): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.filesDir, "generated").apply { mkdirs() }
                val file = File(dir, "gen_${UUID.randomUUID()}.png")
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                file.absolutePath
            }.getOrNull()
        }

    suspend fun loadBitmapFromPath(path: String?): Bitmap? =
        withContext(Dispatchers.IO) {
            if (path.isNullOrBlank()) return@withContext null
            val file = File(path)
            if (!file.exists()) return@withContext null
            BitmapFactory.decodeFile(file.absolutePath)
        }

    suspend fun encodeBitmapToDataUri(bitmap: Bitmap): String =
        withContext(Dispatchers.IO) {
            val scaled = scaleBitmap(bitmap, maxDimension = 1024)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            val base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$base64"
        }

    suspend fun saveImageToGallery(context: Context, localPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sourceFile = File(localPath)
                require(sourceFile.exists()) { "Image file no longer exists on device." }
                val fileName = "PrismChat_${System.currentTimeMillis()}.png"

                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_PICTURES}/PrismChat"
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }

                val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = resolver.insert(collection, values)
                    ?: error("Failed to create MediaStore entry for image.")

                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("Failed to open output stream for gallery image.")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }

                fileName
            }
        }

    suspend fun saveGeneratedVideoBytes(context: Context, videoBytes: ByteArray): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.filesDir, "videos").apply { mkdirs() }
                val file = File(dir, "vid_${UUID.randomUUID()}.mp4")
                FileOutputStream(file).use { out ->
                    out.write(videoBytes)
                }
                file.absolutePath
            }.getOrNull()
        }

    suspend fun saveVideoToGallery(context: Context, localPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sourceFile = File(localPath)
                require(sourceFile.exists()) { "Video file no longer exists on device." }
                val fileName = "PrismChat_${System.currentTimeMillis()}.mp4"

                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(
                            MediaStore.Video.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_MOVIES}/PrismChat"
                        )
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }

                val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                val uri = resolver.insert(collection, values)
                    ?: error("Failed to create MediaStore entry for video.")

                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("Failed to open output stream for gallery video.")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }

                fileName
            }
        }

    private fun scaleBitmap(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimension && height <= maxDimension) return bitmap
        val ratio = width.toFloat() / height.toFloat()
        val targetWidth: Int
        val targetHeight: Int
        if (width >= height) {
            targetWidth = maxDimension
            targetHeight = (maxDimension / ratio).toInt().coerceAtLeast(1)
        } else {
            targetHeight = maxDimension
            targetWidth = (maxDimension * ratio).toInt().coerceAtLeast(1)
        }
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
    }
}
