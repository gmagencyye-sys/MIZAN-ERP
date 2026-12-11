package com.example.domain.ai

import com.example.domain.money.MoneyEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

@Serializable
data class RawScannedInvoiceLineDto(
    val description: String = "",
    val quantity: String = "1",
    val unitPriceDecimal: String = "0"
)

@Serializable
data class RawScannedInvoiceDto(
    val supplierName: String = "",
    val invoiceDate: String = "",
    val currencyCode: String = "",
    val subtotalDecimal: String = "0",
    val taxDecimal: String = "0",
    val totalDecimal: String = "0",
    val notes: String = "",
    val items: List<RawScannedInvoiceLineDto> = emptyList()
)

data class ScannedInvoiceLine(
    val description: String,
    val quantityText: String,
    val unitPriceText: String,
    val unitPriceMinor: Long
)

data class ScannedInvoiceData(
    val supplierName: String,
    val invoiceDate: String,
    val currencyCode: String,
    val subtotalMinor: Long,
    val taxMinor: Long,
    val totalMinor: Long,
    val notes: String,
    val items: List<ScannedInvoiceLine>
)

/**
 * Pure JVM-safe parser for Gemini structured JSON invoice responses.
 * Converts decimal strings directly into exact 64-bit Long minor units via MoneyEngine (zero Float/Double).
 */
object AiInvoiceParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun parseStructuredInvoice(
        rawJson: String,
        defaultCurrencyCode: String,
        minorUnitScale: Int,
        fallbackDate: String = LocalDate.now().toString()
    ): ScannedInvoiceData {
        val dto = json.decodeFromString(RawScannedInvoiceDto.serializer(), rawJson.trim())
        val supplierName = dto.supplierName.trim().ifBlank { "مورد غير محدد" }
        val rawDate = dto.invoiceDate.trim()
        val invoiceDate = if (ISO_DATE_REGEX.matches(rawDate)) rawDate else fallbackDate
        val currencyCode = dto.currencyCode.trim().uppercase().take(3).ifBlank { defaultCurrencyCode }

        val subtotalMinor = parseSafeMinor(dto.subtotalDecimal, minorUnitScale)
        val taxMinor = parseSafeMinor(dto.taxDecimal, minorUnitScale)
        val rawTotalMinor = parseSafeMinor(dto.totalDecimal, minorUnitScale)
        val totalMinor = if (rawTotalMinor > 0L) rawTotalMinor else MoneyEngine.safeAdd(subtotalMinor, taxMinor)
        val notes = dto.notes.trim()

        val items = dto.items.mapIndexed { idx, item ->
            val desc = item.description.trim().ifBlank { "بند ${idx + 1}" }
            val qtyStr = sanitizeNumberText(item.quantity).ifBlank { "1" }
            val priceStr = sanitizeNumberText(item.unitPriceDecimal).ifBlank { "0" }
            val priceMinor = parseSafeMinor(priceStr, minorUnitScale)
            ScannedInvoiceLine(
                description = desc,
                quantityText = qtyStr,
                unitPriceText = priceStr,
                unitPriceMinor = priceMinor
            )
        }.toMutableList()

        if (items.isEmpty() && totalMinor > 0L) {
            val plainTotal = MoneyEngine.formatMinor(totalMinor, minorUnitScale, minorUnitScale).replace(",", "")
            items += ScannedInvoiceLine(
                description = notes.ifBlank { "مشتريات فاتورة — $supplierName" },
                quantityText = "1",
                unitPriceText = plainTotal,
                unitPriceMinor = totalMinor
            )
        }

        val resolvedSubtotal = if (subtotalMinor > 0L) {
            subtotalMinor
        } else {
            MoneyEngine.safeAdd(totalMinor, MoneyEngine.safeNegate(taxMinor)).coerceAtLeast(0L)
        }

        return ScannedInvoiceData(
            supplierName = supplierName,
            invoiceDate = invoiceDate,
            currencyCode = currencyCode,
            subtotalMinor = resolvedSubtotal,
            taxMinor = taxMinor,
            totalMinor = totalMinor,
            notes = notes,
            items = items
        )
    }

    fun parseSafeMinor(raw: String, scale: Int): Long {
        val cleaned = sanitizeNumberText(raw)
        if (cleaned.isBlank()) return 0L
        return runCatching { MoneyEngine.parseMajorToMinor(cleaned, scale) }.getOrDefault(0L)
    }

    fun sanitizeNumberText(raw: String): String {
        val normalized = raw
            .replace('٠', '0').replace('١', '1').replace('٢', '2')
            .replace('٣', '3').replace('٤', '4').replace('٥', '5')
            .replace('٦', '6').replace('٧', '7').replace('٨', '8')
            .replace('٩', '9')
            .replace('٫', '.')
            .replace("٬", "")
            .replace(",", "")
        return normalized.replace(Regex("[^0-9.]"), "").trim()
    }
}

