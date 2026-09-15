package com.aivy.litertlm.poc

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.enableEdgeToEdge
import java.io.File
import java.io.ByteArrayOutputStream
import android.graphics.Bitmap

private const val TAG = "AivyLiteRTPoC"

/**
 * 번역 모드 — 방향별 단방향 system prompt
 */
enum class TranslationMode(val label: String, val prompt: String) {
    KO_EN(
        "한국어 → 영어",
        "You are a professional Korean-to-English translator. " +
                "Translate every input from Korean into natural English. " +
                "Output only the English translation, nothing else. " +
                "Never answer questions or add commentary — if the input is a question, translate the question itself.",
    ),
    KO_ZH(
        "한국어 → 중국어",
        "You are a professional Korean-to-Chinese translator. " +
                "Translate every input from Korean into natural Simplified Chinese. " +
                "Output only the Chinese translation, nothing else. " +
                "Never answer questions or add commentary — if the input is a question, translate the question itself.",
    ),
    EN_KO(
        "영어 → 한국어",
        "You are a professional English-to-Korean translator. " +
                "Translate every input from English into natural Korean. " +
                "Output only the Korean translation, nothing else. " +
                "Never answer questions or add commentary — if the input is a question, translate the question itself.",
    ),
    ZH_KO(
        "중국어 → 한국어",
        "You are a professional Chinese-to-Korean translator. " +
                "Translate every input from Chinese into natural Korean. " +
                "Output only the Korean translation, nothing else. " +
                "Never answer questions or add commentary — if the input is a question, translate the question itself.",
    ),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LiteRTPoCScreen(cacheDir = cacheDir)
                }
            }
        }
    }
}

