package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.ai.AiFinancialSnapshotFormatter
import com.example.domain.ai.FinancialAdvisorContext
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID

private const val ADVISOR_TAG = "AiFinancialAdvisorVM"
private const val ADVISOR_PRIMARY_TIMEOUT_MS = 25_000L
private const val ADVISOR_FALLBACK_TIMEOUT_MS = 35_000L

private val ADVISOR_TRANSIENT_STATUS = Regex("\\b(?:429|503|504)\\b")
private val ADVISOR_NON_TRANSIENT_STATUS = Regex("\\b(?:400|401|403)\\b")
private val ADVISOR_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class AdvisorChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String
)

data class AiAdvisorUiState(
    val messages: List<AdvisorChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val streamingReply: String = "",
    val errorMessage: String? = null
)

/**
 * Streaming Multi-Turn AI Financial Advisor powered by Firebase AI Logic.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with automatic split-timeout failover
 * to gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 */
class AiFinancialAdvisorViewModel : ViewModel() {

    private val systemPrompt: Content by lazy {
        content {
            text(
                "You are a senior CPA and ERP financial advisor inside Mizan ERP. " +
                    "Analyze ONLY the real accounting snapshot numbers provided by the user. " +
                    "Never invent or fabricate figures. Keep answers structured, concise (bullet points), " +
                    "actionable, and tailored for business owners and accountants. " +
                    "Highlight cash liquidity, profitability margins, receivables/payables risk, low-stock impact, and rental collections when relevant."
            )
        }
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = systemPrompt,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryModel by lazy {
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private val history = mutableListOf<Content>()

    private val _uiState = MutableStateFlow(AiAdvisorUiState())
    val uiState: StateFlow<AiAdvisorUiState> = _uiState.asStateFlow()

    fun clearSession() {
        history.clear()
        _uiState.value = AiAdvisorUiState()
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun askAdvisor(
        userQuestion: String,
        context: FinancialAdvisorContext
    ) {
        val cleaned = userQuestion.trim()
        if (cleaned.isEmpty() || _uiState.value.isLoading) return

        val snapshotBlock = AiFinancialSnapshotFormatter.buildContextSummary(context)
        val fullTurnPrompt = "$snapshotBlock\nUser Request:\n$cleaned"

        _uiState.update {
            it.copy(
                messages = it.messages + AdvisorChatMessage(isUser = true, text = cleaned),
                isLoading = true,
                streamingReply = "",
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                val replyText = runWithFallback { model ->
                    _uiState.update { it.copy(streamingReply = "") }
                    val chat = model.startChat(history = history.toList())
                    val accumulated = StringBuilder()
                    chat.sendMessageStream(fullTurnPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            accumulated.append(delta)
                            _uiState.update { it.copy(streamingReply = accumulated.toString()) }
                        }
                    }
                    accumulated.toString()
                }

                if (replyText.isNotBlank()) {
                    history.add(content("user") { text(fullTurnPrompt) })
                    history.add(content("model") { text(replyText) })
                    // Keep last 12 turns bounded for prompt efficiency
                    while (history.size > 12) {
                        history.removeAt(0)
                    }
                    _uiState.update {
                        it.copy(
                            messages = it.messages + AdvisorChatMessage(isUser = false, text = replyText),
                            isLoading = false,
                            streamingReply = "",
                            errorMessage = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            streamingReply = "",
                            errorMessage = if (context.isArabic) {
                                "أعاد نموذج الذكاء الاصطناعي رداً فارغاً. يرجى المحاولة مجدداً."
                            } else {
                                "The AI model returned an empty response. Please try again."
                            }
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(ADVISOR_TAG, "Advisor generation timed out after fallback", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        streamingReply = "",
                        errorMessage = if (context.isArabic) {
                            "انتهى وقت الاستجابة. تحقق من اتصال الإنترنت وحاول مرة أخرى."
                        } else {
                            "Request timed out. Please check your internet connection and try again."
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(ADVISOR_TAG, "Advisor generation failed", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        streamingReply = "",
                        errorMessage = e.localizedMessage ?: if (context.isArabic) {
                            "تعذّر الاتصال بالمستشار الذكي حالياً."
                        } else {
                            "Failed to reach AI advisor."
                        }
                    )
                }
            }
        }
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || ADVISOR_NON_TRANSIENT_STATUS.containsMatchIn(message)) {
                return false
            }
            return ADVISOR_TRANSIENT_STATUS.containsMatchIn(message) ||
                ADVISOR_TRANSIENT_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(ADVISOR_PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(ADVISOR_TAG, "Primary model timed out after ${ADVISOR_PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(ADVISOR_TAG, "Primary model transient failure; failing over", e)
        }
        return withTimeout(ADVISOR_FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }
}
