package com.example.data.repository

import com.example.data.cloud.CloudSyncRepository
import com.example.data.local.MizanDatabase
import com.example.data.local.entity.SyncOutboxEntity
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.util.UUID

enum class SyncBadgeStatus {
    LOCAL_ONLY,
    DEMO_ISOLATED,
    SYNCED,
    PENDING,
    SYNCING,
    ERROR
}

data class SyncBadgeSummary(
    val status: SyncBadgeStatus,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val lastSyncedAtIso: String? = null,
    val lastMessage: String? = null
)

/**
 * Pure JVM-testable state machine determining the live TopAppBar sync badge status.
 */
object SyncBadgeStateMachine {
    fun resolve(
        isDemo: Boolean,
        isCloudSignedIn: Boolean,
        hasCloudWorkspace: Boolean,
        isSyncing: Boolean,
        pendingCount: Int,
        failedCount: Int,
        lastSyncedAtIso: String? = null,
        lastMessage: String? = null
    ): SyncBadgeSummary {
        val status = when {
            isDemo -> SyncBadgeStatus.DEMO_ISOLATED
            !isCloudSignedIn && !hasCloudWorkspace -> SyncBadgeStatus.LOCAL_ONLY
            isSyncing -> SyncBadgeStatus.SYNCING
            failedCount > 0 -> SyncBadgeStatus.ERROR
            pendingCount > 0 -> SyncBadgeStatus.PENDING
            else -> SyncBadgeStatus.SYNCED
        }
        return SyncBadgeSummary(
            status = status,
            pendingCount = pendingCount.coerceAtLeast(0),
            failedCount = failedCount.coerceAtLeast(0),
            lastSyncedAtIso = lastSyncedAtIso,
            lastMessage = lastMessage
        )
    }
}

/**
 * Offline-first Sync Outbox repository (Room v8).
 * Tracks local mutations awaiting Firestore upload (Spark $0 plan), reconciles unsynced local documents
 * automatically without touching MizanErpViewModel, and flushes them idempotently through CloudSyncRepository.
 */
