package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.BuildConfig
import com.example.model.AiModel
import com.example.model.AiProvider
import com.example.model.ChatMessage
import com.example.model.ChatSettings
import com.example.model.ModelCatalog
import com.example.util.ImageHelper
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "AiChatClient"

class AiChatClient(private val appContext: Context) {

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val imageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = ModelCatalog.IMAGE_MODEL_ID,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    fun streamChatResponse(
        model: AiModel,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        settings: ChatSettings
    ): Flow<String> {
        return when (model.provider) {
            AiProvider.GOOGLE_AI_LOGIC -> streamGeminiAiLogic(
                modelId = model.id,
                history = history,
                userPrompt = userPrompt,
                attachedBitmap = attachedBitmap,
                settings = settings
            )

            AiProvider.OPENROUTER -> streamOpenAiCompatible(
                endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                apiKey = BuildConfig.OPENROUTER_API_KEY,
                placeholderValue = "MY_OPENROUTER_API_KEY",
                secretName = "OPENROUTER_API_KEY",
                model = model,
                history = history,
                userPrompt = userPrompt,
                attachedBitmap = attachedBitmap,
                settings = settings,
                extraHeaders = mapOf(
                    "HTTP-Referer" to "https://prismchat.app",
                    "X-Title" to "PrismChat Android"
                )
            )

            AiProvider.GROQ -> streamOpenAiCompatible(
                endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
                apiKey = BuildConfig.GROQ_API_KEY,
                placeholderValue = "MY_GROQ_API_KEY",
                secretName = "GROQ_API_KEY",
                model = model,
                history = history,
                userPrompt = userPrompt,
                attachedBitmap = attachedBitmap,
                settings = settings,
                extraHeaders = emptyMap()
            )
        }
    }

