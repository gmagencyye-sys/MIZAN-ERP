package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.MizanDatabase
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.RentalAssetEntity
import com.example.data.local.entity.RentalContractEntity
import com.example.data.local.entity.RentalInstallmentEntity
import com.example.data.local.entity.RentalMaintenanceLogEntity
import com.example.domain.model.PostJournalEntryCommand
import com.example.domain.model.PostingDraftLine
import com.example.domain.model.PostingMapKeys
import com.example.domain.money.LedgerConstraintException
import com.example.domain.money.OperationRequestHashGuard
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Pure exact integer accounting helpers for Rental & Lease-to-Own ERP.
 * Zero Float/Double usage anywhere.
 */
object RentalAccountingMath {

    /**
     * Splits a Lease-to-Own contract total (minus down payment and optional final balloon)
     * across [installmentCount] installments using pure Long arithmetic with zero rounding loss.
     */
    fun buildLeaseToOwnScheduleMinor(
        contractTotalMinor: Long,
        downPaymentMinor: Long,
        balloonPaymentMinor: Long,
        installmentCount: Int
    ): List<Long> {
        require(contractTotalMinor > 0L) { "إجمالي قيمة العقد يجب أن يكون أكبر من الصفر" }
        require(downPaymentMinor >= 0L && balloonPaymentMinor >= 0L) { "الدفعة المقدمة ودفعة التمليك لا يمكن أن تكونا سالبتين" }
        val financedMinor = contractTotalMinor - downPaymentMinor - balloonPaymentMinor
        require(financedMinor >= 0L) { "الدفعة المقدمة ودفعة التمليك تتجاوزان إجمالي العقد" }

        val list = mutableListOf<Long>()
        if (financedMinor > 0L) {
            if (installmentCount <= 1) {
                list.add(financedMinor)
            } else {
                list.addAll(InstallmentMath.splitExactMinor(financedMinor, installmentCount))
            }
        }
        if (balloonPaymentMinor > 0L) {
            list.add(balloonPaymentMinor)
        }
        return list
    }

    /**
     * Validates security deposit settlement (refund + forfeited damages/arrears == remaining deposit).
     */
    fun validateDepositSettlement(
        remainingDepositMinor: Long,
        refundMinor: Long,
        forfeitMinor: Long
    ) {
        if (refundMinor < 0L || forfeitMinor < 0L) {
            throw LedgerConstraintException("22P02", "مبالغ تسوية التأمين يجب أن تكون موجبة أو صفراً")
        }
        if (refundMinor + forfeitMinor != remainingDepositMinor) {
            throw LedgerConstraintException(
                "22P02",
                "مجموع المبلغ المسترد ($refundMinor) والمقاصّ ($forfeitMinor) يجب أن يساوي رصيد التأمين ($remainingDepositMinor)"
            )
        }
    }

    /**
     * Caps Lease-to-Own ownership-transfer derecognition (Debit 5260 / Credit 1250) to the verified
     * positive ledger balance of account 1250 so the Rentable Assets account can NEVER turn negative.
     */
    fun computeSafeDerecognitionMinor(
        assetBookValueMinor: Long,
        actualAccount1250BalanceMinor: Long
    ): Long {
        if (assetBookValueMinor <= 0L || actualAccount1250BalanceMinor <= 0L) return 0L
        return minOf(assetBookValueMinor, actualAccount1250BalanceMinor)
    }

    /**
     * Ownership progress in basis points (0..10000 = 0.00%..100.00%) using pure BigInteger math.
     */
    fun ownershipProgressBps(paidMinor: Long, totalMinor: Long): Int {
        if (totalMinor <= 0L || paidMinor <= 0L) return 0
        val bps = BigInteger.valueOf(paidMinor)
            .multiply(BigInteger.valueOf(10_000L))
            .divide(BigInteger.valueOf(totalMinor))
            .toLong()
        return bps.coerceIn(0L, 10_000L).toInt()
    }

    /**
     * Per-asset net profit & capital recovery basis points (10000 = 100.00%).
     */
    fun computeAssetProfitAndRecoveryBps(
        collectedRentMinor: Long,
        maintenanceCostMinor: Long,
        purchaseCostMinor: Long
    ): Pair<Long, Long> {
        val netProfit = collectedRentMinor - maintenanceCostMinor
        if (purchaseCostMinor <= 0L) return netProfit to 0L
        val recoveryBps = BigInteger.valueOf(netProfit)
            .multiply(BigInteger.valueOf(10_000L))
            .divide(BigInteger.valueOf(purchaseCostMinor))
            .toLong()
        return netProfit to recoveryBps
    }
}