@Composable
fun LiteRTPoCScreen(cacheDir: File) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val ttsManager = remember { StreamingTtsManager(context) }
    DisposableEffect(Unit) {
        onDispose { ttsManager.shutdown() }
    }

    var engine by remember { mutableStateOf<Engine?>(null) }
    var conversation by remember { mutableStateOf<Conversation?>(null) }
    var statusText by remember { mutableStateOf("모델을 로드해 주세요") }
    var responseText by remember { mutableStateOf("") }
    var inputText by remember { mutableStateOf("") }
    var isModelLoaded by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var selectedBackend by remember { mutableStateOf("GPU") }
    var selectedMode by remember { mutableStateOf(TranslationMode.KO_EN) }
    // Vision 관련 상태
    var isImageEnabled by remember { mutableStateOf(false) }
    var isImageReloading by remember { mutableStateOf(false) }
    var isVisionReady by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()

    LaunchedEffect(responseText) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    // Engine 재로드 함수 (Vision 토글 시)
    fun reloadEngine(withVision: Boolean) {
        isImageReloading = true
        scope.launch(Dispatchers.Default) {
            val startTime = System.currentTimeMillis()
            try {
                conversation?.close()
                engine?.close()
                conversation = null
                engine = null

                val result = loadModel(
                    useGpu = selectedBackend == "GPU",
                    cacheDir = cacheDir,
                    enableVision = withVision,
                    systemPrompt = selectedMode.prompt,
                )

                val reloadTime = System.currentTimeMillis() - startTime
                withContext(Dispatchers.Main) {
                    if (result.error != null) {
                        statusText = result.error
                        isImageEnabled = !withVision // 실패 시 롤백
                    } else {
                        engine = result.engine
                        conversation = result.conversation
                        isVisionReady = withVision
                        val visionLabel = if (withVision) " + Vision" else ""
                        statusText = "모델 재로드 완료 ($selectedBackend$visionLabel) — ${reloadTime}ms"
                    }
                    isImageReloading = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Engine reload failed", e)
                withContext(Dispatchers.Main) {
                    statusText = "재로드 실패: ${e.message}"
                    isImageEnabled = !withVision
                    isImageReloading = false
                }
            }
        }
    }

    // Conversation만 재생성 — 모드 전환/초기화 공용 (Engine 유지)
    fun recreateConversation(mode: TranslationMode, statusMessage: String) {
        val eng = engine ?: return
        try {
            conversation?.close()
            conversation = eng.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(topK = 64, topP = 0.95, temperature = 1.0),
                    systemInstruction = Contents.of(Content.Text(mode.prompt)),
                )
            )
            statusText = statusMessage
        } catch (e: Exception) {
            Log.e(TAG, "Conversation recreate failed", e)
            statusText = "전환 실패: ${e.message}"
        }
    }

    fun unloadModel() {

        try {
            ttsManager.stop()
            conversation?.close()
            engine?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Unload error", e)
        }
        conversation = null
        engine = null
        isModelLoaded = false
        isVisionReady = false
        isImageEnabled = false
        statusText = "모델 언로드 완료"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .navigationBarsPadding()
    ) {
        // Status
        StatusBar(statusText = statusText)

        Spacer(modifier = Modifier.height(8.dp))

        // Backend + Load
        BackendSelector(
            selectedBackend = selectedBackend,
            onBackendChanged = { selectedBackend = it },
            onLoadClicked = {
                isLoading = true
                scope.launch(Dispatchers.Default) {
                    val result = loadModel(
                        useGpu = selectedBackend == "GPU",
                        cacheDir = cacheDir,
                        enableVision = false,
                        systemPrompt = selectedMode.prompt,
                    )
                    withContext(Dispatchers.Main) {
                        isLoading = false
                        if (result.error != null) {
                            statusText = result.error
                        } else {
                            engine = result.engine
                            conversation = result.conversation
                            isModelLoaded = true
                            ttsManager.setLanguage(selectedMode.outputLocale)
                            statusText = "모델 로드 완료 ($selectedBackend, ${selectedMode.label}) — ${result.loadTimeMs}ms"
                        }
                    }
                }
            },
            onUnloadClicked = { unloadModel() },
            isLoading = isLoading,
            isModelLoaded = isModelLoaded,
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 번역 모드 선택 — Conversation만 재생성하므로 즉시 전환
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                ModeSelector(
                    selectedMode = selectedMode,
                    onModeChanged = { mode ->
                        selectedMode = mode
                        ttsManager.stop()
                        val voiceOk = ttsManager.setLanguage(mode.outputLocale)
                        if (isModelLoaded) {
                            val voiceWarn = if (!voiceOk) " / TTS voice 없음" else ""
                            recreateConversation(mode, "모드 전환: ${mode.label} (대화 초기화됨)$voiceWarn")
                        }
                    },
                    enabled = !isGenerating && !isImageReloading && !isLoading,
                )
            }
            OutlinedButton(
                onClick = { ttsManager.replay() },
                enabled = !isGenerating,
            ) {
                Text("다시 듣기")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Response
        ResponseArea(
            responseText = responseText,
            scrollState = scrollState,
            modifier = Modifier.weight(1f),
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Input
        InputArea(
            inputText = inputText,
            onInputChanged = { inputText = it },
            onSendClicked = { bitmap ->
                val input = inputText.trim()
                if (input.isEmpty() || conversation == null) return@InputArea

                inputText = ""
                isGenerating = true
                ttsManager.startResponse()
                val imageLabel = if (bitmap != null) " [이미지 첨부: ${bitmap.width}×${bitmap.height}]" else ""
                responseText += "\n\n[나] $input$imageLabel\n[AI] "

                val startTime = System.currentTimeMillis()
                var firstTokenTime: Long? = null
                var tokenCount = 0

                val contents = mutableListOf<Content>()
                if (bitmap != null) {
                    contents.add(Content.ImageBytes(bitmap.toPngByteArray()))
                }
                contents.add(Content.Text(input))

                conversation!!.sendMessageAsync(
                    Contents.of(contents),
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (firstTokenTime == null) {
                                firstTokenTime = System.currentTimeMillis()
                            }
                            tokenCount++

                            val thinking = message.channels["thought"]
                            if (thinking != null && thinking.isNotEmpty()) return

                            val text = message.toString()
                            responseText += text
                            ttsManager.onToken(text)
                        }

                        override fun onDone() {
                            val totalTime = System.currentTimeMillis() - startTime
                            val ttft = firstTokenTime?.let { it - startTime } ?: -1
                            val tokPerSec = if (totalTime > 0) tokenCount * 1000.0 / totalTime else 0.0

                            Log.i(TAG, "PERF | TTFT: ${ttft}ms | tok/s: ${"%.1f".format(tokPerSec)} | tokens: $tokenCount")
                            statusText = "TTFT: ${ttft}ms | ${"%.1f".format(tokPerSec)} tok/s | ${tokenCount} tokens"
                            ttsManager.onDone()
                            isGenerating = false
                        }

                        override fun onError(throwable: Throwable) {
                            Log.e(TAG, "Inference error", throwable)
                            statusText = "오류: ${throwable.message}"
                            responseText += "\n[오류] ${throwable.message}"
                            ttsManager.stop()
                            isGenerating = false
                        }
                    },
                    emptyMap(),
                )
            },
            onResetClicked = {
                ttsManager.stop()
                recreateConversation(selectedMode, "대화 초기화 완료")
                responseText = ""
            },
            onImageToggled = { checked ->
                isImageEnabled = checked
                if (isModelLoaded) {
                    reloadEngine(withVision = checked)
                }
            },

            isModelLoaded = isModelLoaded,
            isGenerating = isGenerating,
            isImageEnabled = isImageEnabled,
            isImageReloading = isImageReloading,
            isVisionReady = isVisionReady,
        )
    }
}