    private fun streamGeminiAiLogic(
        modelId: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        settings: ChatSettings
    ): Flow<String> = flow {
        val generativeModel by lazy {
            Firebase.ai.generativeModel(
                modelName = modelId,
                generationConfig = generationConfig {
                    temperature = settings.temperature
                    maxOutputTokens = settings.maxTokens
                },
                systemInstruction = content {
                    text(settings.systemPrompt)
                }
            )
        }

        val chatHistory: List<Content> = history
            .filter { it.messageType == "text" && it.content.isNotBlank() && it.errorMessage == null }
            .takeLast(20)
            .map { msg ->
                val role = if (msg.role == "user") "user" else "model"
                content(role) { text(msg.content) }
            }

        val chat = generativeModel.startChat(history = chatHistory)
        val outgoingContent = content("user") {
            if (attachedBitmap != null) {
                image(attachedBitmap)
            }
            text(userPrompt.ifBlank { "Describe this image." })
        }

        withTimeout(60_000L) {
            chat.sendMessageStream(outgoingContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    emit(delta)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun streamOpenAiCompatible(
        endpointUrl: String,
        apiKey: String,
        placeholderValue: String,
        secretName: String,
        model: AiModel,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        settings: ChatSettings,
        extraHeaders: Map<String, String>
    ): Flow<String> = callbackFlow {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty() || cleanKey == placeholderValue) {
            close(
                IllegalStateException(
                    "$secretName is not configured. Add your $secretName in the Secrets panel in AI Studio to use ${model.name}."
                )
            )
            return@callbackFlow
        }

        val messagesArray = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", settings.systemPrompt)
            })
            history
                .filter { it.messageType == "text" && it.content.isNotBlank() && it.errorMessage == null }
                .takeLast(20)
                .forEach { msg ->
                    put(JSONObject().apply {
                        put("role", if (msg.role == "user") "user" else "assistant")
                        put("content", msg.content)
                    })
                }

            if (attachedBitmap != null && model.supportsVision) {
                val dataUri = ImageHelper.encodeBitmapToDataUri(attachedBitmap)
                val parts = JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", userPrompt.ifBlank { "Describe this image." })
                    })
                    put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply { put("url", dataUri) })
                    })
                }
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", parts)
                })
            } else {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            }
        }

        val payload = JSONObject().apply {
            put("model", model.id)
            put("messages", messagesArray)
            put("temperature", settings.temperature.toDouble())
            put("max_tokens", settings.maxTokens)
            put("stream", true)
        }

        val requestBuilder = Request.Builder()
            .url(endpointUrl)
            .addHeader("Authorization", "Bearer $cleanKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        extraHeaders.forEach { (k, v) -> requestBuilder.addHeader(k, v) }

        val call = okHttpClient.newCall(requestBuilder.build())
        try {
            val response = call.execute()
            if (!response.isSuccessful) {
                val errorBody = response.body?.string().orEmpty()
                val parsedMsg = extractApiErrorMessage(errorBody) ?: "HTTP ${response.code}"
                response.close()
                close(IOException("${model.name} request failed: $parsedMsg"))
                return@callbackFlow
            }

            val body = response.body
            if (body == null) {
                response.close()
                close(IOException("Empty response body from ${model.providerLabel}"))
                return@callbackFlow
            }

            body.source().use { source ->
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue

                    try {
                        val json = JSONObject(data)
                        val errorObj = json.optJSONObject("error")
                        if (errorObj != null) {
                            val errMsg = errorObj.optString("message", "Provider streaming error")
                            close(IOException(errMsg))
                            return@callbackFlow
                        }
                        val choices = json.optJSONArray("choices") ?: continue
                        if (choices.length() == 0) continue
                        val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue
                        val chunkText = delta.optString("content", "")
                        if (chunkText.isNotEmpty()) {
                            trySend(chunkText)
                        }
                    } catch (_: Exception) {
                        // Ignore malformed keep-alive SSE comments or partial metadata chunks
                    }
                }
            }
            close()
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: Exception) {
            if (!call.isCanceled()) {
                Log.e(TAG, "SSE streaming error for ${model.id}", e)
                close(e)
            } else {
                close()
            }
        }

        awaitClose {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val bitmap: Bitmap? = withTimeout(60_000L) {
                val response = if (referenceBitmap != null) {
                    imageModel.generateContent(
                        content {
                            image(referenceBitmap)
                            text(prompt)
                        }
                    )
                } else {
                    imageModel.generateContent(prompt)
                }
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }

            if (bitmap == null) {
                return@withContext Result.failure(
                    IllegalStateException("The image model did not return an image.")
                )
            }

            val savedPath = ImageHelper.saveGeneratedBitmap(appContext, bitmap)
                ?: return@withContext Result.failure(
                    IOException("Failed to save generated image to app storage.")
                )
            Result.success(savedPath)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Image generation timed out", e)
            Result.failure(
                IOException("Image generation timed out after 60 seconds.", e)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image generation failed", e)
            Result.failure(e)
        }
    }

    suspend fun generateVideo(
        prompt: String,
        aspectRatio: String,
        onProgress: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = BuildConfig.GEMINI_API_KEY.trim()
        if (cleanKey.isEmpty() || cleanKey == "MY_GEMINI_API_KEY") {
            return@withContext Result.failure(
                IllegalStateException(
                    "GEMINI_API_KEY is not configured. Add your GEMINI_API_KEY in the Secrets panel in AI Studio to generate videos with ${ModelCatalog.VIDEO_MODEL_NAME}."
                )
            )
        }

        val safeAspectRatio = if (aspectRatio == "9:16") "9:16" else "16:9"
        try {
            val savedPath = withTimeout(180_000L) {
                onProgress("Submitting video request to ${ModelCatalog.VIDEO_MODEL_NAME}...")

                val createPayload = JSONObject().apply {
                    put("model", ModelCatalog.VIDEO_MODEL_ID)
                    put("input", prompt)
                    put("background", true)
                    put("response_modalities", JSONArray().apply { put("VIDEO") })
                    put("response_format", JSONObject().apply {
                        put("type", "video")
                        put("aspect_ratio", safeAspectRatio)
                    })
                }

                val createReq = Request.Builder()
                    .url(INTERACTIONS_ENDPOINT)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("x-goog-api-key", cleanKey)
                    .post(
                        createPayload.toString()
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                    .build()

                var interactionJson = executeJsonRequest(createReq, "Video generation request")
                val interactionId = interactionJson.optString("id", "").trim()
                var status = interactionJson.optString("status", "").lowercase()

                if (status != "completed" && status != "failed" && status != "cancelled" && interactionId.isNotEmpty()) {
                    onProgress("Rendering $safeAspectRatio video clip...")
                    var pollCount = 0
                    while (status != "completed" && status != "failed" && status != "cancelled") {
                        kotlinx.coroutines.delay(3_000L)
                        pollCount++
                        if (pollCount % 3 == 0) {
                            onProgress("Still rendering $safeAspectRatio video (${pollCount * 3}s)...")
                        }
                        val pollReq = Request.Builder()
                            .url("$INTERACTIONS_ENDPOINT/$interactionId")
                            .addHeader("x-goog-api-key", cleanKey)
                            .get()
                            .build()
                        interactionJson = executeJsonRequest(pollReq, "Video status check")
                        status = interactionJson.optString("status", "").lowercase()
                    }
                }

                if (status == "failed" || status == "cancelled") {
                    val errMsg = interactionJson.optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: "Video generation $status."
                    throw IOException(errMsg)
                }

                onProgress("Downloading generated video...")
                val mediaSpec = extractVideoMedia(interactionJson)
                    ?: throw IOException("No video output was returned by ${ModelCatalog.VIDEO_MODEL_NAME}.")

                val videoBytes = when {
                    !mediaSpec.base64Data.isNullOrBlank() -> {
                        android.util.Base64.decode(mediaSpec.base64Data, android.util.Base64.DEFAULT)
                    }
                    !mediaSpec.uri.isNullOrBlank() -> {
                        downloadMediaBytes(mediaSpec.uri, cleanKey)
                    }
                    else -> throw IOException("Video response contained neither data nor URI.")
                }

                ImageHelper.saveGeneratedVideoBytes(appContext, videoBytes)
                    ?: throw IOException("Failed to save generated video to device storage.")
            }
            Result.success(savedPath)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Video generation timed out", e)
            Result.failure(
                IOException("Video generation timed out after 3 minutes. Please try again.", e)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Video generation failed", e)
            Result.failure(e)
        }
    }

    private fun executeJsonRequest(request: Request, label: String): JSONObject {
        okHttpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val parsed = extractApiErrorMessage(raw) ?: "HTTP ${response.code}"
                throw IOException("$label failed: $parsed")
            }
            if (raw.isBlank()) {
                throw IOException("$label returned an empty response.")
            }
            return JSONObject(raw)
        }
    }

    private fun downloadMediaBytes(url: String, apiKey: String): ByteArray {
        val reqBuilder = Request.Builder().url(url).get()
        if (url.contains("googleapis.com")) {
            reqBuilder.addHeader("x-goog-api-key", apiKey)
        }
        okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download generated video (HTTP ${response.code}).")
            }
            return response.body?.bytes()
                ?: throw IOException("Downloaded video file was empty.")
        }
    }

    private data class VideoMediaPayload(
        val base64Data: String? = null,
        val uri: String? = null
    )

    private fun extractVideoMedia(root: JSONObject): VideoMediaPayload? {
        val containers = listOfNotNull(
            root.optJSONArray("outputs"),
            root.optJSONArray("steps")
        )
        for (array in containers) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                findVideoInObject(item)?.let { return it }
                val contentArray = item.optJSONArray("content") ?: continue
                for (j in 0 until contentArray.length()) {
                    val part = contentArray.optJSONObject(j) ?: continue
                    findVideoInObject(part)?.let { return it }
                }
            }
        }
        return findVideoInObject(root)
    }

    private fun findVideoInObject(obj: JSONObject): VideoMediaPayload? {
        val type = obj.optString("type", "").lowercase()
        val mime = obj.optString("mime_type", obj.optString("mimeType", "")).lowercase()
        val isVideoBlock = type == "video" || mime.startsWith("video/")
        if (isVideoBlock) {
            val data = obj.optString("data", "").takeIf { it.isNotBlank() }
            val uri = obj.optString("uri", obj.optString("url", obj.optString("file_uri", "")))
                .takeIf { it.isNotBlank() }
            if (data != null || uri != null) {
                return VideoMediaPayload(base64Data = data, uri = uri)
            }
        }
        val nestedVideo = obj.optJSONObject("video")
        if (nestedVideo != null) {
            val data = nestedVideo.optString("data", "").takeIf { it.isNotBlank() }
            val uri = nestedVideo.optString("uri", nestedVideo.optString("url", ""))
                .takeIf { it.isNotBlank() }
            if (data != null || uri != null) {
                return VideoMediaPayload(base64Data = data, uri = uri)
            }
        }
        return null
    }

    private fun extractApiErrorMessage(raw: String): String? {
        if (raw.isBlank()) return null
        return try {
            val json = JSONObject(raw)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            raw.take(200)
        }
    }

    companion object {
        private const val INTERACTIONS_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/interactions"
    }
}