data class CreateRentalAssetCommand(
    val companyId: String,
    val branchId: String?,
    val fiscalPeriodId: String?,
    val assetType: String, // vehicle | real_estate | motorcycle | equipment | custom
    val nameAr: String,
    val nameEn: String,
    val uniqueIdentifier: String,
    val currencyCode: String,
    val purchaseCostMinor: Long,
    val capitalizeInLedger: Boolean,
    val fundingLedgerAccountId: String?, // e.g., Cash/Bank 1010 or Owner Capital 3010
    val insuranceExpiry: String = "",
    val licenseExpiry: String = "",
    val notes: String = "",
    val actorUserId: String,
    val idempotencyKey: String? = null
)

data class CreateRentalContractCommand(
    val companyId: String,
    val branchId: String?,
    val fiscalPeriodId: String,
    val assetId: String,
    val tenantPartyId: String,
    val contractType: String, // operating | lease_to_own
    val billingCycle: String, // hourly | daily | weekly | monthly | yearly
    val autoRenew: Boolean,
    val currencyCode: String,
    val rateOrTotalMinor: Long,
    val downPaymentMinor: Long,
    val balloonPaymentMinor: Long,
    val securityDepositMinor: Long,
    val installmentCount: Int,
    val startDateIso: String,
    val treasuryLedgerAccountId: String,
    val guarantorName: String,
    val guarantorNationalId: String,
    val guarantorPhone: String,
    val notes: String,
    val actorUserId: String,
    val idempotencyKey: String? = null
)

data class OwnershipTransferResult(
    val contract: RentalContractEntity,
    val asset: RentalAssetEntity,
    val derecognizedMinor: Long,
    val journalEntryId: String?
)

/**
 * Strict Double-Entry Repository for Rental & Lease-to-Own ERP.
 * Posts balanced journal entries behind the scenes for:
 * - Asset capitalization (1250)
 * - Security deposit liability (2150 — never revenue) & refund/forfeit settlement
 * - Operating rental collections (4150) & unearned advance rent (2160)
 * - Lease-to-Own receivables (1128), deferred revenue (2165), realized revenue (4155),
 *   ownership transfer cost (5260) with non-negative 1250 guard, and early termination
 * - Per-asset maintenance expenses (5250) for SQL asset profitability reporting.
 */
