# MIZAN ERP — مصفوفة الجرد الموحّد والتقاطع وحفظ الميزات (`Master Crosswalk & Feature Preservation Matrix`)

- **تاريخ الإصدار:** `2026-12-12`
- **المرجعية العليا:** `docs/v2_migration/ADR_023_DUAL_NATIVE_UNIFIED_ARCHITECTURE.md` + `docs/v2_migration/OWNER_CONFLICT_DECISION_TABLE.md` (`CON-01..CON-15`)
- **القاعدة الحاكمة (`CON-03: ALL`):** حفظ جميع الميزات الموجودة في تطبيق Android (`63` جدول `Room v8`) وكافة الوحدات الـ `60` في مواصفة Codex (`v1.0.1`) دون دفن أي وحدة، مع توزيع مرحلي منضبط (`V1.0 → V1.1 → V1.2 → V2.0`) وصدق تحقّقي صارم.

---

## 1. ملخص الجرد المقاس بالأدلة الفعلية

| الأصل التقني | العدد المقاس | مصدر القياس الفعلي | تصنيف الدليل الدقيق |
|---|---:|---|---|
| كيانات Android `Room v8` (`@Entity`) | **63** جدولاً | فحص مباشر لملفات `app/src/main/**/entity/*.kt` + `8.json` (`13` SQLite triggers، `0` Physical `@ForeignKey`) | `CODE PRESENT` + `BUILD VERIFIED` + `TEST VERIFIED` (**`93/93 PASS`** عبر `13` حزمة JUnit XML موثّقة آلياً في `BATCH1_BUILD_AND_TEST_EVIDENCE.md` على `codebaseTreeSha256 = e56c99b4...`؛ `Room v8` ثابت بنسبة `100%`) |
| ترحيلات PostgreSQL الخام (`migrations/0001..0039`) | **39** ملف SQL ← **41** جدولاً | فحص نصي خام للأرشيف المرفق (`mizan-accounting-pwa @ 226c7c1a`) | `CODE PRESENT` (فحص خام: `0 Float`، `3` أدوار، `51` `ENABLE RLS`، `73` `FORCE RLS`، `86` `SECURITY DEFINER`، `75` Trigger) — **التشغيل الفعلي `NOT VERIFIED`** |
| مخطط Drizzle (`src/db/schema.ts`) | **41** `pgTable` | فحص نصي خام للأرشيف (`41/41` مطابقة مع `0001..0039`، `0 Float`) | `CODE PRESENT` — التشغيل `NOT VERIFIED` |
| مسارات الخادم الخلفي (`src/worker/app.ts`) | **66** مسار REST | فحص نصي خام للأرشيف المرفق (Hono — مرجع يُكيّف إلى Node.js/TS) | `CODE PRESENT` — التشغيل `NOT VERIFIED` |
| اختبارات PostgreSQL في الأرشيف (`tests/db/*.pg.test.ts`) | **15** ملفاً (~94 حالة) | فحص نصي خام للأرشيف المرفق | `CODE PRESENT` — التشغيل `NOT VERIFIED` |
| وحدات مواصفة Codex الموحدة (`04-ERP-MODULES §21`) | **60** وحدة (`M01..M60`) | فحص نصي مباشر لـ `04-ERP-MODULES-AND-BUSINESS-LIFECYCLES.md` | `SPECIFIED` (منها 33 ضمن `V1.0` الأساسي + 27 موزعة على `V1.1 / V1.2 / V2.0`) |

---

## 2. الجرد الكامل لكيانات Android `Room v8` الـ 63 ومطابقتها مع PostgreSQL والإصدارات

> **ملاحظة هيكلية:** كافة الـ 63 جدولاً التالية موجودة فعلياً في `app/src/main/java/com/example/data/local/entity/` (`Room v8`, `identityHash = a1d6dc6388c58bf16c170de1c4e3c6c3`). لا تحتوي على `@ForeignKey` فيزيائي في SQLite (التكامل منطقي + 13 Trigger في `MizanDatabase.kt`).