data class FinancialAdvisorContext(
    val companyName: String,
    val baseCurrencyCode: String,
    val minorUnitScale: Int,
    val displayScale: Int,
    val totalRevenueBaseMinor: Long,
    val totalExpenseBaseMinor: Long,
    val netIncomeBaseMinor: Long,
    val totalAssetsBaseMinor: Long,
    val totalLiabilitiesBaseMinor: Long,
    val endingCashBaseMinor: Long,
    val unpaidReceivablesMinor: Long,
    val unpaidPayablesMinor: Long,
    val lowStockCount: Int,
    val openInvoicesCount: Int,
    val postedEntriesCount: Int,
    val rentalOverdueCount: Int,
    val rentalExpiringCount: Int,
    val isArabic: Boolean
)

/**
 * Formats integer-computed accounting KPIs into a grounded prompt context for the Gemini Financial Advisor.
 * Uses pure Long minor units formatted via MoneyEngine (zero Float/Double).
 */
object AiFinancialSnapshotFormatter {
    fun buildContextSummary(ctx: FinancialAdvisorContext): String {
        fun fmt(minor: Long): String = MoneyEngine.formatMinor(
            amountMinor = minor,
            minorUnitScale = ctx.minorUnitScale,
            displayScale = ctx.displayScale,
            currencyCode = ctx.baseCurrencyCode
        )

        return buildString {
            appendLine("=== Mizan ERP Live Accounting Snapshot ===")
            appendLine("Company: ${ctx.companyName}")
            appendLine("Base Currency: ${ctx.baseCurrencyCode} (scale=${ctx.minorUnitScale})")
            appendLine("Posted Journal Entries: ${ctx.postedEntriesCount}")
            appendLine("Total Revenue: ${fmt(ctx.totalRevenueBaseMinor)}")
            appendLine("Total Expenses & COGS: ${fmt(ctx.totalExpenseBaseMinor)}")
            appendLine("Net Income: ${fmt(ctx.netIncomeBaseMinor)}")
            appendLine("Total Assets: ${fmt(ctx.totalAssetsBaseMinor)}")
            appendLine("Total Liabilities: ${fmt(ctx.totalLiabilitiesBaseMinor)}")
            appendLine("Ending Cash & Bank: ${fmt(ctx.endingCashBaseMinor)}")
            appendLine("Open Receivables (Unpaid Sales Invoices): ${fmt(ctx.unpaidReceivablesMinor)} (open invoices: ${ctx.openInvoicesCount})")
            appendLine("Open Payables (Unpaid Purchase Invoices): ${fmt(ctx.unpaidPayablesMinor)}")
            appendLine("Low Stock Alerts: ${ctx.lowStockCount} items at/below reorder point")
            appendLine("Rental Overdue Installments: ${ctx.rentalOverdueCount} | Expiring Contracts Soon: ${ctx.rentalExpiringCount}")
            appendLine("Response Language: ${if (ctx.isArabic) "Arabic (العربية الواضحة والمختصرة)" else "English (concise executive tone)"}")
        }
    }
}
