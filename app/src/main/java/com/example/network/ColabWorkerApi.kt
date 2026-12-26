package com.example.network

import android.content.Context
import com.example.data.local.DialogueSegmentEntity
import com.example.domain.model.AudioFxRackSettings
import com.example.domain.model.EmotionTag
import com.example.domain.model.NeuralEngineTuning
import com.example.domain.model.decodeWordInflections
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class ColabHealthResponse(
    val status: String = "ok",
    val gpu: String = "T4",
    val models: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ColabDubSubmitResponse(
    @Json(name = "job_id") val jobId: String
)

@JsonClass(generateAdapter = true)
data class ColabJobStatusResponse(
    @Json(name = "job_id") val jobId: String,
    val status: String,
    val stage: String = "",
    @Json(name = "progress_percent") val progressPercent: Int = 0,
    @Json(name = "result_video_url") val resultVideoUrl: String? = null,
    @Json(name = "error_message") val errorMessage: String? = null
)

interface ColabWorkerApi {
    @GET("health")
    suspend fun checkHealth(): ColabHealthResponse

    @Multipart
    @POST("api/dub")
    suspend fun submitDubJob(
        @Part video: MultipartBody.Part,
        @Part("target_language") targetLanguage: okhttp3.RequestBody,
        @Part("enable_lip_sync") enableLipSync: okhttp3.RequestBody,
        @Part("preserve_bgm") preserveBgm: okhttp3.RequestBody,
        @Part("segments_json") segmentsJson: okhttp3.RequestBody,
        @Part("neural_tuning_json") neuralTuningJson: okhttp3.RequestBody,
        @Part("clone_engine") cloneEngine: okhttp3.RequestBody,
        @Part("audio_fx_json") audioFxJson: okhttp3.RequestBody,
        @Part referenceWav: MultipartBody.Part? = null,
        @Part driverFiles: List<MultipartBody.Part> = emptyList()
    ): ColabDubSubmitResponse

    @GET("api/jobs/{jobId}")
    suspend fun getJobStatus(@Path("jobId") jobId: String): ColabJobStatusResponse
}

data class ColabHealthCheckResult(
    val health: ColabHealthResponse,
    val latencyMs: Long,
    val checkedAtMs: Long = System.currentTimeMillis()
)

class ColabWorkerClient(private val context: Context) {

    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private fun buildApi(baseUrl: String): ColabWorkerApi {
        val cleanBase = baseUrl.trim().trimEnd('/') + "/"
        return Retrofit.Builder()
            .baseUrl(cleanBase)
            .client(okHttp)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(ColabWorkerApi::class.java)
    }

    suspend fun testConnection(baseUrl: String): Result<ColabHealthCheckResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) {
                    "Enter a valid https:// tunnel URL from your GPU worker (Colab / Kaggle / HF / PC)."
                }
                val startNs = System.nanoTime()
                val health = buildApi(baseUrl).checkHealth()
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                ColabHealthCheckResult(
                    health = health,
                    latencyMs = latencyMs,
                    checkedAtMs = System.currentTimeMillis()
                )
            }
        }

    suspend fun runColabDubbingJob(
        baseUrl: String,
        projectId: Long,
        localVideoFile: File,
        targetLanguageCode: String,
        enableVisualLipSync: Boolean,
        preserveBgm: Boolean,
        segments: List<DialogueSegmentEntity>,
        neuralTuning: NeuralEngineTuning = NeuralEngineTuning(),
        audioFxRack: AudioFxRackSettings = AudioFxRackSettings(),
        referenceSampleWav: File? = null,
        adrGuideFiles: Map<Long, String> = emptyMap(),
        onProgress: (stage: String, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val api = buildApi(baseUrl)
        onProgress("Uploading video, voice sample & ADR guides to GPU...", 8)

        val videoPart = MultipartBody.Part.createFormData(
            "video",
            localVideoFile.name,
            localVideoFile.asRequestBody("video/mp4".toMediaType())
        )
        val refPart = referenceSampleWav?.takeIf { it.exists() && it.length() > 100L }?.let { f ->
            MultipartBody.Part.createFormData(
                "reference_wav",
                f.name,
                f.asRequestBody("audio/wav".toMediaType())
            )
        }
        val driverParts = mutableListOf<MultipartBody.Part>()
        val textPlain = "text/plain".toMediaType()
        val segmentsPayload = JSONArray().apply {
            segments.forEachIndexed { idx, s ->
                val emotion = EmotionTag.fromRaw(s.emotion)
                val curve = decodeWordInflections(
                    json = s.inflectionCurveJson,
                    fallbackText = s.dubbedText,
                    fallbackEmotion = emotion,
                    fallbackPitch = s.pitchScale,
                    fallbackEnergy = s.energyLevel,
                    fallbackSpeed = s.speakingRate
                )
                val curveArr = JSONArray().apply {
                    curve.forEach { pt ->
                        put(JSONObject().apply {
                            put("word", pt.word)
                            put("pitch", pt.pitchMultiplier)
                            put("end_pitch", pt.endPitchMultiplier)
                            put("loudness", pt.loudness)
                            put("end_loudness", pt.endLoudness)
                            put("start_speed", pt.startSpeed)
                            put("end_speed", pt.endSpeed)
                            put("effect", pt.effect.name)
                            put("end_effect", pt.endEffect.name)
                            put("contour_shape", pt.contourShape.name)
                        })
                    }
                }
                val driverFile = adrGuideFiles[s.id]?.let { File(it) }?.takeIf { it.exists() && it.length() > 100L }
                val driverFilename = driverFile?.let { "driver_${idx}.wav" }
                if (driverFile != null && driverFilename != null) {
                    driverParts.add(
                        MultipartBody.Part.createFormData(
                            "driver_files",
                            driverFilename,
                            driverFile.asRequestBody("audio/wav".toMediaType())
                        )
                    )
                }
                put(JSONObject().apply {
                    put("start_ms", s.startMs)
                    put("end_ms", s.endMs)
                    put("speaker_id", s.speakerId)
                    put("dubbed_text", s.dubbedText)
                    put("emotion", s.emotion)
                    put("pitch_scale", s.pitchScale)
                    put("speaking_rate", s.speakingRate)
                    put("energy_level", s.energyLevel)
                    put("driver_filename", driverFilename ?: "")
                    put("word_inflections", curveArr)
                })
            }
        }.toString()

        val tuningPayload = JSONObject().apply {
            put("timbre_warmth", neuralTuning.timbreWarmth)
            put("air_presence", neuralTuning.airPresence)
            put("breath_texture", neuralTuning.breathTexture)
            put("prosody_strength", neuralTuning.prosodyStrength)
            put("formant_preserve", neuralTuning.formantPreserve)
            put("diffusion_steps", neuralTuning.cloneDiffusionSteps)
            put("f0_condition", neuralTuning.f0Conditioning)
        }.toString()

        val audioFxPayload = JSONObject().apply {
            put("enabled", audioFxRack.enabled)
            put("nr_enabled", audioFxRack.noiseReductionEnabled)
            put("nr_strength", audioFxRack.noiseReductionStrength)
            put("reverb_enabled", audioFxRack.reverbEnabled)
            put("reverb_room", audioFxRack.reverbRoomSize)
            put("reverb_wet", audioFxRack.reverbWetMix)
            put("echo_enabled", audioFxRack.echoEnabled)
            put("echo_delay_ms", audioFxRack.echoDelayMs)
            put("echo_feedback", audioFxRack.echoFeedback)
            put("echo_wet", audioFxRack.echoWetMix)
        }.toString()

        val submitResp = api.submitDubJob(
            video = videoPart,
            targetLanguage = targetLanguageCode.toRequestBody(textPlain),
            enableLipSync = enableVisualLipSync.toString().toRequestBody(textPlain),
            preserveBgm = preserveBgm.toString().toRequestBody(textPlain),
            segmentsJson = segmentsPayload.toRequestBody("application/json".toMediaType()),
            neuralTuningJson = tuningPayload.toRequestBody("application/json".toMediaType()),
            cloneEngine = "indicf5_seedvc".toRequestBody(textPlain),
            audioFxJson = audioFxPayload.toRequestBody("application/json".toMediaType()),
            referenceWav = refPart,
            driverFiles = driverParts
        )

        var resultUrl: String? = null
        while (resultUrl == null) {
            delay(2500L)
            val status = api.getJobStatus(submitResp.jobId)
            onProgress(
                status.stage.ifBlank { "Processing on Colab GPU..." },
                status.progressPercent.coerceIn(10, 94)
            )
            when (status.status.lowercase()) {
                "completed", "done", "succeeded" -> {
                    resultUrl = status.resultVideoUrl
                        ?: throw IllegalStateException("Colab finished without a result video URL.")
                }
                "failed", "error" -> {
                    throw IllegalStateException(
                        status.errorMessage ?: "Colab GPU worker failed during processing."
                    )
                }
            }
        }

        onProgress("Downloading lip-synced MP4...", 96)
        val fullDownloadUrl = if (resultUrl.startsWith("http")) {
            resultUrl
        } else {
            baseUrl.trim().trimEnd('/') + "/" + resultUrl.trimStart('/')
        }

        val outDir = File(context.filesDir, "colab_outputs").apply { mkdirs() }
        val outFile = File(outDir, "colab_dub_${projectId}.mp4")

        val req = Request.Builder().url(fullDownloadUrl).build()
        okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Failed to download Colab output (HTTP ${resp.code}).")
            }
            val body = resp.body ?: throw IllegalStateException("Empty download stream from Colab.")
            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
        }
        outFile
    }
}