| # | ملف المصدر في Android | جدول `Room v8` | المقابل المعياري في PostgreSQL (`CON-08`) | موجود في `0001..0039`؟ | المرحلة المجدولة (`CON-03`) |
|---:|---|---|---|---|---|
| 1 | `CoreLedgerEntities.kt` | `companies` | `workspaces` + `accounting_entities` + `legal_entities` (`CON-01`) | نعم (`companies` + `workspaces` + `accounting_entities`) | `V1.0` |
| 2 | `CoreLedgerEntities.kt` | `currencies` | `currencies` | نعم (`0001`, `0015`, `0016`, `0024`) | `V1.0` |
| 3 | `CoreLedgerEntities.kt` | `exchange_rates` | `exchange_rates` (`Append-Only`) | نعم (`0006`, `0013`, `0027`) | `V1.0` |
| 4 | `CoreLedgerEntities.kt` | `fiscal_periods` | `fiscal_periods` (`EXCLUDE USING gist`) | نعم (`0001`, `0005`, `0023`) | `V1.0` |
| 5 | `CoreLedgerEntities.kt` | `ledger_accounts` | `ledger_accounts` | نعم (`0002`, `0017`, `0021`) | `V1.0` |
| 6 | `CoreLedgerEntities.kt` | `entry_counters` | `accounting_entity_entry_counters` | نعم (`0001`, `0022`) | `V1.0` |
| 7 | `CoreLedgerEntities.kt` | `journal_entries` | `journal_entries` (`Append-Only`) | نعم (`0002`, `0017`, `0025`, `0026`) | `V1.0` |
| 8 | `CoreLedgerEntities.kt` | `postings` | `postings` (`Append-Only`) | نعم (`0002`, `0017`, `0025`) | `V1.0` |
| 9 | `CoreLedgerEntities.kt` | `audit_logs` | `audit_logs` (`/audit-events`) | نعم (`0001`, `0007`) | `V1.0` |
| 10 | `CoreLedgerEntities.kt` | `journal_drafts` | `journal_drafts` | نعم (`0006`, `0017`, `0026`) | `V1.0` |
| 11 | `CoreLedgerEntities.kt` | `journal_draft_lines` | `journal_draft_lines` | نعم (`0006`, `0017`) | `V1.0` |
| 12 | `CoreLedgerEntities.kt` | `posting_maps` | `posting_maps` (مخطط `V1.0` قابل للتهيئة `CON-13`) | لا (يُضاف في ترحيلات `V1.0`) | `V1.0` |
| 13 | `CoreLedgerEntities.kt` | `period_close_logs` | `period_close_logs` / `audit_logs` | جزئياً (ضمن `fiscal_periods` + `audit_logs`) | `V1.0` |
| 14 | `CoreLedgerEntities.kt` | `fx_revaluation_runs` | `fx_revaluation_runs` | لا (يُضاف في ترحيلات `V1.0`) | `V1.0` |
| 15 | `CommercialEntities.kt` | `tax_rates` | `tax_rates` (تهيئة اختيارية `CON-13`) | نعم (`0006`, `0034`) | `V1.0` |
| 16 | `CommercialEntities.kt` | `parties` | `parties` + `workspace_party_identities` + `accounting_entity_party_links` | نعم (`0006`, `0031`, `0032`) | `V1.0` |
| 17 | `CommercialEntities.kt` | `warehouses` | `warehouses` (4 حالات + حراس الدفعة 1 — `CON-05`) | نعم (`0006`, `0031`, `0032`) | `V1.0` |
| 18 | `CommercialEntities.kt` | `inventory_items` | `inventory_items` | نعم (`0006`, `0031`, `0032`) | `V1.0` |
| 19 | `CommercialEntities.kt` | `warehouse_stock` | `warehouse_stock` + `inventory_projection_applications` | نعم (`0006`, `0033`, `0035`, `0039`) | `V1.0` |
| 20 | `CommercialEntities.kt` | `fifo_layers` | `inventory_fifo_layers` (`CON-08`) | نعم (`0006`, `0033`, `0039`) | `V1.0` |
| 21 | `CommercialEntities.kt` | `stock_movements` | `stock_movements` | نعم (`0006`, `0033`, `0039`) | `V1.0` |
| 22 | `CommercialEntities.kt` | `invoices` | `sales_invoices` + `supplier_invoices` (`CON-08`) | نعم (جدول `invoices` موحد في `0006/0034` ويُفصل وفق `CON-08`) | `V1.0` |
| 23 | `CommercialEntities.kt` | `invoice_lines` | `sales_invoice_lines` + `supplier_invoice_lines` (`CON-08`) | نعم (`invoice_lines` في `0006/0034`) | `V1.0` |
| 24 | `CommercialEntities.kt` | `treasury_accounts` | `treasury_accounts` (`cash_accounts` / `bank_accounts`) | نعم (`0006`, `0036`, `0037`) | `V1.0` |
| 25 | `CommercialEntities.kt` | `vouchers` | `cash_receipts` + `payments` (`CON-08`) | نعم (`vouchers` في `0006/0036/0037`) | `V1.0` |
| 26 | `CommercialEntities.kt` | `bank_reconciliations` | `bank_reconciliations` + `reconciliation_matches` | نعم (`0006`, `0011`, `0036`) | `V1.0` |
| 27 | `CommercialEntities.kt` | `fixed_assets` | `fixed_assets` | نعم (`0006`, `0010`, `0038`) | `V1.0` |
| 28 | `CommercialEntities.kt` | `depreciation_runs` | `depreciation_runs` | نعم (`0006`, `0038`) | `V1.0` |
| 29 | `CommercialGrowthEntities.kt` | `local_accounts` | `principals` (Firebase Auth UID) + ملف محلي لوضع `Standalone` | نعم (`app_user_profiles` / `auth_users` في `0006/0008`) | `V1.0` |
| 30 | `CommercialGrowthEntities.kt` | `branches` | `sites` (`CON-01`, `M47`) | لا (يُضاف في `V1.1` ككيان `sites`) | `V1.1` |
| 31 | `CommercialGrowthEntities.kt` | `recurring_invoice_templates` | `recurring_templates` | لا | `V1.1` |
| 32 | `CommercialGrowthEntities.kt` | `installment_plans` | `installment_plans` | لا | `V1.1` |
| 33 | `CommercialGrowthEntities.kt` | `installment_items` | `installment_schedules` | لا | `V1.1` |
| 34 | `CommercialGrowthEntities.kt` | `workspace_invites` | `workspace_invitations` | نعم (`company_invitations` في `0006`) | `V1.0` |
| 35 | `CommercialV6Entities.kt` | `document_counters` | `document_sequences` (`M50`) | جزئياً (عدادات القيود فقط في `0022`) | `V1.0` |
| 36 | `CommercialV6Entities.kt` | `payment_allocations` | `invoice_payment_allocations` | نعم (`0012`, `0036`, `0037`) | `V1.0` |
| 37 | `CommercialV6Entities.kt` | `voucher_lines` | `cash_receipt_lines` + `payment_lines` | لا (أحادي السطر في `0006`) | `V1.0` |
| 38 | `CommercialV6Entities.kt` | `item_barcodes` | `item_barcodes` | لا | `V1.1` |
| 39 | `CommercialV6Entities.kt` | `item_price_tiers` | `item_price_tiers` | لا | `V1.1` |
| 40 | `CommercialV6Entities.kt` | `stock_count_sessions` | `stock_counts` (`M21`) | لا | `V1.0` |
| 41 | `CommercialV6Entities.kt` | `stock_count_lines` | `stock_count_lines` (`M21`) | لا | `V1.0` |
| 42 | `EnterpriseEntities.kt` | `cash_sessions` | `pos_sessions` / `cash_sessions` (`M24`, `M25`) | لا | `V1.1` |
| 43 | `EnterpriseEntities.kt` | `trade_orders` | `quotations`, `sales_orders`, `purchase_orders` (`M08/09/14`) | لا | `V1.1` |
| 44 | `EnterpriseEntities.kt` | `trade_order_lines` | سطور العروض وأوامر البيع/الشراء | لا | `V1.1` |
| 45 | `EnterpriseEntities.kt` | `credit_debit_notes` | `sales_returns` + `purchase_returns` (`M12/M17`) | لا | `V1.0` |
| 46 | `EnterpriseEntities.kt` | `units_of_measure` | `units_of_measure` + `uom_conversions` (`M22`) | لا | `V1.0` |
| 47 | `EnterpriseEntities.kt` | `employees` | `employees` (`M36`, `M37`) | لا | `V1.2` |
| 48 | `EnterpriseEntities.kt` | `payroll_runs` | `payroll_runs` (`M38`) | لا | `V1.2` |
| 49 | `EnterpriseEntities.kt` | `payroll_lines` | `payroll_lines` (`M38`) | لا | `V1.2` |
| 50 | `EnterpriseEntities.kt` | `expense_claims` | `expense_claims` (`M34`) | لا | `V1.2` |
| 51 | `EnterpriseEntities.kt` | `local_users` | `workspace_memberships` + `accounting_entity_memberships` | نعم (`0014`, `0028`, `0029`, `0030`) | `V1.0` |
| 52 | `EnterpriseEntities.kt` | `approval_requests` | `approval_instances` (`M45`) | لا | `V1.2` |
| 53 | `EnterpriseEntities.kt` | `backup_records` | `backup_jobs` (`M56`) | مسارات API موجودة في `app.ts` بلا جدول دائم | `V1.0` |
| 54 | `PrintingAndAttachmentsV7Entities.kt` | `printer_profiles` | إعدادات طباعة العميل `A4/80mm` (`M59/M60`) | لا (مخصص للعميل + تفضيلات) | `V1.1` |
| 55 | `PrintingAndAttachmentsV7Entities.kt` | `document_attachments` | `attachments` (`M49` عبر `StorageAdapter` — `CON-06`) | نعم (`0006`) | `V1.1` |
| 56 | `RentalAndMonetizationEntities.kt` | `rental_assets` | `rental_assets` (`M44`) | لا | `V1.2` |
| 57 | `RentalAndMonetizationEntities.kt` | `rental_contracts` | `rental_contracts` (`M44` — التأجير والتمليك) | لا | `V1.2` |
| 58 | `RentalAndMonetizationEntities.kt` | `rental_installments` | `rental_installments` (`M44`) | لا | `V1.2` |
| 59 | `RentalAndMonetizationEntities.kt` | `rental_maintenance_logs` | `rental_maintenance_logs` (`M44`) | لا | `V1.2` |
| 60 | `RentalAndMonetizationEntities.kt` | `quota_usage_counters` | `quota_usage_counters` (محفوظة بموجب `CON-12`) | لا | `V1.1` |
| 61 | `RentalAndMonetizationEntities.kt` | `local_license_state` | `license_grants` (محفوظة بموجب `CON-12` — محلي/سحابي) | لا | `V1.1` |
| 62 | `RentalAndMonetizationEntities.kt` | `pending_feedback_queue` | `feedback_submissions` (بيانات غير مالية) | لا | `V1.1` |
| 63 | `SyncOutboxV8Entity.kt` | `sync_outbox` | `sync_operations` / `/api/v1/sync/*` (`M57` — أندرويد `Cloud-Linked` فقط بعد إصلاح `requestHash` — `CON-11`) | لا | `V2.0` |

