package com.aivy.litertlm.poc
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.provider.MediaStore
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface

/**
 * 상태 표시 바 — TTFT, tok/s 등 성능 지표 표시
 */
@Composable
fun StatusBar(statusText: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = statusText,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 번역 모드 선택 드롭다운
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeSelector(
    selectedMode: TranslationMode,
    onModeChanged: (TranslationMode) -> Unit,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = selectedMode.label,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("번역 모드") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            TranslationMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.label) },
                    onClick = {
                        expanded = false
                        if (mode != selectedMode) onModeChanged(mode)
                    },
                )
            }
        }
    }
}

/**
 * 백엔드 선택 (GPU / CPU) + 모델 로드 버튼
 */
@Composable
fun BackendSelector(
    selectedBackend: String,
    onBackendChanged: (String) -> Unit,
    onLoadClicked: () -> Unit,
    onUnloadClicked: () -> Unit,
    isLoading: Boolean,
    isModelLoaded: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = selectedBackend == "GPU",
                onClick = { onBackendChanged("GPU") },
                enabled = !isModelLoaded && !isLoading,
            )
            Text("GPU", style = MaterialTheme.typography.bodyMedium)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = selectedBackend == "CPU",
                onClick = { onBackendChanged("CPU") },
                enabled = !isModelLoaded && !isLoading,
            )
            Text("CPU", style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(modifier = Modifier.weight(1f))

        if (isModelLoaded) {
            OutlinedButton(onClick = onUnloadClicked) {
                Text("언로드")
            }
        } else {
            Button(
                onClick = onLoadClicked,
                enabled = !isLoading,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("로딩 중...")
                } else {
                    Text("모델 로드")
                }
            }
        }
    }
}

/**
 * 응답 표시 영역 — 스크롤 가능, 텍스트 선택 가능
 */
@Composable
fun ResponseArea(
    responseText: String,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 1.dp,
    ) {
        if (responseText.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "모델을 로드하고 메시지를 보내세요",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        } else {
            SelectionContainer {
                Text(
                    text = responseText,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                )
            }
        }
    }
}

/**
 * 입력 영역 — 넓은 텍스트 입력 + 하단 버튼
 */
@Composable
fun InputArea(
    inputText: String,
    onInputChanged: (String) -> Unit,
    onSendClicked: (Bitmap?) -> Unit,
    onResetClicked: () -> Unit,
    onImageToggled: (Boolean) -> Unit,
    isModelLoaded: Boolean,
    isGenerating: Boolean,
    isImageEnabled: Boolean,
    isImageReloading: Boolean,
    isVisionReady: Boolean,
) {
    val context = LocalContext.current
    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        selectedBitmap = uri?.let {
            try {
                val bitmap = MediaStore.Images.Media.getBitmap(context.contentResolver, it)
                val rotation = context.contentResolver.openInputStream(it)?.use { stream ->
                    val exif = ExifInterface(stream)
                    when (exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
                if (rotation != 0f) {
                    val matrix = Matrix().apply { postRotate(rotation) }
                    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                } else {
                    bitmap
                }
            } catch (e: Exception) {
                null
            }
        }
    }

    // 이미지 해제 시 선택된 비트맵 초기화
    LaunchedEffect(isImageEnabled) {
        if (!isImageEnabled) {
            selectedBitmap = null
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 텍스트 입력 — 전체 너비, 최소 4줄 최대 8줄
        OutlinedTextField(
            value = inputText,
            onValueChange = onInputChanged,
            modifier = Modifier.fillMaxWidth(),
            enabled = isModelLoaded && !isGenerating && !isImageReloading,
            placeholder = { Text("메시지를 입력하세요") },
            minLines = 4,
            maxLines = 8,
        )

        // 이미지 체크박스 행
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = isImageEnabled,
                onCheckedChange = { checked ->
                    if (!isModelLoaded) {
                        // Toast로 안내
                        android.widget.Toast.makeText(
                            context, "먼저 모델을 로드해 주세요", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        onImageToggled(checked)
                    }
                },
                enabled = !isGenerating && !isImageReloading,
            )
            Text(
                "이미지",
                style = MaterialTheme.typography.bodyMedium,
            )

            // 모델 변환 중 표시
            if (isImageReloading) {
                Spacer(modifier = Modifier.width(12.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "모델 변환 중입니다...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }

            // Vision 준비 완료 → 이미지 선택 가능
            if (isImageEnabled && isVisionReady && !isImageReloading) {
                Spacer(modifier = Modifier.width(12.dp))

                OutlinedButton(
                    onClick = { galleryLauncher.launch("image/*") },
                    enabled = !isGenerating,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(if (selectedBitmap != null) "변경" else "선택", fontSize = 13.sp)
                }
            }
        }
        if (isImageEnabled && isVisionReady && !isImageReloading && selectedBitmap != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(6.dp),
                tonalElevation = 2.dp,
                modifier = Modifier.padding(start = 48.dp),
            ) {
                Image(
                    bitmap = selectedBitmap!!.asImageBitmap(),
                    contentDescription = "선택된 이미지",
                    modifier = Modifier.size(80.dp),
                    contentScale = ContentScale.Crop,
                )
            }
        }

        // 버튼 행
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            // 초기화 버튼
            OutlinedButton(
                onClick = onResetClicked,
                enabled = isModelLoaded && !isGenerating,
            ) {
                Text("초기화")
            }

            // 전송 버튼
            Button(
                onClick = {
                    val bitmapToSend = if (isImageEnabled && isVisionReady) selectedBitmap else null
                    onSendClicked(bitmapToSend)
                },
                enabled = isModelLoaded && !isGenerating && inputText.isNotBlank(),
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("생성 중...")
                } else {
                    Text("전송")
                }
            }
        }
    }
}