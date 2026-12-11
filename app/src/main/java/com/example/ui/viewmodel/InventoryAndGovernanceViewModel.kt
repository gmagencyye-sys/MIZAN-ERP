package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ItemBarcodeEntity
import com.example.data.local.entity.ItemPriceTierEntity
import com.example.data.local.entity.LocalUserEntity
import com.example.data.local.entity.StockCountLineEntity
import com.example.data.local.entity.StockCountSessionEntity
import com.example.data.repository.InventoryAndGovernanceRepository
import com.example.data.repository.PartyStatementRepository
import com.example.domain.inventory.WarehouseDraft
import com.example.domain.model.AccountType
import com.example.domain.model.PartyStatementReport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InventoryGovernanceUiState(
    val isBusy: Boolean = false,
    val activePartyStatement: PartyStatementReport? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryAndGovernanceViewModel(
    private val inventoryRepo: InventoryAndGovernanceRepository,
    private val partyStatementRepo: PartyStatementRepository
) : ViewModel() {

    private val companyIdFlow = MutableStateFlow("")

    val itemBarcodes: StateFlow<List<ItemBarcodeEntity>> = companyIdFlow
        .flatMapLatest { cid -> if (cid.isBlank()) flowOf(emptyList()) else inventoryRepo.observeItemBarcodes(cid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val itemPriceTiers: StateFlow<List<ItemPriceTierEntity>> = companyIdFlow
        .flatMapLatest { cid -> if (cid.isBlank()) flowOf(emptyList()) else inventoryRepo.observeItemPriceTiers(cid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stockCountSessions: StateFlow<List<StockCountSessionEntity>> = companyIdFlow
        .flatMapLatest { cid -> if (cid.isBlank()) flowOf(emptyList()) else inventoryRepo.observeStockCountSessions(cid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stockCountLines: StateFlow<List<StockCountLineEntity>> = companyIdFlow
        .flatMapLatest { cid -> if (cid.isBlank()) flowOf(emptyList()) else inventoryRepo.observeStockCountLines(cid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(InventoryGovernanceUiState())
    val uiState: StateFlow<InventoryGovernanceUiState> = _uiState.asStateFlow()

    fun bindCompany(companyId: String) {
        if (companyIdFlow.value != companyId) {
            companyIdFlow.value = companyId
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    // --- Multi-Barcodes ---

    fun addBarcode(
        companyId: String,
        itemId: String,
        barcode: String,
        packFactorScaled: Long,
        uomLabelAr: String,
        actorUserId: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.addItemBarcode(
                    companyId = companyId,
                    itemId = itemId,
                    barcode = barcode,
                    packFactorScaled = packFactorScaled,
                    uomLabelAr = uomLabelAr,
                    actorUserId = actorUserId
                )
            }.onSuccess {
                _uiState.update { it.copy(isBusy = false, statusMessage = "تم حفظ الباركود الإضافي بنجاح") }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun deleteBarcode(companyId: String, barcodeId: String, actorUserId: String) {
        viewModelScope.launch {
            runCatching { inventoryRepo.deleteItemBarcode(companyId, barcodeId, actorUserId) }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    // --- Price Tiers ---

    fun savePriceTier(
        companyId: String,
        itemId: String,
        tierCode: String,
        tierNameAr: String,
        currencyCode: String,
        unitPriceMinor: Long,
        minQtyScaled: Long,
        actorUserId: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.saveItemPriceTier(
                    companyId = companyId,
                    itemId = itemId,
                    tierCode = tierCode,
                    tierNameAr = tierNameAr,
                    currencyCode = currencyCode,
                    unitPriceMinor = unitPriceMinor,
                    minQtyScaled = minQtyScaled,
                    actorUserId = actorUserId
                )
            }.onSuccess {
                _uiState.update { it.copy(isBusy = false, statusMessage = "تم حفظ شريحة السعر بنجاح") }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun deletePriceTier(companyId: String, tierId: String, actorUserId: String) {
        viewModelScope.launch {
            runCatching { inventoryRepo.deleteItemPriceTier(companyId, tierId, actorUserId) }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    // --- Physical Stock Counts ---

    fun createStockCountSession(
        companyId: String,
        warehouseId: String,
        fiscalPeriodId: String,
        countDate: String,
        notes: String,
        actorUserId: String,
        branchId: String?,
        onCreated: (StockCountSessionEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.createStockCountSession(
                    companyId = companyId,
                    warehouseId = warehouseId,
                    fiscalPeriodId = fiscalPeriodId,
                    countDate = countDate,
                    notes = notes,
                    actorUserId = actorUserId,
                    branchId = branchId
                )
            }.onSuccess { session ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "تم فتح جلسة الجرد ${session.sessionNumber}") }
                onCreated(session)
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun updateStockCountLine(
        companyId: String,
        sessionId: String,
        lineId: String,
        countedQtyScaled: Long,
        note: String = ""
    ) {
        viewModelScope.launch {
            runCatching {
                inventoryRepo.updateStockCountLine(companyId, sessionId, lineId, countedQtyScaled, note)
            }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    fun submitStockCount(
        companyId: String,
        sessionId: String,
        actorUserId: String,
        requireApproval: Boolean,
        onDone: (StockCountSessionEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.submitStockCountForApproval(companyId, sessionId, actorUserId, requireApproval)
            }.onSuccess { updated ->
                val msg = if (updated.status == "pending_approval") {
                    "تم رفع جلسة الجرد ${updated.sessionNumber} لاعتماد Maker-Checker"
                } else {
                    "تم ترحيل تسوية الجرد ${updated.sessionNumber} محاسبياً ومخزنياً"
                }
                _uiState.update { it.copy(isBusy = false, statusMessage = msg) }
                onDone(updated)
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    // --- Chart of Accounts Governance ---

    fun createLedgerAccount(
        companyId: String,
        code: String,
        nameAr: String,
        nameEn: String,
        accountType: AccountType,
        parentAccountId: String?,
        isFxPosition: Boolean,
        actorUserId: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.createLedgerAccount(
                    companyId = companyId,
                    code = code,
                    nameAr = nameAr,
                    nameEn = nameEn,
                    accountType = accountType,
                    parentAccountId = parentAccountId,
                    isFxPosition = isFxPosition,
                    actorUserId = actorUserId
                )
            }.onSuccess { acc ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "تم إنشاء الحساب ${acc.code} — ${acc.nameAr}") }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun toggleArchiveAccount(companyId: String, accountId: String, actorUserId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.toggleArchiveAccount(companyId, accountId, actorUserId)
            }.onSuccess { acc ->
                val msg = if (acc.isArchived) "تمت أرشفة الحساب ${acc.code}" else "تمت استعادة الحساب ${acc.code}"
                _uiState.update { it.copy(isBusy = false, statusMessage = msg) }
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    // --- Party Statement & Governance ---

    fun loadPartyStatement(
        companyId: String,
        partyId: String,
        fromDate: String? = null,
        toDate: String? = null
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                partyStatementRepo.buildPartyStatement(companyId, partyId, fromDate, toDate)
            }.onSuccess { report ->
                _uiState.update { it.copy(isBusy = false, activePartyStatement = report) }
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun updatePartyGovernance(
        companyId: String,
        partyId: String,
        priceTierCode: String,
        creditLimitMinor: Long,
        isArchived: Boolean,
        actorUserId: String,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                partyStatementRepo.updatePartyGovernance(
                    companyId = companyId,
                    partyId = partyId,
                    priceTierCode = priceTierCode,
                    creditLimitMinor = creditLimitMinor,
                    isArchived = isArchived,
                    actorUserId = actorUserId
                )
            }.onSuccess {
                _uiState.update { it.copy(isBusy = false, statusMessage = "تم تحديث حوكمة وشريحة تسعير الطرف") }
                loadPartyStatement(companyId, partyId)
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    // --- Warehouses CRUD (Phase 1 Batch 1) ---

    fun createWarehouse(
        companyId: String,
        draft: WarehouseDraft,
        actor: LocalUserEntity?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.createWarehouse(companyId, draft, actor)
            }.onSuccess { wh ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "تم إنشاء المستودع ${wh.code} — ${wh.nameAr}"
                    )
                }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun updateWarehouse(
        companyId: String,
        warehouseId: String,
        draft: WarehouseDraft,
        actor: LocalUserEntity?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.updateWarehouse(companyId, warehouseId, draft, actor)
            }.onSuccess { wh ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "تم تحديث بيانات المستودع ${wh.code} — ${wh.nameAr}"
                    )
                }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun setWarehouseActive(
        companyId: String,
        warehouseId: String,
        isActive: Boolean,
        actor: LocalUserEntity?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.setWarehouseActive(companyId, warehouseId, isActive, actor)
            }.onSuccess { wh ->
                val msg = if (wh.isActive) {
                    "تمت إعادة تفعيل المستودع ${wh.code}"
                } else {
                    "تمت أرشفة المستودع ${wh.code}"
                }
                _uiState.update { it.copy(isBusy = false, statusMessage = msg) }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    fun deleteUnusedWarehouse(
        companyId: String,
        warehouseId: String,
        warehouseCode: String,
        actor: LocalUserEntity?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            runCatching {
                inventoryRepo.deleteUnusedWarehouse(companyId, warehouseId, actor)
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "تم حذف المستودع غير المستخدم $warehouseCode نهائياً"
                    )
                }
                onDone()
            }.onFailure { e ->
                _uiState.update { it.copy(isBusy = false, errorMessage = e.message) }
            }
        }
    }

    class Factory(
        private val inventoryRepo: InventoryAndGovernanceRepository,
        private val partyStatementRepo: PartyStatementRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return InventoryAndGovernanceViewModel(inventoryRepo, partyStatementRepo) as T
        }
    }
}