---

## 3. الجرد الكامل للجداول الـ 41 المتحققة نصياً في `migrations/0001..0039` (`CODE PRESENT — RUNTIME NOT VERIFIED`)

تم فحص ملفات SQL الخام الـ 39 في الأرشيف (`mizan-accounting-pwa @ 226c7c1a`) وتأكيد تطابقها `41/41` مع `src/db/schema.ts` وبصفر أعمدة عائمة:

1. **الهوية والمنشآت والمساحات والعضويات (11 جدولاً):** `auth_users`, `auth_sessions`, `auth_password_resets`, `app_user_profiles`, `companies`, `company_members`, `company_active_owner_counts`, `company_invitations`, `workspaces`, `workspace_memberships`, `accounting_entities`, `accounting_entity_memberships`, `accounting_entity_active_owner_counts` *(13 جدولاً إجمالاً مع احتساب جداول الانتقال `legacy` التي يُنظّف منها ما لا يلزم في Greenfield وفق `CON-01` و`Firebase Auth`)*.
2. **النواة المحاسبية والعملات والفترات والتدقيق (10 جداول):** `currencies`, `exchange_rates`, `fiscal_periods`, `company_entry_counters`, `accounting_entity_entry_counters`, `ledger_accounts`, `journal_entries`, `postings`, `journal_drafts`, `journal_draft_lines`, `audit_logs` *(11 جدولاً)*.
3. **المخزون والتجاري والفوترة (10 جداول):** `parties`, `tax_rates`, `warehouses`, `inventory_items`, `warehouse_stock`, `inventory_fifo_layers`, `stock_movements`, `inventory_projection_applications`, `invoices`, `invoice_lines`, `invoice_payment_allocations` *(11 جدولاً)*.
4. **الخزينة والأصول والمرفقات (6 جداول):** `treasury_accounts`, `vouchers`, `bank_reconciliations`, `fixed_assets`, `depreciation_runs`, `attachments`.
- **الإجمالي الفعلي الدقيق:** `13 + 11 + 11 + 6 = 41` جدول PostgreSQL (`41/41` مطابقة مع `src/db/schema.ts`).