class SyncOutboxRepository(
    private val db: MizanDatabase,
    private val cloudSyncProvider: () -> CloudSyncRepository
) {
    private val outboxDao = db.syncOutboxV8Dao()
    private val ledgerDao = db.ledgerDao()
    private val commercialDao = db.commercialDao()
    private val growthDao = db.growthDao()

    fun observeOutbox(companyId: String): Flow<List<SyncOutboxEntity>> =
        outboxDao.observeOutbox(companyId)

    fun observePendingCount(companyId: String): Flow<Int> =
        outboxDao.observePendingCount(companyId)

    fun observeFailedCount(companyId: String): Flow<Int> =
        outboxDao.observeFailedCount(companyId)

    suspend fun enqueueMutation(
        companyId: String,
        entityType: String,
        entityId: String,
        displayRef: String,
        idempotencyKey: String,
        requestHash: String = ""
    ) {
        val now = Instant.now().toString()
        outboxDao.insertIgnore(
            SyncOutboxEntity(
                id = "out-${UUID.randomUUID().toString().take(12)}",
                companyId = companyId,
                entityType = entityType,
                entityId = entityId,
                displayRef = displayRef,
                idempotencyKey = idempotencyKey.ifBlank { "$entityType:$entityId" },
                requestHash = requestHash,
                status = "pending",
                retryCount = 0,
                lastError = "",
                createdAt = now,
                updatedAt = now
            )
        )
    }

    /**
     * Scans local immutable journal entries, invoices, vouchers, and branches for the active company
     * and ensures any newly created local records not yet tracked in `sync_outbox` are queued as `pending`.
     * Skips demo companies (strictly isolated sandbox).
     */
    suspend fun reconcileLocalOutbox(companyId: String): Int {
        val company = ledgerDao.getCompanyById(companyId) ?: return 0
        if (company.isDemo) return 0

        val now = Instant.now().toString()
        val toInsert = mutableListOf<SyncOutboxEntity>()

        val trackedEntries = outboxDao.getTrackedEntityIds(companyId, "journal_entry").toHashSet()
        ledgerDao.getJournalEntries(companyId).forEach { e ->
            if (e.id !in trackedEntries) {
                toInsert += SyncOutboxEntity(
                    id = "out-je-${e.id.take(12)}-${UUID.randomUUID().toString().take(4)}",
                    companyId = companyId,
                    entityType = "journal_entry",
                    entityId = e.id,
                    displayRef = "#${e.entryNumber} ${e.description.take(28)}",
                    idempotencyKey = e.idempotencyKey,
                    requestHash = e.requestHash,
                    status = "pending",
                    createdAt = e.createdAt,
                    updatedAt = now
                )
            }
        }

        val trackedInvoices = outboxDao.getTrackedEntityIds(companyId, "invoice").toHashSet()
        commercialDao.getInvoices(companyId).forEach { inv ->
            if (inv.status != "draft" && inv.id !in trackedInvoices) {
                toInsert += SyncOutboxEntity(
                    id = "out-inv-${inv.id.take(12)}-${UUID.randomUUID().toString().take(4)}",
                    companyId = companyId,
                    entityType = "invoice",
                    entityId = inv.id,
                    displayRef = inv.invoiceNumber,
                    idempotencyKey = inv.idempotencyKey,
                    requestHash = inv.requestHash,
                    status = "pending",
                    createdAt = inv.createdAt,
                    updatedAt = now
                )
            }
        }

        val trackedVouchers = outboxDao.getTrackedEntityIds(companyId, "voucher").toHashSet()
        commercialDao.getVouchers(companyId).forEach { v ->
            if (v.id !in trackedVouchers) {
                toInsert += SyncOutboxEntity(
                    id = "out-vch-${v.id.take(12)}-${UUID.randomUUID().toString().take(4)}",
                    companyId = companyId,
                    entityType = "voucher",
                    entityId = v.id,
                    displayRef = v.voucherNumber,
                    idempotencyKey = v.idempotencyKey,
                    requestHash = v.requestHash,
                    status = "pending",
                    createdAt = v.createdAt,
                    updatedAt = now
                )
            }
        }

        val trackedBranches = outboxDao.getTrackedEntityIds(companyId, "branch").toHashSet()
        growthDao.getBranches(companyId).forEach { b ->
            if (b.id !in trackedBranches) {
                toInsert += SyncOutboxEntity(
                    id = "out-br-${b.id.take(12)}-${UUID.randomUUID().toString().take(4)}",
                    companyId = companyId,
                    entityType = "branch",
                    entityId = b.id,
                    displayRef = "${b.code} — ${b.nameAr}",
                    idempotencyKey = "br:${b.id}",
                    requestHash = "",
                    status = "pending",
                    createdAt = b.createdAt,
                    updatedAt = now
                )
            }
        }

        if (toInsert.isNotEmpty()) {
            outboxDao.insertAllIgnore(toInsert)
        }
        return toInsert.size
    }

    suspend fun flushNow(companyId: String): Result<String> {
        val company = ledgerDao.getCompanyById(companyId)
            ?: return Result.failure(IllegalStateException("لم يتم العثور على المنشأة النشطة"))
        if (company.isDemo) {
            return Result.failure(IllegalStateException("المنشأة التجريبية معزولة ولا تُرفع للسحابة"))
        }

        reconcileLocalOutbox(companyId)
        val now = Instant.now().toString()
        outboxDao.resetFailedToPending(companyId, now)

        return cloudSyncProvider().syncLocalCompanyToCloud(company).fold(
            onSuccess = { summary ->
                val doneAt = Instant.now().toString()
                outboxDao.markAllActionableSynced(companyId, doneAt)
                Result.success(
                    "تمت المزامنة السحابية: ${summary.uploadedEntriesCount} قيد، " +
                        "${summary.uploadedInvoicesCount} فاتورة، ${summary.uploadedVouchersCount} سند، ${summary.uploadedBranchesCount} فرع"
                )
            },
            onFailure = { ex ->
                val failAt = Instant.now().toString()
                val errMsg = ex.localizedMessage ?: "تعذّرت المزامنة — العمليات محفوظة محلياً"
                outboxDao.markPendingFailed(companyId, errMsg.take(200), failAt)
                Result.failure(ex)
            }
        )
    }

    suspend fun retryFailed(companyId: String): Result<String> = flushNow(companyId)

    suspend fun clearSyncedHistory(companyId: String) {
        outboxDao.purgeSynced(companyId)
    }
}