// --- Model loading ---

data class LoadResult(
    val engine: Engine? = null,
    val conversation: Conversation? = null,
    val loadTimeMs: Long = 0,
    val error: String? = null,
)

private fun loadModel(
    useGpu: Boolean,
    cacheDir: File,
    enableVision: Boolean = false,
    systemPrompt: String,
): LoadResult {
    val startTime = System.currentTimeMillis()

    val modelPath = findModelFile()
        ?: return LoadResult(error = "모델 파일을 찾을 수 없습니다.\n/sdcard/Download/gemma-4-E2B-it.litertlm 에 모델을 넣어주세요.")

    val backend = if (useGpu) Backend.GPU() else Backend.CPU()
    Log.i(TAG, "Backend: $backend, Model: $modelPath")

    return try {
        val engineConfig = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            visionBackend = if (enableVision) {
                if (useGpu) Backend.GPU() else Backend.CPU()
            } else null,

            maxNumTokens = 4096,
            cacheDir = cacheDir.absolutePath,
        )
        val engine = Engine(engineConfig)
        engine.initialize()

        val conversation = engine.createConversation(
            ConversationConfig(
                samplerConfig = SamplerConfig(topK = 64, topP = 0.95, temperature = 1.0),
                systemInstruction = Contents.of(Content.Text(systemPrompt)),
            )
        )

        val loadTimeMs = System.currentTimeMillis() - startTime
        LoadResult(engine = engine, conversation = conversation, loadTimeMs = loadTimeMs)
    } catch (e: Exception) {
        Log.e(TAG, "Model load failed", e)
        LoadResult(error = "모델 로드 실패: ${e.message}")
    }
}

private fun findModelFile(): String? {
    val candidates = listOf(
        "/data/local/tmp/gemma-4-E2B-it.litertlm",
        "/sdcard/Download/gemma-4-E2B-it.litertlm",
        "/storage/emulated/0/Download/gemma-4-E2B-it.litertlm",
    )
    for (path in candidates) {
        if (File(path).exists()) return path
    }
    val downloadDir = File("/sdcard/Download")
    if (downloadDir.exists()) {
        val found = downloadDir.listFiles()?.firstOrNull { it.name.endsWith(".litertlm") }
        if (found != null) return found.absolutePath
    }
    return null
}

// 유틸리티 함수. vision 용
fun Bitmap.toPngByteArray(): ByteArray {
    val resized = resizeIfNeeded(this, maxDimension = 1280)
    val stream = ByteArrayOutputStream()
    //JPEG 85%
    resized.compress(Bitmap.CompressFormat.JPEG, 85, stream)
    return stream.toByteArray()
}


private fun resizeIfNeeded(bitmap: Bitmap, maxDimension: Int = 1280): Bitmap {
    val width = bitmap.width
    val height = bitmap.height
    val longerSide = maxOf(width, height)
    //사진 해상도 충분히 작으면 그대로
    if (longerSide <= maxDimension) return bitmap
    //너무 크면 줄이기
    val scale = maxDimension.toFloat() / longerSide
    return Bitmap.createScaledBitmap(bitmap, (width * scale).toInt(), (height * scale).toInt(), true)
}