---

## 4. مصفوفة التقاطع الكاملة لوحدات Codex الستين (`M01..M60`) وتوزيعها المرحلي (`CON-03: ALL`)

| # | الوحدة (`Codex M01..M60`) | المسار المعياري | Android `Room v8` | SQL `0001..0039` | المرحلة المستهدفة |
|---|---|---|---|---|---|
| `M01` | General Ledger | `/ledger` | موجود | موجود (`0002..0026`) | `V1.0` |
| `M02` | Chart of Accounts | `/accounts` | موجود | موجود (`0002..0021`) | `V1.0` |
| `M03` | Journals & Financial Periods | `/journals`, `/periods` | موجود | جزئي (`fiscal_periods` موجود؛ `journals` يُضاف) | `V1.0` |
| `M04` | Customers | `/parties?role=customer` | موجود | موجود (`parties`) | `V1.0` |
| `M05` | Suppliers | `/parties?role=supplier` | موجود | موجود (`parties`) | `V1.0` |
| `M06` | Unified Parties | `/parties` | موجود | موجود (`parties`) | `V1.0` |
| `M07` | CRM | `/leads`, `/opportunities` | غير موجود | غير موجود | `V2.0` |
| `M08` | Quotations | `/quotations` | موجود (`trade_orders`) | غير موجود | `V1.1` |
| `M09` | Sales Orders | `/orders` | موجود (`trade_orders`) | غير موجود | `V1.1` |
| `M10` | Sales & Invoicing | `/sales-invoices` | موجود (`invoices`) | موجود (`invoices` يُفصل وفق `CON-08`) | `V1.0` |
| `M11` | Delivery | `/deliveries` | جزئي | غير موجود | `V1.0` |
| `M12` | Sales Returns | `/sales-returns` | موجود (`credit_debit_notes`) | غير موجود | `V1.0` |
| `M13` | Purchasing Requests | `/purchase-requests` | غير موجود | غير موجود | `V1.1` |
| `M14` | Purchase Orders | `/purchase-orders` | موجود (`trade_orders`) | غير موجود | `V1.1` |
| `M15` | Receiving | `/goods-receipts` | جزئي | غير موجود | `V1.0` |
| `M16` | Supplier Invoices | `/supplier-invoices` | موجود (`invoices`) | موجود (`invoices` يُفصل وفق `CON-08`) | `V1.0` |
| `M17` | Purchase Returns | `/purchase-returns` | موجود (`credit_debit_notes`) | غير موجود | `V1.0` |
| `M18` | Inventory | `/stock`, `/items` | موجود | موجود (`0006/0033/0035`) | `V1.0` |
| `M19` | Warehouses | `/warehouses` | **محصّن ومختبر (`Batch 1`)** | موجود (`0006/0031`) | `V1.0` |
| `M20` | Stock Transfers | `/transfers` | موجود | موجود (`stock_movements`) | `V1.0` |
| `M21` | Stock Adjustments & Counts | `/counts`, `/adjustments` | موجود (`stock_count_*`) | جزئي (`stock_movements`) | `V1.0` |
| `M22` | Units of Measure | `/uoms` | موجود (`units_of_measure`) | غير موجود | `V1.0` |
| `M23` | Costing & Valuation | `/valuation`, `/cost-policies` | موجود (`fifo_layers`) | موجود (`inventory_fifo_layers`) | `V1.0` |
| `M24` | POS | `/pos/sessions`, `/pos/sales` | موجود (`cash_sessions`) | غير موجود | `V1.1` |
| `M25` | Cash Management | `/cash-accounts`, `/cash-events` | موجود | موجود (`treasury_accounts`) | `V1.0` |
| `M26` | Treasury | `/treasury/transactions` | موجود | موجود (`0036/0037`) | `V1.0` |
| `M27` | Banks | `/bank-accounts` | موجود | موجود (`treasury_accounts`) | `V1.0` |
| `M28` | Receipts & Payments | `/cash-receipts`, `/payments` | موجود (`vouchers`) | موجود (`vouchers` يُفصل وفق `CON-08`) | `V1.0` |
| `M29` | Bank Reconciliation | `/bank-statements`, `/reconciliations` | موجود | موجود (`bank_reconciliations`) | `V1.0` |
| `M30` | Receivables (AR) | `/receivables`, `/allocations` | موجود (`payment_allocations`) | موجود (`invoice_payment_allocations`) | `V1.0` |
| `M31` | Payables (AP) | `/payables`, `/allocations` | موجود (`payment_allocations`) | موجود (`invoice_payment_allocations`) | `V1.0` |
| `M32` | Fixed Assets | `/assets` | موجود | موجود (`0006/0010/0038`) | `V1.0` |
| `M33` | Depreciation | `/depreciation-runs` | موجود | موجود (`0006/0038`) | `V1.0` |
| `M34` | Expenses | `/expenses` | موجود (`expense_claims`) | غير موجود | `V1.2` |
| `M35` | Revenues | `/revenue-schedules` | جزئي | غير موجود | `V1.2` |
| `M36` | HR | `/employees`, `/leave` | موجود (`employees`) | غير موجود | `V1.2` |
| `M37` | Employees | `/employees` | موجود (`employees`) | غير موجود | `V1.2` |
| `M38` | Payroll | `/payroll-runs` | موجود (`payroll_*`) | غير موجود | `V1.2` |
| `M39` | Projects | `/projects` | غير موجود | غير موجود | `V2.0` |
| `M40` | Time Tracking | `/time-entries` | غير موجود | غير موجود | `V2.0` |
| `M41` | Work Orders | `/work-orders` | غير موجود | غير موجود | `V2.0` |
| `M42` | Manufacturing | `/boms`, `/production-orders` | غير موجود | غير موجود | `V2.0` |
| `M43` | Bookings | `/bookings` | غير موجود | غير موجود | `V1.2` |
| `M44` | Rentals & Lease-to-Own | `/rentals` | موجود (`4` جداول `rental_*`) | غير موجود | `V1.2` |
| `M45` | Approvals | `/approvals` | موجود (`approval_requests`) | غير موجود | `V1.2` |
| `M46` | Workflows | `/workflow-definitions` | غير موجود | غير موجود | `V2.0` |
| `M47` | Branch Management (`Sites`) | `/sites` | موجود (`branches`) | غير موجود | `V1.1` |
| `M48` | Roles & Permissions (`173`) | `/roles`, `/permission-grants` | جزئي (`25` صلاحية) | جزئي (عضويات + RLS) | `V1.0` |
| `M49` | Attachments | `/attachments` | موجود (`document_attachments`) | موجود (`0006`؛ يؤجل GCS وفق `CON-06`) | `V1.1` |
| `M50` | Document Centre | `/documents/search`, `/document-sequences` | جزئي (`document_counters`) | غير موجود | `V1.1` |
| `M51` | Notifications | `/notifications` | غير موجود | غير موجود | `V1.1` |
| `M52` | Reports & Analytics | `/reports/{id}` | موجود | موجود (`src/api/reports.ts` + `0004`) | `V1.0` |
| `M53` | Integrations | `/integrations` | غير موجود | غير موجود | `V2.0` |
| `M54` | API Management | `/api-credentials` | غير موجود | غير موجود | `V2.0` |
| `M55` | Audit & Compliance | `/audit-events` | موجود (`audit_logs`) | موجود (`audit_logs`) | `V1.0` |
| `M56` | Backup & Restore | مسارات/عمليات مشغّل | موجود (`.mizanbak v3` + `backup_records`) | موجود (`backup/export,verify,restore-drill`) | `V1.0` |
| `M57` | Offline Operations & Sync | `/sync/batches`, `/sync/operations/{id}` | جزئي (`sync_outbox` — Android `Cloud-Linked` فقط؛ الويب `Online-Only`) | غير موجود | `V2.0` |
| `M58` | PDF & CSV Export | تصدير آمن (`Formula Injection Guard`) | موجود | موجود (`src/accounting/export.ts`) | `V1.0` |
| `M59` | A4 Printing | طباعة العميل + معاينة | موجود | موجود (في Flutter/React) | `V1.1` |
| `M60` | Thermal Printing 80 mm | طباعة حرارية `ESC/POS` | موجود (`printer_profiles`) | غير موجود | `V1.1` |
| `EXT-AI` | Server Gemini Governance (`CON-07`) | `/api/v1/ai/advisor`, `/api/v1/ai/invoice-scan` | موجود على العميل (**يلزم نقله للخادم**) | غير موجود | `V1.0` |
| `EXT-MON` | Local Wallets & Licensing (`CON-12`) | إعدادات التسييل والتراخيص | موجود (`MonetizationConfig` + `quota/license`) | غير موجود | `V1.1` |

