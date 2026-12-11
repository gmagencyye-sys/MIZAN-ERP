package com.example.domain.money

/**
 * Unified canonical SHA-256 requestHash builder and conflict guard for non-invoice operational
 * repositories (Rental, Payroll & HR Expenses, Stock Counts, Recurring/Installments, FX Revaluation & Annual Close).
 *
 * Ensures deterministic payload hashing across retries and detects idempotency key reuse with mutated payloads
 * (fail-closed IDEMPOTENCY_CONFLICT).
 */
object OperationRequestHashGuard {

    fun verifyNoConflict(
        operationName: String,
        idempotencyKey: String,
        existingHash: String?,
        incomingHash: String
    ) {
        if (!existingHash.isNullOrBlank() && existingHash != incomingHash) {
            throw LedgerConstraintException(
                code = "IDEMPOTENCY_CONFLICT",
                message = "تعارض مفتاح عدم التكرار ($operationName): المفتاح '$idempotencyKey' مستخدم مسبقاً ببيانات مختلفة"
            )
        }
    }

    fun hashRentalAssetCreation(
        companyId: String,
        code: String,
        nameAr: String,
        category: String,
        currencyCode: String,
        acquisitionCostMinor: Long,
        dailyRateMinor: Long,
        monthlyRateMinor: Long,
        defaultDepositMinor: Long,
        fundingTreasuryAccountId: String?
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "RENTAL_ASSET_CREATE",
        companyId = companyId,
        headerFields = listOf(
            code.trim().uppercase(),
            nameAr.trim(),
            category.trim().lowercase(),
            currencyCode.trim().uppercase(),
            acquisitionCostMinor.toString(),
            dailyRateMinor.toString(),
            monthlyRateMinor.toString(),
            defaultDepositMinor.toString(),
            fundingTreasuryAccountId.orEmpty()
        ),
        lineTokens = emptyList()
    )

    fun hashRentalContractCreation(
        companyId: String,
        assetId: String,
        partyId: String,
        contractType: String,
        startDate: String,
        endDate: String,
        currencyCode: String,
        rateOrTotalMinor: Long,
        securityDepositMinor: Long,
        installmentsCount: Int
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "RENTAL_CONTRACT_CREATE",
        companyId = companyId,
        headerFields = listOf(
            assetId,
            partyId,
            contractType.trim().lowercase(),
            startDate.trim(),
            endDate.trim(),
            currencyCode.trim().uppercase(),
            rateOrTotalMinor.toString(),
            securityDepositMinor.toString(),
            installmentsCount.toString()
        ),
        lineTokens = emptyList()
    )

    fun hashRentalMaintenance(
        companyId: String,
        assetId: String,
        category: String,
        description: String,
        costMinor: Long,
        currencyCode: String,
        expenseDate: String,
        treasuryLedgerAccountId: String
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "RENTAL_MAINTENANCE",
        companyId = companyId,
        headerFields = listOf(
            assetId,
            category.trim().lowercase(),
            description.trim(),
            costMinor.toString(),
            currencyCode.trim().uppercase(),
            expenseDate.trim(),
            treasuryLedgerAccountId
        ),
        lineTokens = emptyList()
    )

    fun hashPayrollRun(
        companyId: String,
        periodMonth: String,
        currencyCode: String,
        lineTokens: List<String>
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "PAYROLL_RUN",
        companyId = companyId,
        headerFields = listOf(periodMonth.trim(), currencyCode.trim().uppercase()),
        lineTokens = lineTokens.sorted()
    )

    fun hashExpenseClaim(
        companyId: String,
        employeeId: String,
        claimDate: String,
        category: String,
        currencyCode: String,
        amountMinor: Long,
        description: String
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "EXPENSE_CLAIM",
        companyId = companyId,
        headerFields = listOf(
            employeeId,
            claimDate.trim(),
            category.trim().lowercase(),
            currencyCode.trim().uppercase(),
            amountMinor.toString(),
            description.trim()
        ),
        lineTokens = emptyList()
    )

    fun hashStockCount(
        companyId: String,
        sessionId: String,
        warehouseId: String,
        countDate: String,
        lineTokens: List<String>
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "STOCK_COUNT_ADJUSTMENT",
        companyId = companyId,
        headerFields = listOf(sessionId, warehouseId, countDate.trim()),
        lineTokens = lineTokens.sorted()
    )

    fun hashRecurringExecution(
        companyId: String,
        templateId: String,
        dueDate: String,
        partyId: String,
        currencyCode: String,
        amountMinor: Long
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "RECURRING_EXECUTION",
        companyId = companyId,
        headerFields = listOf(templateId, dueDate.trim(), partyId, currencyCode.trim().uppercase(), amountMinor.toString()),
        lineTokens = emptyList()
    )

    fun hashInstallmentCollection(
        companyId: String,
        planId: String,
        itemId: String,
        installmentNo: Int,
        dueDate: String,
        currencyCode: String,
        amountMinor: Long,
        treasuryAccountId: String
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "INSTALLMENT_COLLECTION",
        companyId = companyId,
        headerFields = listOf(
            planId,
            itemId,
            installmentNo.toString(),
            dueDate.trim(),
            currencyCode.trim().uppercase(),
            amountMinor.toString(),
            treasuryAccountId
        ),
        lineTokens = emptyList()
    )

    fun hashJournalDraftPosting(
        companyId: String,
        draftId: String,
        fiscalPeriodId: String,
        entryDate: String,
        description: String,
        lineTokens: List<String>
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "JOURNAL_DRAFT_POST",
        companyId = companyId,
        headerFields = listOf(draftId, fiscalPeriodId, entryDate.trim(), description.trim()),
        lineTokens = lineTokens
    )

    fun hashAnnualClose(
        companyId: String,
        fiscalPeriodId: String,
        retainedEarningsAccountId: String,
        closingDate: String
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "ANNUAL_CLOSE",
        companyId = companyId,
        headerFields = listOf(fiscalPeriodId, retainedEarningsAccountId, closingDate.trim()),
        lineTokens = emptyList()
    )

    fun hashFxRevaluation(
        companyId: String,
        fiscalPeriodId: String,
        revalDate: String,
        foreignCurrencyCode: String,
        closingRateDecimal: String,
        fxGainLossAccountId: String
    ): String = MoneyEngine.computeCanonicalCommercialHash(
        documentKind = "FX_REVALUATION",
        companyId = companyId,
        headerFields = listOf(
            fiscalPeriodId,
            revalDate.trim(),
            foreignCurrencyCode.trim().uppercase(),
            closingRateDecimal.trim(),
            fxGainLossAccountId
        ),
        lineTokens = emptyList()
    )
}
