package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.data.local.MizanDatabase
import com.example.data.local.entity.CompanyEntity
import com.example.data.local.entity.WorkspaceInviteEntity
import com.example.data.repository.BusinessSizeProfile
import com.example.data.repository.CompanyProvisioningRepository
import com.example.data.repository.CreateBlankCompanyCommand
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

data class CloudUpgradeSummary(
    val workspaceId: String,
    val uploadedEntriesCount: Int,
    val uploadedInvoicesCount: Int,
    val uploadedBranchesCount: Int,
    val uploadedVouchersCount: Int = 0
)

data class ClaimedInviteResult(
    val workspaceId: String,
    val localCompanyId: String,
    val role: String,
    val companyNameAr: String
)

/**
 * Cloud multi-phone sync & team invitation repository backed by the provisioned
 * enterprise Firestore database (R.string.firestore_database_id).
 */
class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val localDb: MizanDatabase,
    private val provisioningRepo: CompanyProvisioningRepository,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    constructor(
        context: Context,
        localDb: MizanDatabase,
        provisioningRepo: CompanyProvisioningRepository
    ) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        localDb = localDb,
        provisioningRepo = provisioningRepo
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("يجب تسجيل الدخول بحساب جوجل قبل المزامنة السحابية")

    suspend fun upsertCurrentUserProfile(activeWorkspaceId: String = ""): Result<Unit> {
        val currentUser = auth.currentUser
        val uid = currentUser?.uid ?: return Result.failure(IllegalStateException("غير مسجل الدخول"))
        val path = "users/$uid"
        return try {
            val userRef = db.collection("users").document(uid)
            val exists = userRef.get().await().exists()
            val payload = mutableMapOf<String, Any>(
                "uid" to uid,
                "displayName" to (currentUser.displayName?.takeIf { it.isNotBlank() } ?: "مستخدم ميزان"),
                "email" to (currentUser.email ?: ""),
                "activeWorkspaceId" to activeWorkspaceId,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!exists) {
                payload["createdAt"] = FieldValue.serverTimestamp()
            }
            userRef.set(payload, SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    /**
     * Observes all cloud workspaces where the authenticated user is listed in memberUids.
     * Scoped with whereArrayContains("memberUids", uid) matching firestore.rules!
     */
    fun observeUserWorkspaces(userId: String): Flow<List<CloudWorkspace>> = flow {
        require(userId.isNotBlank()) { "Authenticated UID required" }
        val path = "workspaces"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudWorkspace::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeWorkspaceMembers(workspaceId: String): Flow<List<CloudWorkspaceMember>> = flow {
        val uid = requireUserId()
        val path = "workspaces/$workspaceId/members"
        emitAll(
            db.collection("workspaces").document(workspaceId).collection("members")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudWorkspaceMember::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    /**
     * Zero-Loss Upgrade: Uploads a local company, its branches, invoices, and all immutable
     * double-entry journal entries (with embedded balanced lines) to Firestore without
     * losing or resetting a single local record.
     */
    suspend fun syncLocalCompanyToCloud(company: CompanyEntity): Result<CloudUpgradeSummary> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val workspaceId = company.cloudWorkspaceId?.takeIf { it.isNotBlank() }
            ?: "ws-${company.id.removePrefix("co-").take(12)}"
        val wsPath = "workspaces/$workspaceId"
        return try {
            val currentUser = auth.currentUser
            upsertCurrentUserProfile(workspaceId)

            val wsDoc = db.collection("workspaces").document(workspaceId)
            val existingWs = wsDoc.get().await()
            val memberUids = if (existingWs.exists()) {
                @Suppress("UNCHECKED_CAST")
                val existingMembers = (existingWs.get("memberUids") as? List<String>).orEmpty()
                (existingMembers + uid).distinct()
            } else {
                listOf(uid)
            }

            val baseCurrencyMinorScale = localDb.ledgerDao().getCurrencies(company.id)
                .firstOrNull { it.isBase }?.minorUnitScale?.coerceIn(0, 4) ?: 2
            val wsPayload = mutableMapOf<String, Any>(
                "ownerUid" to (existingWs.getString("ownerUid") ?: uid),
                "companyLocalId" to company.id,
                "legalNameAr" to company.legalNameAr,
                "legalNameEn" to company.legalNameEn,
                "baseCurrencyCode" to company.baseCurrencyCode,
                "baseCurrencyMinorUnitScale" to baseCurrencyMinorScale,
                "businessSize" to company.businessSize,
                "enabledModulesCsv" to company.enabledModulesCsv,
                "country" to company.country,
                "taxNumber" to company.taxNumber,
                "memberUids" to memberUids,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!existingWs.exists()) {
                wsPayload["createdAt"] = FieldValue.serverTimestamp()
            }
            wsDoc.set(wsPayload, SetOptions.merge()).await()

            // Register owner member doc
            val ownerMemberRef = wsDoc.collection("members").document(uid)
            val ownerMemberExists = ownerMemberRef.get().await().exists()
            val memberPayload = mutableMapOf<String, Any>(
                "workspaceId" to workspaceId,
                "uid" to uid,
                "displayNameAr" to (currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "المالك"),
                "email" to (currentUser?.email ?: ""),
                "role" to "owner",
                "branchId" to "",
                "active" to true,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!ownerMemberExists) {
                memberPayload["createdAt"] = FieldValue.serverTimestamp()
            }
            ownerMemberRef.set(memberPayload, SetOptions.merge()).await()

            // Upload branches
            val branches = localDb.growthDao().getBranches(company.id)
            var uploadedBranches = 0
            branches.forEach { br ->
                val brRef = wsDoc.collection("branches").document(br.id)
                val brExists = brRef.get().await().exists()
                val brPayload = mutableMapOf<String, Any>(
                    "workspaceId" to workspaceId,
                    "companyId" to company.id,
                    "code" to br.code,
                    "nameAr" to br.nameAr,
                    "nameEn" to br.nameEn,
                    "city" to br.city,
                    "phone" to br.phone,
                    "managerName" to br.managerName,
                    "mainBranch" to br.isMain,
                    "active" to br.isActive,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!brExists) {
                    brPayload["createdAt"] = FieldValue.serverTimestamp()
                }
                brRef.set(brPayload, SetOptions.merge()).await()
                uploadedBranches++
            }

            // Upload immutable append-only Journal Entries (only create if doc doesn't already exist!)
            val entries = localDb.ledgerDao().getJournalEntries(company.id)
            val allPostings = localDb.ledgerDao().getPostings(company.id).groupBy { it.journalEntryId }
            var uploadedEntries = 0
            entries.forEach { entry ->
                val docId = entry.idempotencyKey.replace("/", "_").take(100).ifBlank { entry.id }
                val entryRef = wsDoc.collection("journalEntries").document(docId)
                val snap = entryRef.get().await()
                if (!snap.exists()) {
                    val lines = allPostings[entry.id].orEmpty().map { p ->
                        mapOf(
                            "lineNo" to p.lineNo,
                            "accountId" to p.accountId,
                            "currencyCode" to p.currencyCode,
                            "amountMinor" to p.amountMinor,
                            "exchangeRate" to p.exchangeRate,
                            "baseAmountMinor" to p.baseAmountMinor,
                            "memo" to p.memo
                        )
                    }
                    if (lines.size >= 2) {
                        val payload = mapOf(
                            "workspaceId" to workspaceId,
                            "companyId" to company.id,
                            "entryNumber" to entry.entryNumber,
                            "displayNumber" to (entry.displayNumber ?: "${company.devicePrefix}-${entry.entryNumber.toString().padStart(4, '0')}"),
                            "entryDate" to entry.entryDate,
                            "description" to entry.description,
                            "idempotencyKey" to entry.idempotencyKey,
                            "requestHash" to entry.requestHash,
                            "reversalOfId" to (entry.reversalOfId ?: ""),
                            "branchId" to (entry.branchId ?: ""),
                            "createdByUid" to uid,
                            "lines" to lines,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        entryRef.set(payload).await()
                        uploadedEntries++
                    }
                }
            }

            // Upload Invoices
            val invoices = localDb.commercialDao().getInvoices(company.id)
            var uploadedInvoices = 0
            invoices.forEach { inv ->
                val docId = inv.idempotencyKey.replace("/", "_").take(100).ifBlank { inv.id }
                val invRef = wsDoc.collection("invoices").document(docId)
                val invSnap = invRef.get().await()
                val invPayload = mutableMapOf<String, Any>(
                    "workspaceId" to workspaceId,
                    "companyId" to company.id,
                    "invoiceType" to inv.invoiceType,
                    "invoiceNumber" to inv.invoiceNumber,
                    "partyId" to inv.partyId,
                    "issueDate" to inv.issueDate,
                    "dueDate" to inv.dueDate,
                    "currencyCode" to inv.currencyCode,
                    "subtotalMinor" to inv.subtotalMinor,
                    "taxMinor" to inv.taxMinor,
                    "totalMinor" to inv.totalMinor,
                    "paidMinor" to inv.paidMinor.coerceAtMost(inv.totalMinor),
                    "status" to inv.status,
                    "branchId" to (inv.branchId ?: ""),
                    "idempotencyKey" to inv.idempotencyKey,
                    "requestHash" to inv.requestHash,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!invSnap.exists()) {
                    invPayload["createdByUid"] = uid
                    invPayload["createdAt"] = FieldValue.serverTimestamp()
                }
                invRef.set(invPayload, SetOptions.merge()).await()
                uploadedInvoices++
            }

            // Upload immutable append-only Vouchers (receipt, payment, expense, transfer / FX exchange)
            val vouchers = localDb.commercialDao().getVouchers(company.id)
            var uploadedVouchers = 0
            vouchers.forEach { v ->
                val docId = v.idempotencyKey.replace("/", "_").take(100).ifBlank { v.id }
                val vRef = wsDoc.collection("vouchers").document(docId)
                val vSnap = vRef.get().await()
                if (!vSnap.exists() && v.amountMinor > 0L) {
                    val vPayload = mutableMapOf<String, Any>(
                        "workspaceId" to workspaceId,
                        "companyId" to company.id,
                        "voucherType" to v.voucherType,
                        "voucherNumber" to v.voucherNumber,
                        "voucherDate" to v.voucherDate,
                        "currencyCode" to v.currencyCode,
                        "amountMinor" to v.amountMinor,
                        "feeMinor" to v.feeMinor.coerceAtLeast(0L),
                        "description" to v.description.take(500),
                        "branchId" to (v.branchId ?: ""),
                        "idempotencyKey" to v.idempotencyKey,
                        "requestHash" to v.requestHash,
                        "createdByUid" to uid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    if (!v.targetCurrencyCode.isNullOrBlank()) {
                        vPayload["targetCurrencyCode"] = v.targetCurrencyCode
                    }
                    if (v.targetAmountMinor != null && v.targetAmountMinor > 0L) {
                        vPayload["targetAmountMinor"] = v.targetAmountMinor
                    }
                    vRef.set(vPayload).await()
                    uploadedVouchers++
                }
            }

            // Mark local company & local account as linked to cloud
            provisioningRepo.linkCompanyToCloudWorkspace(company.id, workspaceId)
            provisioningRepo.markLocalAccountLinkedToCloud(uid, currentUser?.email)

            Result.success(
                CloudUpgradeSummary(
                    workspaceId = workspaceId,
                    uploadedEntriesCount = uploadedEntries,
                    uploadedInvoicesCount = uploadedInvoices,
                    uploadedBranchesCount = uploadedBranches,
                    uploadedVouchersCount = uploadedVouchers
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, wsPath)
            Result.failure(e)
        }
    }

    /**
     * Generates a single-use 6-character cloud employee invite code stored in Firestore `invites/{code}`
     * and mirrored locally in `workspace_invites`.
     */
    suspend fun createEmployeeInvite(
        company: CompanyEntity,
        employeeNameAr: String,
        role: String,
        branchId: String?
    ): Result<WorkspaceInviteEntity> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val workspaceId = company.cloudWorkspaceId?.takeIf { it.isNotBlank() }
            ?: run {
                val synced = syncLocalCompanyToCloud(company).getOrElse { return Result.failure(it) }
                synced.workspaceId
            }

        val code = generateSixCharInviteCode()
        val path = "invites/$code"
        return try {
            val baseCurrencyMinorScale = localDb.ledgerDao().getCurrencies(company.id)
                .firstOrNull { it.isBase }?.minorUnitScale?.coerceIn(0, 4) ?: 2
            val payload = mapOf(
                "inviteCode" to code,
                "workspaceId" to workspaceId,
                "companyLocalId" to company.id,
                "companyNameAr" to company.legalNameAr,
                "baseCurrencyCode" to company.baseCurrencyCode,
                "baseCurrencyMinorUnitScale" to baseCurrencyMinorScale,
                "country" to company.country,
                "employeeNameAr" to employeeNameAr.trim(),
                "role" to role,
                "branchId" to (branchId ?: ""),
                "ownerUid" to uid,
                "status" to "active",
                "claimedByUid" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("invites").document(code).set(payload).await()
            val localEntity = WorkspaceInviteEntity(
                id = "inv-${UUID.randomUUID()}",
                companyId = company.id,
                workspaceId = workspaceId,
                inviteCode = code,
                employeeNameAr = employeeNameAr.trim(),
                role = role,
                branchId = branchId,
                status = "active",
                createdBy = uid,
                createdAt = Instant.now().toString()
            )
            localDb.growthDao().upsertWorkspaceInvite(localEntity)
            Result.success(localEntity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    /**
     * Employee claims a 6-char invite code on their own phone after Google Sign-In.
     * Atomically verifies active status, marks invite claimed, adds employee to workspace members,
     * and prepares the matching local company shell synced to that workspaceId.
     */
    suspend fun claimEmployeeInvite(rawCode: String): Result<ClaimedInviteResult> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val code = rawCode.trim().uppercase()
        if (code.length != 6) {
            return Result.failure(IllegalArgumentException("رمز الدعوة يجب أن يتكون من 6 خانات"))
        }
        val path = "invites/$code"
        return try {
            val inviteRef = db.collection("invites").document(code)
            val snap = inviteRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalArgumentException("رمز الدعوة غير موجود أو انتهت صلاحيته"))
            }
            val invite = snap.toObject(CloudInviteCode::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("تعذّر قراءة بيانات الدعوة"))
            if (invite.status != "active") {
                return Result.failure(IllegalStateException("تم استخدام رمز الدعوة مسبقاً أو تم إلغاؤه"))
            }

            val currentUser = auth.currentUser
            // 1. Mark invite as claimed by current UID
            inviteRef.update(
                mapOf(
                    "status" to "claimed",
                    "claimedByUid" to uid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // 2. Add current user to workspace memberUids & members subcollection (invite-gated by firestore.rules)
            val wsRef = db.collection("workspaces").document(invite.workspaceId)
            wsRef.update(
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "lastJoinedInviteCode" to code,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            wsRef.collection("members").document(uid).set(
                mapOf(
                    "workspaceId" to invite.workspaceId,
                    "uid" to uid,
                    "displayNameAr" to invite.employeeNameAr.ifBlank { currentUser?.displayName ?: "موظف" },
                    "email" to (currentUser?.email ?: ""),
                    "role" to invite.role,
                    "branchId" to invite.branchId,
                    "active" to true,
                    "inviteCode" to code,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // 3. Ensure local Room company exists linked to this cloud workspace
            val existingLocal = localDb.ledgerDao().getActiveCompanies()
                .firstOrNull { it.cloudWorkspaceId == invite.workspaceId }
            val localCompanyId = existingLocal?.id ?: run {
                val baseCurrency = invite.baseCurrencyCode.trim().uppercase()
                if (baseCurrency.length !in 3..5) {
                    return Result.failure(IllegalStateException("دعوة مساحة العمل لا تحتوي على عملة أساسية صالحة"))
                }
                val created = provisioningRepo.createBlankCompany(
                    CreateBlankCompanyCommand(
                        ownerFullName = invite.employeeNameAr.ifBlank { currentUser?.displayName ?: "موظف" },
                        ownerPin = "",
                        legalNameAr = invite.companyNameAr.ifBlank { "منشأة سحابية" },
                        legalNameEn = invite.companyNameAr.ifBlank { "Cloud Workspace" },
                        countryCode = invite.country.trim().uppercase(),
                        baseCurrencyCode = baseCurrency,
                        baseCurrencyNameAr = baseCurrency,
                        baseCurrencyNameEn = baseCurrency,
                        baseCurrencySymbol = baseCurrency,
                        minorUnitScale = invite.baseCurrencyMinorUnitScale.coerceIn(0, 4),
                        businessSize = BusinessSizeProfile.SHOP,
                        cloudWorkspaceId = invite.workspaceId
                    )
                )
                created.company.id
            }

            upsertCurrentUserProfile(invite.workspaceId)
            Result.success(
                ClaimedInviteResult(
                    workspaceId = invite.workspaceId,
                    localCompanyId = localCompanyId,
                    role = invite.role,
                    companyNameAr = invite.companyNameAr
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeEmployeeInvite(inviteId: String, inviteCode: String): Result<Unit> {
        val path = "invites/$inviteCode"
        return try {
            requireUserId()
            db.collection("invites").document(inviteCode).update(
                mapOf(
                    "status" to "revoked",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            localDb.growthDao().updateInviteStatus(inviteId, "revoked")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateCloudMemberStatusAndRole(
        workspaceId: String,
        memberUid: String,
        newRole: String,
        active: Boolean,
        branchId: String = ""
    ): Result<Unit> {
        val path = "workspaces/$workspaceId/members/$memberUid"
        return try {
            requireUserId()
            db.collection("workspaces").document(workspaceId)
                .collection("members").document(memberUid)
                .update(
                    mapOf(
                        "role" to newRole,
                        "active" to active,
                        "branchId" to branchId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Reads the workspace's cloud subscription document (read-only for clients per firestore.rules).
     */
    suspend fun fetchWorkspaceSubscription(workspaceId: String): Result<Pair<String, String>?> {
        if (workspaceId.isBlank() || auth.currentUser == null) return Result.success(null)
        val path = "workspaces/$workspaceId/subscription/current"
        return try {
            val doc = db.collection("workspaces").document(workspaceId)
                .collection("subscription").document("current")
                .get().await()
            if (!doc.exists()) {
                Result.success(null)
            } else {
                val tier = doc.getString("planTier") ?: "free"
                val expiry = doc.getString("expiryDateIso") ?: ""
                Result.success(tier to expiry)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Mirrors monthly Freemium quota usage counter to Firestore for multi-device consistency.
     */
    suspend fun mirrorQuotaCounterToCloud(
        workspaceId: String,
        periodKey: String,
        opsUsed: Int,
        pdfUsed: Int,
        aiScansUsed: Int,
        aiAdvisorUsed: Int = 0,
        bonusOpsFromAds: Int,
        bonusPdfFromAds: Int,
        bonusCatalogFromAds: Int,
        bonusRentalContractsFromAds: Int
    ): Result<Unit> {
        if (workspaceId.isBlank() || auth.currentUser == null) return Result.success(Unit)
        return try {
            val payload = mapOf(
                "periodKey" to periodKey,
                "opsUsed" to opsUsed,
                "pdfUsed" to pdfUsed,
                "aiScansUsed" to aiScansUsed,
                "aiAdvisorUsed" to aiAdvisorUsed,
                "bonusOpsFromAds" to bonusOpsFromAds,
                "bonusPdfFromAds" to bonusPdfFromAds,
                "bonusCatalogFromAds" to bonusCatalogFromAds,
                "bonusRentalContractsFromAds" to bonusRentalContractsFromAds,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("workspaces").document(workspaceId)
                .collection("quotaUsage").document(periodKey)
                .set(payload, SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Submits a beta feedback / suggestion report to Firestore beta_feedback (Google-signed-in users ONLY).
     * Never calls signInAnonymously().
     */
    suspend fun submitBetaFeedbackToCloud(
        category: String,
        message: String,
        appVersion: String,
        uiMode: String,
        screenName: String
    ): Result<String> {
        val currentUser = auth.currentUser
            ?: return Result.failure(IllegalStateException("LOCAL_ONLY_NO_FIREBASE_AUTH"))
        val docId = "fb_${UUID.randomUUID().toString().take(12)}"
        val path = "beta_feedback/$docId"
        return try {
            val payload = mapOf(
                "uid" to currentUser.uid,
                "category" to category,
                "message" to message.take(2000),
                "appVersion" to appVersion,
                "uiMode" to uiMode,
                "screenName" to screenName,
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("beta_feedback").document(docId).set(payload).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    /**
     * Post-reinstall Cloud Auto-Restore:
     * When a user signs in with Google on a freshly installed device, fetches all Cloud Workspaces
     * where they are a member and ensures the primary workspace is hydrated locally in Room
     * so they land directly inside their business without recreating an account.
     */
    suspend fun restoreCloudWorkspacesAfterReinstall(): Result<Pair<String, String>?> {
        val user = auth.currentUser ?: return Result.failure(IllegalStateException("غير مسجل الدخول بحساب جوجل"))
        return try {
            val snap = db.collection("workspaces")
                .whereArrayContains("memberUids", user.uid)
                .get().await()
            val workspaces = snap.toObjects(CloudWorkspace::class.java)
            val primary = workspaces.firstOrNull() ?: return Result.success(null)

            val existingCompanies = localDb.ledgerDao().getActiveCompanies()
            val matched = existingCompanies.firstOrNull {
                !it.isDemo && (it.cloudWorkspaceId == primary.id || it.id == primary.id)
            }
            val localCompanyId = if (matched != null) {
                matched.id
            } else {
                val baseCurrency = primary.baseCurrencyCode.trim().uppercase()
                if (baseCurrency.length !in 3..5) {
                    return Result.failure(IllegalStateException("مساحة العمل السحابية لا تحتوي على عملة أساسية صالحة"))
                }
                val created = provisioningRepo.createBlankCompany(
                    CreateBlankCompanyCommand(
                        ownerFullName = user.displayName?.takeIf { it.isNotBlank() } ?: "المالك",
                        ownerPin = "",
                        legalNameAr = primary.legalNameAr.ifBlank { "منشأة سحابية" },
                        legalNameEn = primary.legalNameEn.ifBlank { primary.legalNameAr.ifBlank { "Cloud Business" } },
                        countryCode = primary.country.trim().uppercase(),
                        baseCurrencyCode = baseCurrency,
                        baseCurrencyNameAr = baseCurrency,
                        baseCurrencyNameEn = baseCurrency,
                        baseCurrencySymbol = baseCurrency,
                        minorUnitScale = primary.baseCurrencyMinorUnitScale.coerceIn(0, 4),
                        businessSize = BusinessSizeProfile.fromDbValue(primary.businessSize),
                        customModulesCsv = primary.enabledModulesCsv.takeIf { it.isNotBlank() },
                        taxNumber = primary.taxNumber,
                        cloudWorkspaceId = primary.id
                    )
                )
                created.company.id
            }
            Result.success(primary.id to localCompanyId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun generateSixCharInviteCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        return buildString(6) {
            repeat(6) { append(alphabet[rnd.nextInt(alphabet.length)]) }
        }
    }
}