---

## 5. سجل الديون التقنية المرقّمة — التقييم المستقل المحدّث (`Batch 1 Independent Re-Evaluation`)

> **المرجع التفصيلي للأدلة السطرية والعيوب الجديدة المكتشفة (`AUD-01..AUD-11`):** `docs/v2_migration/ANDROID_COMPLIANCE_AND_SECURITY_AUDIT_REPORT.md`

| المعرّف | موقع الفجوة | القرار الحاكم | الحالة والأدلة الفعلية بعد التدقيق المستقل |
|---|---|---|---|
| `TD-01` | `CloudSyncRepository.kt` + `firestore.rules` | `CON-10` | **PARTIALLY CLOSED — CLIENT `TEST VERIFIED` / SERVER `CON-10 GAP OPEN` (`AUD-08`)** — أُوقفت المسارات المالية في عميل Android بوضع Fail-Closed (`FIRESTORE_FINANCIAL_LEDGER_PROHIBITED`) مع إبقاء 4 دوال غير مالية (`users`, `subscription`, `quotaUsage`, `beta_feedback`)، ومغطى محلياً بـ `Adr023TechnicalDebtClosureTest.td01_*`. **لكن `firestore.rules:327-452` لا يزال يسمح بالكتابة المالية المباشرة للأعضاء النشطين ذوي الأدوار المخوّلة (`owner/admin/accountant/operator`) بالمخالفة لـ `CON-10`** (بانتظار قرار المالك لتقييده). |
| `TD-02` | `SyncOutboxRepository.kt` | `CON-10`, `CON-11` | **CLOSED LOCALLY (`TEST VERIFIED`) — CLOUD SYNC `NOT VERIFIED`** — فُرضت بصمة `SHA-256` غير فارغة (`OUTBOX_REQUEST_HASH_REQUIRED`) وفُصل الدفتر المحلي المستقل (`LOCAL_COMMITTED` / `STANDALONE_LOCAL_LEDGER_ISOLATED`). لا يوجد عميل REST سحابي نحو PostgreSQL بعد، ودالة `clearSyncedHistory` تحتاج RBAC. |
| `TD-03` | `AiFinancialDomain.kt`, `AiInvoiceScannerViewModel.kt`, `AiFinancialAdvisorViewModel.kt`, `app/build.gradle.kts` | `CON-07` | **CLOSED IN KOTLIN CLIENT (`TEST VERIFIED`) — GRADLE DEP & SERVER GATEWAY OPEN (`AUD-10` / `NOT VERIFIED`)** — أُزيلت جميع استدعاءات `Firebase.ai.generativeModel` من كود Kotlin ووُجّهت عبر `ServerAiGateway` (`UnconfiguredServerAiGateway` Fail-Closed) و`AiPrivacySanitizer`. تبقى تبعية `implementation(libs.firebase.ai)` في `app/build.gradle.kts:112` (بانتظار قرار المالك)، ولم تُنفّذ بوابة الخادم الفعلية بعد. |
| `TD-04` | `InventoryAndGovernanceRepository.kt`, `LedgerRepository.kt`, `CommercialRepository.kt`, `RentalLeaseRepository.kt`, `ImportStagingRepository.kt`, `DomainModels.kt` | `CON-04`, `CON-13`, `ADR-007` | **PARTIALLY CLOSED — OPEN CRITICAL/HIGH DEFECTS (`AUD-01`, `AUD-02`, `AUD-05`)** — أُغلق فقط `resolveInventoryVarianceAccountId` و`createLedgerAccount`/`toggleArchiveAccount`. **أثبت التدقيق المستقل (`15/15`) غياباً كاملاً لـ RBAC والعضوية الحية في `11` مستودعاً (`8` مالية/تجارية + `3` تشغيلية/مساعدة) وتطبيقاً جزئياً في `1` (`7` دوال مكشوفة منها `5` بـ `"owner"` في `InventoryAndGovernanceRepository`) وPIN/Maker-Checker فقط في `2`، وبقاء `"usr-owner"` في `DomainModels`/`LedgerRepository`/`CommercialRepository`، وأكواد حسابات صلبة في `RentalLeaseRepository.kt:183` و`ImportStagingRepository.kt:260`!** |
| `TD-05` | `CompanyProvisioningRepository.kt` | `CON-13` | **CLOSED (`BUILD VERIFIED` / `TEST VERIFIED`)** — `ProvisioningTemplateOptions.EMPTY` و`includeOptionalPresetTaxRates = false` يعملان بصورة صحيحة. أُدرج تباين `minorUnitScale` (`0..4` مقابل `0..6` في `MoneyEngine` — `AUD-09`) ضمن قرارات المالك المطلوبة. |
| `TD-06` | `src/pwa/offlineDrafts.ts` و`src/pwa/offlineSync.ts` في أرشيف الويب المنفصل | `CON-02` *(بلا قرار حذف صريح)* | **OPEN / UNDECIDED (`PROHIBITED WITHOUT OWNER DECISION`)** — الملفان غير موجودين في مستودع Android الحالي، ولا يوجد قرار مالك صريح يحسم حذفهما؛ يُمنع تنفيذه ضمنياً حتى قرار مستقل. |
| `TD-07` | غياب تشفير `SQLCipher` أثناء السكون على قاعدة Room الحية | `CON-14` | **OPEN (مرحلة `V2.0`)** — جدولة خطة تشفير `SQLCipher + Argon2id/HKDF` بدون فقد بيانات في مرحلة `V2.0` دون كسر `Room v8`. |
