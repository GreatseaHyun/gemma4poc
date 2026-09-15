package com.aivy.litertlm.poc

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

private const val TTS_TAG = "StreamingTts"

/** 번역 모드별 TTS 출력 언어 */
val TranslationMode.outputLocale: Locale
    get() = when (this) {
        TranslationMode.KO_EN -> Locale.ENGLISH
        TranslationMode.KO_ZH -> Locale.SIMPLIFIED_CHINESE
        TranslationMode.EN_KO -> Locale.KOREAN
        TranslationMode.ZH_KO -> Locale.KOREAN
    }

/**
 * LLM 토큰 스트림 → 문장 단위 청킹 → 플랫폼 TTS 순차 재생.
 *
 * - 토큰이 들어오는 대로 버퍼링, 문장 경계 감지 시 QUEUE_ADD로 즉시 큐잉
 * - 엔진 init 전 도착한 문장은 pending 큐에 보관 후 init 완료 시 방출
 * - 응답 전체를 보관해 다시 듣기(replay) 지원
 */
class StreamingTtsManager(context: Context) {

    private var tts: TextToSpeech? = null
    @Volatile private var isReady = false

    private val lock = Any()
    private val pending = mutableListOf<String>()   // init 전 대기 문장
    private val buffer = StringBuilder()            // 미완성 문장 버퍼
    private val lastResponse = StringBuilder()      // 리플레이용 전체 응답
    private var currentLocale: Locale = Locale.ENGLISH
    private var utteranceSeq = 0

    /** 현재 언어의 voice 사용 가능 여부. setLanguage 결과로 갱신 */
    @Volatile var isLanguageAvailable = true
        private set

    init {
        tts = TextToSpeech(context) { status ->
            synchronized(lock) {
                isReady = status == TextToSpeech.SUCCESS
                if (!isReady) {
                    Log.e(TTS_TAG, "TTS init failed: $status")
                    return@synchronized
                }
                applyLocale(currentLocale)
                pending.forEach { enqueue(it) }
                pending.clear()
            }
        }
    }

    /** 모드 전환 시 호출. voice 미지원이면 false */
    fun setLanguage(locale: Locale): Boolean = synchronized(lock) {
        currentLocale = locale
        if (isReady) applyLocale(locale)
        isLanguageAvailable
    }

    private fun applyLocale(locale: Locale) {
        val result = tts?.setLanguage(locale)
        isLanguageAvailable = result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
        if (!isLanguageAvailable) {
            Log.w(TTS_TAG, "Voice unavailable for $locale (result=$result)")
        }
    }

    /** 새 응답 시작. 이전 재생 중단 + 버퍼 초기화 */
    fun startResponse() = synchronized(lock) {
        tts?.stop()
        buffer.setLength(0)
        lastResponse.setLength(0)
        pending.clear()
    }

    /** LLM onMessage마다 호출 — 토큰 조각 누적, 문장 완성 시 큐잉 */
    fun onToken(text: String) = synchronized(lock) {
        buffer.append(text)
        lastResponse.append(text)
        extractCompleteSentences()
    }

    /** LLM onDone에서 호출 — 잔여 버퍼 flush */
    fun onDone() = synchronized(lock) {
        val remainder = buffer.toString().trim()
        buffer.setLength(0)
        if (remainder.isNotEmpty()) enqueue(remainder)
    }

    /** 마지막 응답 전체 다시 듣기 */
    fun replay() = synchronized(lock) {
        val text = lastResponse.toString().trim()
        if (text.isEmpty()) return@synchronized
        tts?.stop()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, nextUtteranceId())
    }

    fun stop() = synchronized(lock) {
        tts?.stop()
        buffer.setLength(0)
        pending.clear()
    }

    fun shutdown() = synchronized(lock) {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }

    // --- 내부 구현 ---

    /**
     * 버퍼에서 완성된 문장을 추출해 큐잉.
     * 경계: . ! ? 。！？ 줄바꿈
     * 예외: 소수점(3.5), 버퍼 끝의 '.'(다음 토큰으로 판별 유보)
     */
    private fun extractCompleteSentences() {
        var i = 0
        while (i < buffer.length) {
            val c = buffer[i]
            val isBoundary = when (c) {
                '!', '?', '。', '！', '？', '\n' -> true
                '.' -> {
                    when {
                        // 버퍼 마지막 문자면 판단 유보 (다음 토큰 대기, 최종은 onDone flush)
                        i == buffer.length - 1 -> false
                        // 소수점: 앞뒤가 숫자
                        i > 0 && buffer[i - 1].isDigit() && buffer[i + 1].isDigit() -> false
                        else -> true
                    }
                }
                else -> false
            }
            if (isBoundary) {
                val sentence = buffer.substring(0, i + 1).trim()
                buffer.delete(0, i + 1)
                if (sentence.isNotEmpty()) enqueue(sentence)
                i = 0
            } else {
                i++
            }
        }
    }

    private fun enqueue(sentence: String) {
        if (!isReady) {
            pending.add(sentence)
            return
        }
        tts?.speak(sentence, TextToSpeech.QUEUE_ADD, null, nextUtteranceId())
    }

    private fun nextUtteranceId(): String = "tts_${utteranceSeq++}"
}