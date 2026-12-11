package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.ai.AiInvoiceParser
import com.example.domain.ai.ScannedInvoiceData
import com.example.domain.ai.ScannedInvoiceLine
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalDate

private const val TAG = "AiInvoiceScannerVM"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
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

sealed interface AiScannerUiState {
    data object Idle : AiScannerUiState
    data object Analyzing : AiScannerUiState
    data class Extracted(val data: ScannedInvoiceData) : AiScannerUiState
    data class Error(val message: String) : AiScannerUiState
}

/**
 * Gemini multimodal invoice & receipt scanner powered by Firebase AI Logic.
 * Strictly converts all extracted decimal text directly into exact Long minor units via MoneyEngine.
 */
class AiInvoiceScannerViewModel : ViewModel() {

    private val invoiceSchema by lazy {
        Schema.obj(
            mapOf(
                "supplierName" to Schema.string("Supplier or merchant legal name"),
                "invoiceDate" to Schema.string("Invoice date in YYYY-MM-DD format"),
                "currencyCode" to Schema.string("3-letter currency code like YER, SAR, USD, EGP"),
                "subtotalDecimal" to Schema.string("Subtotal amount as plain decimal string e.g. 150.00"),
                "taxDecimal" to Schema.string("VAT/tax amount as plain decimal string e.g. 22.50"),
                "totalDecimal" to Schema.string("Grand total amount as plain decimal string e.g. 172.50"),
                "notes" to Schema.string("Brief Arabic or English invoice summary"),
                "items" to Schema.array(
                    Schema.obj(
                        mapOf(
                            "description" to Schema.string("Line item name"),
                            "quantity" to Schema.string("Quantity as plain decimal string e.g. 2"),
                            "unitPriceDecimal" to Schema.string("Unit price as plain decimal string e.g. 75.00")
                        )
                    ),
                    "List of invoice line items"
                )
            )
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = invoiceSchema
                maxOutputTokens = 4096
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

    private val _uiState = MutableStateFlow<AiScannerUiState>(AiScannerUiState.Idle)
    val uiState: StateFlow<AiScannerUiState> = _uiState.asStateFlow()

    fun reset() {
        _uiState.value = AiScannerUiState.Idle
    }

    fun scanInvoiceBitmap(
        bitmap: Bitmap,
        defaultCurrencyCode: String,
        minorUnitScale: Int
    ) {
        viewModelScope.launch {
            _uiState.value = AiScannerUiState.Analyzing
            val prompt = content {
                image(bitmap)
                text(
                    "Extract invoice or receipt accounting data accurately from this image. " +
                        "Return exact numeric decimal strings (digits and optional decimal dot only, no currency symbols). " +
                        "If currency is unclear, use $defaultCurrencyCode. " +
                        "If date is unclear, use ${LocalDate.now()}."
                )
            }

            try {
                val rawJson = runWithFallback { model ->
                    val sb = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            sb.append(delta)
                        }
                    }
                    sb.toString()
                }
                if (rawJson.isBlank()) {
                    _uiState.value = AiScannerUiState.Error(
                        "لم يُعد الذكاء الاصطناعي بيانات من الصورة. حاول بصورة أوضح."
                    )
                    return@launch
                }
                val parsed = AiInvoiceParser.parseStructuredInvoice(
                    rawJson = rawJson,
                    defaultCurrencyCode = defaultCurrencyCode,
                    minorUnitScale = minorUnitScale
                )
                _uiState.value = AiScannerUiState.Extracted(parsed)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Invoice scan timed out", e)
                _uiState.value = AiScannerUiState.Error(
                    "انتهى وقت تحليل الفاتورة. يرجى التحقق من اتصال الإنترنت والمحاولة بصورة أوضح."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Invoice scan failed", e)
                _uiState.value = AiScannerUiState.Error(
                    e.message ?: "تعذّر تحليل الفاتورة عبر الذكاء الاصطناعي حالياً."
                )
            }
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }
}
