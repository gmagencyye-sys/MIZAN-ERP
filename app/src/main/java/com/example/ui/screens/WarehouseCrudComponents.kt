package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.local.entity.BranchEntity
import com.example.data.local.entity.WarehouseEntity
import com.example.data.local.entity.WarehouseStockEntity
import com.example.domain.inventory.WarehouseDraft
import com.example.domain.inventory.WarehouseManagementRules
import com.example.domain.money.MoneyEngine
import com.example.ui.components.MizanDropdownField
import com.example.ui.components.MizanEmptyState
import com.example.ui.components.MizanStatusBadge
import com.example.ui.i18n.MizanStrings
import com.example.ui.theme.LocalMizanSemanticColors
import com.example.ui.theme.MizanMonoNumericStyle

private enum class WarehouseFilter {
    ALL, ACTIVE, ARCHIVED
}

@Composable
internal fun WarehousesTabContent(
    warehouses: List<WarehouseEntity>,
    warehouseStocks: List<WarehouseStockEntity>,
    branches: List<BranchEntity>,
    isArabic: Boolean,
    strings: MizanStrings,
    canManageInventory: Boolean,
    onCreateNew: () -> Unit,
    onEdit: (WarehouseEntity) -> Unit,
    onRequestToggleActive: (WarehouseEntity) -> Unit,
    onRequestDelete: (WarehouseEntity) -> Unit
) {
    val semantic = LocalMizanSemanticColors.current
    var filter by remember { mutableStateOf(WarehouseFilter.ALL) }
    val branchMap = remember(branches) { branches.associateBy { it.id } }

    val activeCount = remember(warehouses) { warehouses.count { it.isActive } }
    val archivedCount = remember(warehouses) { warehouses.count { !it.isActive } }
    val totalAllQty = remember(warehouseStocks) { warehouseStocks.sumOf { it.qtyScaled } }

    val filteredWarehouses = remember(warehouses, filter) {
        when (filter) {
            WarehouseFilter.ALL -> warehouses
            WarehouseFilter.ACTIVE -> warehouses.filter { it.isActive }
            WarehouseFilter.ARCHIVED -> warehouses.filter { !it.isActive }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("warehouses_tab_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Summary strip
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = strings.pick("المستودعات النشطة", "Active Warehouses"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = activeCount.toString(),
                            style = MizanMonoNumericStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                            color = semantic.positive
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = strings.pick("المؤرشفة", "Archived"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = archivedCount.toString(),
                            style = MizanMonoNumericStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = strings.pick("إجمالي الكميات", "Total Stock Qty"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = MoneyEngine.formatQtyScaled(totalAllQty),
                            style = MizanMonoNumericStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Filter chips + Quick Create CTA
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = filter == WarehouseFilter.ALL,
                    onClick = { filter = WarehouseFilter.ALL },
                    label = { Text(strings.pick("الكل (${warehouses.size})", "All (${warehouses.size})")) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("filter_warehouses_all")
                )
                FilterChip(
                    selected = filter == WarehouseFilter.ACTIVE,
                    onClick = { filter = WarehouseFilter.ACTIVE },
                    label = { Text(strings.pick("النشطة ($activeCount)", "Active ($activeCount)")) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("filter_warehouses_active")
                )
                FilterChip(
                    selected = filter == WarehouseFilter.ARCHIVED,
                    onClick = { filter = WarehouseFilter.ARCHIVED },
                    label = { Text(strings.pick("المؤرشفة ($archivedCount)", "Archived ($archivedCount)")) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("filter_warehouses_archived")
                )
            }
        }

        if (canManageInventory) {
            item {
                FilledTonalButton(
                    onClick = onCreateNew,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_add_warehouse")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.pick("إضافة مستودع جديد", "Add New Warehouse"))
                }
            }
        }

        if (filteredWarehouses.isEmpty()) {
            item {
                MizanEmptyState(
                    icon = Icons.Default.Warehouse,
                    title = strings.pick("لا توجد مستودعات ضمن هذا الفلتر", "No warehouses in this filter"),
                    subtitle = if (canManageInventory) {
                        strings.pick("اضغط إضافة مستودع جديد لتعريف مستودع وربطه بفرع وتفعيل التحويلات المخزنية.", "Tap Add New Warehouse to register a warehouse and enable stock transfers.")
                    } else {
                        strings.pick("لا تملك صلاحية إدارة المستودعات (INVENTORY_MANAGE).", "You do not have permission to manage warehouses.")
                    }
                )
            }
        } else {
            items(filteredWarehouses, key = { it.id }) { wh ->
                val whStocks = warehouseStocks.filter { it.warehouseId == wh.id }
                val totalQty = whStocks.sumOf { it.qtyScaled }
                val nonZeroItemsCount = whStocks.count { it.qtyScaled != 0L }
                val linkedBranch = wh.branchId?.let { branchMap[it] }

                WarehouseCard(
                    warehouse = wh,
                    totalQtyScaled = totalQty,
                    nonZeroItemsCount = nonZeroItemsCount,
                    linkedBranch = linkedBranch,
                    isArabic = isArabic,
                    strings = strings,
                    canManageInventory = canManageInventory,
                    onEdit = { onEdit(wh) },
                    onToggleActive = { onRequestToggleActive(wh) },
                    onDelete = { onRequestDelete(wh) }
                )
            }
        }
    }
}

@Composable
private fun WarehouseCard(
    warehouse: WarehouseEntity,
    totalQtyScaled: Long,
    nonZeroItemsCount: Int,
    linkedBranch: BranchEntity?,
    isArabic: Boolean,
    strings: MizanStrings,
    canManageInventory: Boolean,
    onEdit: () -> Unit,
    onToggleActive: () -> Unit,
    onDelete: () -> Unit
) {
    val semantic = LocalMizanSemanticColors.current
    val primaryName = if (isArabic) warehouse.nameAr else warehouse.nameEn
    val secondaryName = if (isArabic) warehouse.nameEn else warehouse.nameAr

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (warehouse.isActive) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            }
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (warehouse.isActive) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("warehouse_card_${warehouse.code}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warehouse,
                        contentDescription = null,
                        tint = if (warehouse.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column {
                        Text(
                            text = warehouse.code,
                            style = MizanMonoNumericStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = primaryName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (secondaryName.isNotBlank() && secondaryName != primaryName) {
                            Text(
                                text = secondaryName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MizanStatusBadge(
                        label = if (warehouse.isActive) strings.pick("نشط", "Active") else strings.pick("مؤرشف", "Archived"),
                        containerColor = if (warehouse.isActive) semantic.positiveContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (warehouse.isActive) semantic.positive else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = MoneyEngine.formatQtyScaled(totalQtyScaled),
                        style = MizanMonoNumericStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = strings.pick("$nonZeroItemsCount صنف متوفر", "$nonZeroItemsCount stocked item(s)"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Metadata row: Location, Branch, Negative Stock Policy
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (warehouse.location.isNotBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = warehouse.location,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (linkedBranch != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Business,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = semantic.info
                            )
                            Text(
                                text = "${linkedBranch.code} — ${if (isArabic) linkedBranch.nameAr else linkedBranch.nameEn}",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.info
                            )
                        }
                    }
                    if (warehouse.allowNegativeStock) {
                        MizanStatusBadge(
                            label = strings.pick("يسمح بالمخزون السالب", "Allows Negative Stock"),
                            containerColor = semantic.warningContainer,
                            contentColor = semantic.warning
                        )
                    }
                }
            }

            if (canManageInventory) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_edit_warehouse_${warehouse.code}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.pick("تعديل", "Edit"), maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = onToggleActive,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_toggle_warehouse_${warehouse.code}")
                    ) {
                        Icon(
                            imageVector = if (warehouse.isActive) Icons.Default.Archive else Icons.Default.Unarchive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (warehouse.isActive) strings.pick("أرشفة", "Archive") else strings.pick("تفعيل", "Activate"),
                            maxLines = 1
                        )
                    }
                    if (nonZeroItemsCount == 0) {
                        TextButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_delete_warehouse_${warehouse.code}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = strings.pick("حذف المستودع غير المستخدم", "Delete unused warehouse"),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WarehouseEditorDialog(
    editing: WarehouseEntity?,
    existingWarehousesCount: Int,
    branches: List<BranchEntity>,
    isArabic: Boolean,
    strings: MizanStrings,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (WarehouseDraft) -> Unit
) {
    val activeBranches = remember(branches) { branches.filter { it.isActive } }
    var code by remember(editing?.id) {
        mutableStateOf(editing?.code ?: "WH-${(existingWarehousesCount + 1).toString().padStart(2, '0')}")
    }
    var nameAr by remember(editing?.id) { mutableStateOf(editing?.nameAr ?: "") }
    var nameEn by remember(editing?.id) { mutableStateOf(editing?.nameEn ?: "") }
    var location by remember(editing?.id) { mutableStateOf(editing?.location ?: "") }
    var selectedBranchId by remember(editing?.id) { mutableStateOf<String?>(editing?.branchId) }
    var allowNegativeStock by remember(editing?.id) { mutableStateOf(editing?.allowNegativeStock ?: false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val branchOptions = remember(activeBranches, isArabic) {
        listOf<BranchEntity?>(null) + activeBranches
    }
    val selectedBranchLabel = remember(selectedBranchId, activeBranches, isArabic) {
        val found = activeBranches.firstOrNull { it.id == selectedBranchId }
        found?.let { "${it.code} — ${if (isArabic) it.nameAr else it.nameEn}" }
            ?: strings.pick("بدون فرع محدد (مشترك)", "No Specific Branch (Shared)")
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dialog_warehouse_editor")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warehouse, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = if (editing == null) {
                            strings.pick("إنشاء مستودع جديد", "Create New Warehouse")
                        } else {
                            strings.pick("تعديل المستودع ${editing.code}", "Edit Warehouse ${editing.code}")
                        },
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        localError = null
                    },
                    label = { Text(strings.pick("رمز المستودع (فريد)", "Warehouse Code (Unique)")) },
                    placeholder = { Text("WH-02") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_warehouse_code")
                )

                OutlinedTextField(
                    value = nameAr,
                    onValueChange = {
                        nameAr = it
                        localError = null
                    },
                    label = { Text(strings.pick("اسم المستودع بالعربية", "Arabic Name")) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_warehouse_name_ar")
                )

                OutlinedTextField(
                    value = nameEn,
                    onValueChange = {
                        nameEn = it
                        localError = null
                    },
                    label = { Text(strings.pick("اسم المستودع بالإنجليزية", "English Name")) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_warehouse_name_en")
                )

                OutlinedTextField(
                    value = location,
                    onValueChange = {
                        location = it
                        localError = null
                    },
                    label = { Text(strings.pick("الموقع / العنوان (اختياري)", "Location / Address (Optional)")) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_warehouse_location")
                )

                if (activeBranches.isNotEmpty()) {
                    MizanDropdownField(
                        label = strings.pick("الفرع المرتبط (اختياري)", "Linked Branch (Optional)"),
                        selectedText = selectedBranchLabel,
                        options = branchOptions,
                        optionLabel = { br ->
                            br?.let { "${it.code} — ${if (isArabic) it.nameAr else it.nameEn}" }
                                ?: strings.pick("بدون فرع محدد (مشترك)", "No Specific Branch (Shared)")
                        },
                        onSelect = { br -> selectedBranchId = br?.id }
                    )
                }

                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = strings.pick("السماح بالمخزون السالب", "Allow Negative Stock"),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = strings.pick(
                                    "الافتراضي مغلق لحماية التكلفة ومنع البيع على المكشوف.",
                                    "Off by default to enforce strict FIFO/W-AVG cost integrity."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowNegativeStock,
                            onCheckedChange = { allowNegativeStock = it },
                            modifier = Modifier.testTag("switch_warehouse_allow_negative")
                        )
                    }
                }

                if (localError != null) {
                    Text(
                        text = localError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("text_warehouse_validation_error")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isBusy,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_cancel_warehouse")
                    ) {
                        Text(strings.cancel)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val draft = WarehouseDraft(
                                code = code,
                                nameAr = nameAr,
                                nameEn = nameEn,
                                location = location,
                                branchId = selectedBranchId,
                                allowNegativeStock = allowNegativeStock
                            )
                            val check = runCatching { WarehouseManagementRules.normalizeAndValidate(draft) }
                            if (check.isFailure) {
                                localError = check.exceptionOrNull()?.message
                            } else {
                                onSave(draft)
                            }
                        },
                        enabled = !isBusy && code.isNotBlank() && (nameAr.isNotBlank() || nameEn.isNotBlank()),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_save_warehouse")
                    ) {
                        Text(strings.save)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WarehouseToggleActiveDialog(
    warehouse: WarehouseEntity,
    strings: MizanStrings,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val archiving = warehouse.isActive
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (archiving) Icons.Default.Archive else Icons.Default.Unarchive,
                contentDescription = null
            )
        },
        title = {
            Text(
                text = if (archiving) {
                    strings.pick("أرشفة المستودع ${warehouse.code}", "Archive Warehouse ${warehouse.code}")
                } else {
                    strings.pick("إعادة تفعيل المستودع ${warehouse.code}", "Reactivate Warehouse ${warehouse.code}")
                }
            )
        },
        text = {
            Text(
                text = if (archiving) {
                    strings.pick(
                        "عند أرشفة المستودع سيُمنع استخدامه في الفواتير أو التسويات أو التحويلات الجديدة، مع الاحتفاظ الكامل بسجله التاريخي. يُشترط أن يكون رصيده صفراً وألا يكون المستودع النشط الوحيد.",
                        "Archiving blocks new invoices, adjustments, and transfers on this warehouse while preserving its history. Stock must be zero and at least one active warehouse must remain."
                    )
                } else {
                    strings.pick(
                        "سيعود المستودع نشطاً ومتاحاً للفواتير والتحويلات المخزنية.",
                        "This warehouse will become active and available for invoices and stock transfers again."
                    )
                }
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_toggle_warehouse")
            ) {
                Text(strings.confirm)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
internal fun WarehouseDeleteConfirmDialog(
    warehouse: WarehouseEntity,
    strings: MizanStrings,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(strings.pick("حذف المستودع ${warehouse.code} نهائياً؟", "Permanently delete ${warehouse.code}?"))
        },
        text = {
            Text(
                strings.pick(
                    "يُسمح بالحذف النهائي فقط للمستودعات الخالية تماماً التي لا ترتبط بأي حركات مخزون أو طبقات FIFO أو فواتير أو جلسات جرد. إذا كان للمستودع سجل تاريخي فسيتم رفض الحذف لحماية سلامة الدفاتر.",
                    "Permanent deletion is only allowed for completely unused warehouses with zero stock, movements, FIFO layers, invoice lines, and stock counts. Historical warehouses must be archived instead."
                )
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_delete_warehouse")
            ) {
                Text(strings.pick("حذف نهائي", "Delete"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(strings.cancel)
            }
        }
    )
}