class RentalLeaseRepository(
    private val db: MizanDatabase,
    private val ledgerRepository: LedgerRepository,
    private val provisioningRepository: CompanyProvisioningRepository
) {

    private suspend fun resolveAccountId(companyId: String, mapKey: String, fallbackCode: String): String {
        val mapped = db.enterpriseDao().getActivePostingMap(companyId, mapKey)?.accountId
        if (!mapped.isNullOrBlank()) return mapped
        val byCode = db.ledgerDao().getAccounts(companyId).firstOrNull { it.code == fallbackCode }?.id
        return byCode ?: throw LedgerConstraintException(
            "404_ACCOUNT",
            "تعذّر العثور على الحساب المحاسبي ($fallbackCode) في دليل الحسابات"
        )
    }

    suspend fun createRentalAsset(cmd: CreateRentalAssetCommand): RentalAssetEntity {
        val cleanName = cmd.nameAr.trim()
        require(cleanName.isNotBlank()) { "يرجى إدخال اسم الأصل المؤجّر" }
        require(cmd.purchaseCostMinor >= 0L) { "تكلفة الأصل لا يمكن أن تكون سالبة" }

        provisioningRepository.ensureRentalAccountsExist(cmd.companyId)
        val nowIso = Instant.now().toString()
        val requestHash = OperationRequestHashGuard.hashRentalAssetCreation(
            companyId = cmd.companyId,
            code = cmd.uniqueIdentifier,
            nameAr = cleanName,
            category = cmd.assetType,
            currencyCode = cmd.currencyCode,
            acquisitionCostMinor = cmd.purchaseCostMinor,
            dailyRateMinor = 0L,
            monthlyRateMinor = 0L,
            defaultDepositMinor = 0L,
            fundingTreasuryAccountId = cmd.fundingLedgerAccountId
        )
        val effectiveIdemKey = cmd.idempotencyKey?.trim()?.takeIf { it.isNotBlank() }
            ?: "rast-cap-${requestHash.take(16)}"
        val assetId = "rast-${UUID.randomUUID().toString().take(8)}"

        var capitalized = false
        if (cmd.capitalizeInLedger && cmd.purchaseCostMinor > 0L) {
            val periodId = cmd.fiscalPeriodId
                ?: throw LedgerConstraintException("400_PERIOD", "يرجى وجود فترة مالية مفتوحة لإثبات قيد شراء/رأسملة الأصل")
            val fundingAccId = cmd.fundingLedgerAccountId
                ?: resolveAccountId(cmd.companyId, PostingMapKeys.OPENING_EQUITY, "3010")
            val assetAcc1250 = resolveAccountId(cmd.companyId, PostingMapKeys.RENTABLE_ASSETS, "1250")

            ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = cmd.companyId,
                    fiscalPeriodId = periodId,
                    entryDate = LocalDate.now().toString(),
                    description = "إثبات أصل مؤجّر في الدفاتر: $cleanName (${cmd.uniqueIdentifier})",
                    idempotencyKey = effectiveIdemKey,
                    actorUserId = cmd.actorUserId,
                    lines = listOf(
                        PostingDraftLine(
                            accountId = assetAcc1250,
                            currencyCode = cmd.currencyCode,
                            amountMinor = cmd.purchaseCostMinor,
                            exchangeRate = "1.000000",
                            memo = "رسملة الأصل المؤجّر $cleanName"
                        ),
                        PostingDraftLine(
                            accountId = fundingAccId,
                            currencyCode = cmd.currencyCode,
                            amountMinor = -cmd.purchaseCostMinor,
                            exchangeRate = "1.000000",
                            memo = "تمويل / رصيد افتتاحي للأصل $cleanName"
                        )
                    )
                )
            )
            capitalized = true
        }

        val entity = RentalAssetEntity(
            id = assetId,
            companyId = cmd.companyId,
            branchId = cmd.branchId,
            assetType = cmd.assetType,
            nameAr = cleanName,
            nameEn = cmd.nameEn.trim().ifBlank { cleanName },
            uniqueIdentifier = cmd.uniqueIdentifier.trim().ifBlank { assetId.uppercase() },
            currencyCode = cmd.currencyCode,
            purchaseCostMinor = cmd.purchaseCostMinor,
            bookValueMinor = if (capitalized) cmd.purchaseCostMinor else 0L,
            isCapitalizedInLedger = capitalized,
            status = "available",
            insuranceExpiry = cmd.insuranceExpiry.trim(),
            licenseExpiry = cmd.licenseExpiry.trim(),
            notes = cmd.notes.trim(),
            isActive = true,
            createdAt = nowIso
        )
        db.rentalAndMonetizationDao().upsertRentalAsset(entity)
        db.ledgerDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = cmd.companyId,
                actorUserId = cmd.actorUserId,
                action = "create_rental_asset",
                entityTable = "rental_assets",
                entityId = entity.id,
                summary = "${entity.uniqueIdentifier} | hash=${requestHash.take(16)}",
                createdAt = nowIso
            )
        )
        return entity
    }

    suspend fun updateAssetStatus(assetId: String, newStatus: String) {
        val dao = db.rentalAndMonetizationDao()
        val asset = dao.getRentalAssetById(assetId) ?: return
        dao.updateRentalAsset(asset.copy(status = newStatus))
    }

    suspend fun createRentalContract(cmd: CreateRentalContractCommand): RentalContractEntity {
        val dao = db.rentalAndMonetizationDao()
        val asset = dao.getRentalAssetById(cmd.assetId)
            ?: throw LedgerConstraintException("404_ASSET", "الأصل المختار غير موجود")
        if (asset.status != "available") {
            throw LedgerConstraintException("409_ASSET_BUSY", "هذا الأصل غير متاح حالياً للتأجير (الحالة: ${asset.status})")
        }
        require(cmd.rateOrTotalMinor > 0L) { "قيمة الإيجار / العقد يجب أن تكون أكبر من الصفر" }

        provisioningRepository.ensureRentalAccountsExist(cmd.companyId)

        val startDate = runCatching { LocalDate.parse(cmd.startDateIso) }.getOrDefault(LocalDate.now())
        val count = cmd.installmentCount.coerceIn(1, 60)
        val contractId = "rcnt-${UUID.randomUUID().toString().take(8)}"
        val prefix = if (cmd.contractType == "lease_to_own") "LTO" else "RNT"
        val contractNumber = "$prefix-${startDate.year}-${UUID.randomUUID().toString().take(4).uppercase()}"
        val nowIso = Instant.now().toString()

        val scheduleAmounts: List<Long> = if (cmd.contractType == "lease_to_own") {
            RentalAccountingMath.buildLeaseToOwnScheduleMinor(
                contractTotalMinor = cmd.rateOrTotalMinor,
                downPaymentMinor = cmd.downPaymentMinor,
                balloonPaymentMinor = cmd.balloonPaymentMinor,
                installmentCount = count
            )
        } else {
            List(count) { cmd.rateOrTotalMinor }
        }

        fun computeDueDate(stepIndex: Int): LocalDate = when (cmd.billingCycle) {
            "hourly", "daily" -> startDate.plusDays(stepIndex.toLong())
            "weekly" -> startDate.plusWeeks(stepIndex.toLong())
            "yearly" -> startDate.plusYears(stepIndex.toLong())
            else -> startDate.plusMonths(stepIndex.toLong())
        }

        val endDate = computeDueDate(scheduleAmounts.size.coerceAtLeast(1))

        val acc2150Deposit = resolveAccountId(cmd.companyId, PostingMapKeys.TENANT_SECURITY_DEPOSITS, "2150")
        val acc2160Unearned = resolveAccountId(cmd.companyId, PostingMapKeys.UNEARNED_RENTAL_REVENUE, "2160")
        val acc1128LtoAr = resolveAccountId(cmd.companyId, PostingMapKeys.LEASE_TO_OWN_RECEIVABLE, "1128")
        val acc2165LtoDeferred = resolveAccountId(cmd.companyId, PostingMapKeys.DEFERRED_LEASE_REVENUE, "2165")
        val acc4155LtoRev = resolveAccountId(cmd.companyId, PostingMapKeys.LEASE_TO_OWN_REVENUE, "4155")

        // 1. Security Deposit -> STRICTLY Liability 2150 (never revenue)
        if (cmd.securityDepositMinor > 0L) {
            ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = cmd.companyId,
                    fiscalPeriodId = cmd.fiscalPeriodId,
                    entryDate = startDate.toString(),
                    description = "استلام مبلغ تأمين مسترد لعقد $contractNumber — ${asset.nameAr}",
                    idempotencyKey = "rcnt-dep-$contractId",
                    actorUserId = cmd.actorUserId,
                    lines = listOf(
                        PostingDraftLine(cmd.treasuryLedgerAccountId, cmd.currencyCode, cmd.securityDepositMinor, "1.000000", "تأمين مسترد مقبوض"),
                        PostingDraftLine(acc2150Deposit, cmd.currencyCode, -cmd.securityDepositMinor, "1.000000", "أمانة مستأجر (التزام مسترد)")
                    )
                )
            )
        }

        var initialPaidMinor = 0L

        if (cmd.contractType == "lease_to_own") {
            // 2a. Originate Lease-to-Own financing receivable vs deferred revenue
            ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = cmd.companyId,
                    fiscalPeriodId = cmd.fiscalPeriodId,
                    entryDate = startDate.toString(),
                    description = "إثبات عقد إيجار منتهي بالتمليك $contractNumber — ${asset.nameAr}",
                    idempotencyKey = "rcnt-lto-orig-$contractId",
                    actorUserId = cmd.actorUserId,
                    lines = listOf(
                        PostingDraftLine(acc1128LtoAr, cmd.currencyCode, cmd.rateOrTotalMinor, "1.000000", "ذمة عقد تمليك $contractNumber"),
                        PostingDraftLine(acc2165LtoDeferred, cmd.currencyCode, -cmd.rateOrTotalMinor, "1.000000", "إيراد إيجار تمليكي مؤجل")
                    )
                )
            )
            // 2b. Down payment collected immediately -> reduce receivable 1128 & recognize realized revenue 4155
            if (cmd.downPaymentMinor > 0L) {
                ledgerRepository.postJournalEntry(
                    PostJournalEntryCommand(
                        companyId = cmd.companyId,
                        fiscalPeriodId = cmd.fiscalPeriodId,
                        entryDate = startDate.toString(),
                        description = "تحصيل الدفعة المقدمة لعقد التمليك $contractNumber",
                        idempotencyKey = "rcnt-lto-down-$contractId",
                        actorUserId = cmd.actorUserId,
                        lines = listOf(
                            PostingDraftLine(cmd.treasuryLedgerAccountId, cmd.currencyCode, cmd.downPaymentMinor, "1.000000", "دفعة مقدمة عقد تمليك"),
                            PostingDraftLine(acc1128LtoAr, cmd.currencyCode, -cmd.downPaymentMinor, "1.000000", "تسديد من ذمة عقد التمليك"),
                            PostingDraftLine(acc2165LtoDeferred, cmd.currencyCode, cmd.downPaymentMinor, "1.000000", "تحويل من الإيراد المؤجل"),
                            PostingDraftLine(acc4155LtoRev, cmd.currencyCode, -cmd.downPaymentMinor, "1.000000", "اعتراف بإيراد إيجار تمليكي")
                        )
                    )
                )
                initialPaidMinor = cmd.downPaymentMinor
            }
        } else if (cmd.downPaymentMinor > 0L) {
            // 2c. Operating Rental Advance Rent -> Liability 2160 (Unearned Rental Revenue)
            ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = cmd.companyId,
                    fiscalPeriodId = cmd.fiscalPeriodId,
                    entryDate = startDate.toString(),
                    description = "استلام إيجار مقدم لعقد $contractNumber — ${asset.nameAr}",
                    idempotencyKey = "rcnt-op-adv-$contractId",
                    actorUserId = cmd.actorUserId,
                    lines = listOf(
                        PostingDraftLine(cmd.treasuryLedgerAccountId, cmd.currencyCode, cmd.downPaymentMinor, "1.000000", "إيجار مقدم مقبوض"),
                        PostingDraftLine(acc2160Unearned, cmd.currencyCode, -cmd.downPaymentMinor, "1.000000", "إيراد إيجار غير مكتسب")
                    )
                )
            )
            initialPaidMinor = cmd.downPaymentMinor
        }

        val contract = RentalContractEntity(
            id = contractId,
            companyId = cmd.companyId,
            branchId = cmd.branchId,
            assetId = cmd.assetId,
            tenantPartyId = cmd.tenantPartyId,
            contractNumber = contractNumber,
            contractType = cmd.contractType,
            billingCycle = cmd.billingCycle,
            autoRenew = cmd.autoRenew,
            currencyCode = cmd.currencyCode,
            rateOrTotalMinor = cmd.rateOrTotalMinor,
            downPaymentMinor = cmd.downPaymentMinor,
            balloonPaymentMinor = cmd.balloonPaymentMinor,
            securityDepositMinor = cmd.securityDepositMinor,
            installmentCount = scheduleAmounts.size,
            paidAmountMinor = initialPaidMinor,
            startDate = startDate.toString(),
            endDate = endDate.toString(),
            guarantorName = cmd.guarantorName.trim(),
            guarantorNationalId = cmd.guarantorNationalId.trim(),
            guarantorPhone = cmd.guarantorPhone.trim(),
            status = "active",
            notes = cmd.notes.trim(),
            createdAt = nowIso
        )

        val installments = scheduleAmounts.mapIndexed { idx, amt ->
            RentalInstallmentEntity(
                id = "rins-${UUID.randomUUID().toString().take(8)}",
                companyId = cmd.companyId,
                contractId = contractId,
                sequenceNo = idx + 1,
                dueDate = computeDueDate(idx).toString(),
                amountMinor = amt,
                status = "pending"
            )
        }

        db.withTransaction {
            dao.upsertRentalContract(contract)
            dao.insertRentalInstallments(installments)
            dao.updateRentalAsset(asset.copy(status = "rented"))
        }

        return contract
    }

    /**
     * Collects a rental cycle or Lease-to-Own installment with optional extra fees
     * (late fees, extra km, water/electricity, damages) and posts a balanced double-entry journal entry.
     * Automatically triggers ownership transfer when the final Lease-to-Own installment is collected!
     */
    suspend fun collectRentalInstallment(
        installmentId: String,
        fiscalPeriodId: String,
        treasuryLedgerAccountId: String,
        extraFeeMinor: Long = 0L,
        actorUserId: String
    ): Pair<RentalContractEntity, OwnershipTransferResult?> {
        require(extraFeeMinor >= 0L) { "البدلات الإضافية لا يمكن أن تكون سالبة" }
        val dao = db.rentalAndMonetizationDao()
        val inst = dao.getRentalInstallmentById(installmentId)
            ?: throw LedgerConstraintException("404_INSTALLMENT", "القسط المطلوب غير موجود")
        if (inst.status == "paid") {
            throw LedgerConstraintException("409_ALREADY_PAID", "تم تحصيل هذا القسط مسبقاً")
        }
        val contract = dao.getRentalContractById(inst.contractId)
            ?: throw LedgerConstraintException("404_CONTRACT", "العقد المرتبط غير موجود")

        provisioningRepository.ensureRentalAccountsExist(contract.companyId)
        val totalCollected = inst.amountMinor + extraFeeMinor
        val today = LocalDate.now().toString()
        val nowIso = Instant.now().toString()

        val acc4150OpRev = resolveAccountId(contract.companyId, PostingMapKeys.OPERATING_RENTAL_REVENUE, "4150")
        val acc1128LtoAr = resolveAccountId(contract.companyId, PostingMapKeys.LEASE_TO_OWN_RECEIVABLE, "1128")
        val acc2165LtoDeferred = resolveAccountId(contract.companyId, PostingMapKeys.DEFERRED_LEASE_REVENUE, "2165")
        val acc4155LtoRev = resolveAccountId(contract.companyId, PostingMapKeys.LEASE_TO_OWN_REVENUE, "4155")

        val lines = mutableListOf<PostingDraftLine>()
        if (contract.contractType == "lease_to_own") {
            lines.add(PostingDraftLine(treasuryLedgerAccountId, contract.currencyCode, totalCollected, "1.000000", "تحصيل قسط تمليك #${inst.sequenceNo} (${contract.contractNumber})"))
            lines.add(PostingDraftLine(acc1128LtoAr, contract.currencyCode, -inst.amountMinor, "1.000000", "تسديد قسط #${inst.sequenceNo} من ذمة التمليك"))
            lines.add(PostingDraftLine(acc2165LtoDeferred, contract.currencyCode, inst.amountMinor, "1.000000", "اعتراف بالإيراد المؤجل"))
            lines.add(PostingDraftLine(acc4155LtoRev, contract.currencyCode, -inst.amountMinor, "1.000000", "إيراد إيجار تمليكي محقق"))
            if (extraFeeMinor > 0L) {
                lines.add(PostingDraftLine(acc4150OpRev, contract.currencyCode, -extraFeeMinor, "1.000000", "بدلات تأخير / مصاريف إضافية"))
            }
        } else {
            lines.add(PostingDraftLine(treasuryLedgerAccountId, contract.currencyCode, totalCollected, "1.000000", "تحصيل إيجار #${inst.sequenceNo} (${contract.contractNumber})"))
            lines.add(PostingDraftLine(acc4150OpRev, contract.currencyCode, -totalCollected, "1.000000", "إيراد إيجار تشغيلي وبدلات"))
        }

        val postedEntry = ledgerRepository.postJournalEntry(
            PostJournalEntryCommand(
                companyId = contract.companyId,
                fiscalPeriodId = fiscalPeriodId,
                entryDate = today,
                description = "تحصيل ${if (contract.contractType == "lease_to_own") "قسط تمليك" else "دفعة إيجار"} #${inst.sequenceNo} — عقد ${contract.contractNumber}",
                idempotencyKey = "rins-pay-${inst.id}",
                actorUserId = actorUserId,
                lines = lines
            )
        )

        val updatedInst = inst.copy(
            extraFeeMinor = extraFeeMinor,
            paidMinor = totalCollected,
            status = "paid",
            journalEntryId = postedEntry.entry.id,
            paidAt = nowIso
        )
        val updatedContract = contract.copy(
            paidAmountMinor = contract.paidAmountMinor + inst.amountMinor,
            extraFeesMinor = contract.extraFeesMinor + extraFeeMinor
        )

        db.withTransaction {
            dao.updateRentalInstallment(updatedInst)
            dao.updateRentalContract(updatedContract)
        }

        // Check if all Lease-to-Own installments are now paid -> auto-complete ownership transfer!
        val allInstallments = dao.getInstallmentsForContract(contract.id)
        val allPaid = allInstallments.isNotEmpty() && allInstallments.all { it.status == "paid" }
        var transferResult: OwnershipTransferResult? = null
        if (contract.contractType == "lease_to_own" && allPaid) {
            transferResult = completeLeaseToOwnOwnershipTransfer(
                contractId = contract.id,
                fiscalPeriodId = fiscalPeriodId,
                actorUserId = actorUserId
            )
        }

        return (transferResult?.contract ?: updatedContract) to transferResult
    }

    /**
     * Completes Lease-to-Own ownership transfer:
     * Checks verified SQL ledger balance of 1250 before posting Debit 5260 / Credit 1250
     * so account 1250 can NEVER go negative!
     */
    suspend fun completeLeaseToOwnOwnershipTransfer(
        contractId: String,
        fiscalPeriodId: String,
        actorUserId: String
    ): OwnershipTransferResult {
        val dao = db.rentalAndMonetizationDao()
        val contract = dao.getRentalContractById(contractId)
            ?: throw LedgerConstraintException("404_CONTRACT", "العقد غير موجود")
        val asset = dao.getRentalAssetById(contract.assetId)
            ?: throw LedgerConstraintException("404_ASSET", "الأصل المرتبط غير موجود")

        provisioningRepository.ensureRentalAccountsExist(contract.companyId)
        val acc1250 = resolveAccountId(contract.companyId, PostingMapKeys.RENTABLE_ASSETS, "1250")
        val acc5260 = resolveAccountId(contract.companyId, PostingMapKeys.RENTAL_OWNERSHIP_TRANSFER_COST, "5260")

        val actual1250Balance = dao.getAccountNetBalanceMinor(contract.companyId, acc1250)
        val derecognizeMinor = RentalAccountingMath.computeSafeDerecognitionMinor(
            assetBookValueMinor = asset.bookValueMinor,
            actualAccount1250BalanceMinor = actual1250Balance
        )

        var entryId: String? = null
        if (derecognizeMinor > 0L) {
            val posted = ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = contract.companyId,
                    fiscalPeriodId = fiscalPeriodId,
                    entryDate = LocalDate.now().toString(),
                    description = "إتمام التمليك ونقل ملكية الأصل (${asset.nameAr}) — عقد ${contract.contractNumber}",
                    idempotencyKey = "rcnt-own-xfer-${contract.id}",
                    actorUserId = actorUserId,
                    lines = listOf(
                        PostingDraftLine(acc5260, contract.currencyCode, derecognizeMinor, "1.000000", "تكلفة أصل مملّك بعقد إيجار تمليكي"),
                        PostingDraftLine(acc1250, contract.currencyCode, -derecognizeMinor, "1.000000", "إقفال القيمة الدفترية للأصل ${asset.nameAr}")
                    )
                )
            )
            entryId = posted.entry.id
        }

        val updatedAsset = asset.copy(
            status = "owned_transferred",
            bookValueMinor = (asset.bookValueMinor - derecognizeMinor).coerceAtLeast(0L)
        )
        val updatedContract = contract.copy(status = "owned_transferred")

        db.withTransaction {
            dao.updateRentalAsset(updatedAsset)
            dao.updateRentalContract(updatedContract)
        }

        return OwnershipTransferResult(
            contract = updatedContract,
            asset = updatedAsset,
            derecognizedMinor = derecognizeMinor,
            journalEntryId = entryId
        )
    }

    /**
     * Closes or terminates a rental contract early, settles Security Deposit liability (2150)
     * into Refund (Treasury) and/or Forfeited Damages/Arrears (4150), cancels remaining Lease-to-Own
     * unearned balance if terminated early, and returns asset to available or maintenance.
     */
    suspend fun settleDepositAndCloseContract(
        contractId: String,
        fiscalPeriodId: String,
        treasuryLedgerAccountId: String,
        refundToTenantMinor: Long,
        forfeitForDamagesMinor: Long,
        earlyTermination: Boolean,
        sendAssetToMaintenance: Boolean,
        actorUserId: String
    ): RentalContractEntity {
        val dao = db.rentalAndMonetizationDao()
        val contract = dao.getRentalContractById(contractId)
            ?: throw LedgerConstraintException("404_CONTRACT", "العقد غير موجود")
        val asset = dao.getRentalAssetById(contract.assetId)
            ?: throw LedgerConstraintException("404_ASSET", "الأصل المرتبط غير موجود")

        provisioningRepository.ensureRentalAccountsExist(contract.companyId)
        val remainingDeposit = (contract.securityDepositMinor - contract.depositRefundedMinor - contract.depositForfeitedMinor)
            .coerceAtLeast(0L)
        RentalAccountingMath.validateDepositSettlement(remainingDeposit, refundToTenantMinor, forfeitForDamagesMinor)

        val today = LocalDate.now().toString()
        val acc2150Deposit = resolveAccountId(contract.companyId, PostingMapKeys.TENANT_SECURITY_DEPOSITS, "2150")
        val acc4150OpRev = resolveAccountId(contract.companyId, PostingMapKeys.OPERATING_RENTAL_REVENUE, "4150")
        val acc1128LtoAr = resolveAccountId(contract.companyId, PostingMapKeys.LEASE_TO_OWN_RECEIVABLE, "1128")
        val acc2165LtoDeferred = resolveAccountId(contract.companyId, PostingMapKeys.DEFERRED_LEASE_REVENUE, "2165")

        // 1. Settle Security Deposit Liability (2150)
        if (remainingDeposit > 0L) {
            val depLines = mutableListOf(
                PostingDraftLine(acc2150Deposit, contract.currencyCode, remainingDeposit, "1.000000", "إقفال أمانة تأمين عقد ${contract.contractNumber}")
            )
            if (refundToTenantMinor > 0L) {
                depLines.add(PostingDraftLine(treasuryLedgerAccountId, contract.currencyCode, -refundToTenantMinor, "1.000000", "ردّ مبلغ التأمين للمستأجر"))
            }
            if (forfeitForDamagesMinor > 0L) {
                depLines.add(PostingDraftLine(acc4150OpRev, contract.currencyCode, -forfeitForDamagesMinor, "1.000000", "مقاصّة تلفيات / متأخرات من التأمين"))
            }
            ledgerRepository.postJournalEntry(
                PostJournalEntryCommand(
                    companyId = contract.companyId,
                    fiscalPeriodId = fiscalPeriodId,
                    entryDate = today,
                    description = "تسوية مبلغ التأمين لعقد ${contract.contractNumber}",
                    idempotencyKey = "rcnt-dep-settle-${contract.id}",
                    actorUserId = actorUserId,
                    lines = depLines
                )
            )
        }

        // 2. If early termination of a Lease-to-Own contract, cancel uncollected balance (Debit 2165 / Credit 1128)
        if (earlyTermination && contract.contractType == "lease_to_own") {
            val unpaidPrincipal = (contract.rateOrTotalMinor - contract.paidAmountMinor).coerceAtLeast(0L)
            if (unpaidPrincipal > 0L) {
                ledgerRepository.postJournalEntry(
                    PostJournalEntryCommand(
                        companyId = contract.companyId,
                        fiscalPeriodId = fiscalPeriodId,
                        entryDate = today,
                        description = "تسوية فسخ مبكر واسترداد أصل — عقد تمليك ${contract.contractNumber}",
                        idempotencyKey = "rcnt-lto-term-${contract.id}",
                        actorUserId = actorUserId,
                        lines = listOf(
                            PostingDraftLine(acc2165LtoDeferred, contract.currencyCode, unpaidPrincipal, "1.000000", "إلغاء الإيراد المؤجل المتبقي"),
                            PostingDraftLine(acc1128LtoAr, contract.currencyCode, -unpaidPrincipal, "1.000000", "إقفال ذمة التمليك غير المستحقة")
                        )
                    )
                )
            }
        }

        val updatedContract = contract.copy(
            depositRefundedMinor = contract.depositRefundedMinor + refundToTenantMinor,
            depositForfeitedMinor = contract.depositForfeitedMinor + forfeitForDamagesMinor,
            status = if (earlyTermination) "terminated" else "completed"
        )
        val nextAssetStatus = if (sendAssetToMaintenance) "maintenance" else "available"

        db.withTransaction {
            dao.updateRentalContract(updatedContract)
            if (earlyTermination) {
                val items = dao.getInstallmentsForContract(contract.id)
                items.filter { it.status != "paid" }.forEach {
                    dao.updateRentalInstallment(it.copy(status = "waived"))
                }
            }
            if (asset.status != "owned_transferred") {
                dao.updateRentalAsset(asset.copy(status = nextAssetStatus))
            }
        }
        return updatedContract
    }

    /**
     * Records a per-asset maintenance / spare parts / insurance / license cost
     * and posts Debit 5250 / Credit Treasury to drive SQL asset profitability reporting.
     */
    suspend fun recordAssetMaintenanceExpense(
        companyId: String,
        branchId: String?,
        assetId: String,
        fiscalPeriodId: String,
        treasuryLedgerAccountId: String,
        category: String,
        description: String,
        costMinor: Long,
        currencyCode: String,
        actorUserId: String,
        idempotencyKey: String? = null
    ): RentalMaintenanceLogEntity {
        require(costMinor > 0L) { "مبلغ الصيانة أو المصروف يجب أن يكون أكبر من الصفر" }
        val dao = db.rentalAndMonetizationDao()
        val asset = dao.getRentalAssetById(assetId)
            ?: throw LedgerConstraintException("404_ASSET", "الأصل غير موجود")
        provisioningRepository.ensureRentalAccountsExist(companyId)

        val acc5250 = resolveAccountId(companyId, PostingMapKeys.RENTAL_MAINTENANCE_EXPENSE, "5250")
        val logId = "rmnt-${UUID.randomUUID().toString().take(8)}"
        val today = LocalDate.now().toString()
        val cleanDesc = description.trim().ifBlank { "صيانة وتشغيل ${asset.nameAr}" }
        val requestHash = OperationRequestHashGuard.hashRentalMaintenance(
            companyId = companyId,
            assetId = assetId,
            category = category,
            description = cleanDesc,
            costMinor = costMinor,
            currencyCode = currencyCode,
            expenseDate = today,
            treasuryLedgerAccountId = treasuryLedgerAccountId
        )
        val effectiveKey = idempotencyKey?.trim()?.takeIf { it.isNotBlank() }
            ?: "rmnt-${requestHash.take(16)}"

        val posted = ledgerRepository.postJournalEntry(
            PostJournalEntryCommand(
                companyId = companyId,
                fiscalPeriodId = fiscalPeriodId,
                entryDate = today,
                description = "مصروف صيانة أصل (${asset.nameAr}): $cleanDesc",
                idempotencyKey = effectiveKey,
                actorUserId = actorUserId,
                lines = listOf(
                    PostingDraftLine(acc5250, currencyCode, costMinor, "1.000000", cleanDesc),
                    PostingDraftLine(treasuryLedgerAccountId, currencyCode, -costMinor, "1.000000", "دفع صيانة أصل مؤجّر")
                )
            )
        )

        val nowIso = Instant.now().toString()
        val log = RentalMaintenanceLogEntity(
            id = logId,
            companyId = companyId,
            branchId = branchId,
            assetId = assetId,
            category = category,
            description = cleanDesc,
            costMinor = costMinor,
            currencyCode = currencyCode,
            expenseDate = today,
            journalEntryId = posted.entry.id,
            createdAt = nowIso
        )
        dao.insertMaintenanceLog(log)
        db.ledgerDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = companyId,
                actorUserId = actorUserId,
                action = "record_rental_maintenance",
                entityTable = "rental_maintenance_logs",
                entityId = log.id,
                summary = "${asset.uniqueIdentifier} | $costMinor $currencyCode | hash=${requestHash.take(16)}",
                createdAt = nowIso
            )
        )
        return log
    }
}
