# المواصفة الموحدة العليا لمنصة ميزان — `MIZAN MASTER SPECIFICATION v2.0` (`ALIGNED WITH ADR-023 & CON-01..CON-15`)

- **الإصدار:** `v2.0.1-dual-native` (يدمج `Codex v1.0.1 — APPROVED 2026-12-07` + أرشيف SQL الخام `0001..0039` + تطبيق `Android Kotlin/Compose Room v8` النشط + المعمارية العليا `ADR-023`)
- **تاريخ التحديث:** `2026-12-12`
- **حالة الاعتماد الحالية:** `OWNER ARCHITECTURAL DECISIONS RATIFIED (ADR-023 + CON-01..CON-15) — MODULE IMPLEMENTATION GATED`
- **المراجع المُلزِمة المرتبطة:**
  - القرار المعماري الأعلى النشط: `docs/v2_migration/ADR_023_DUAL_NATIVE_UNIFIED_ARCHITECTURE.md` *(نسخ `ADR-022`)*
  - جدول قرارات المالك المحسومة: `docs/v2_migration/OWNER_CONFLICT_DECISION_TABLE.md` (`CON-01..CON-15 OWNER DECIDED`)
  - مصفوفة الجرد والتقاطع وحفظ الميزات: `docs/v2_migration/MASTER_CROSSWALK_AND_FEATURE_INVENTORY.md` (`63` Room + `41` PostgreSQL + `60` وحدة + `TD-01..TD-07`)
  - تقرير التدقيق المستقل ومصفوفة صلاحيات `AGENTS.md §§0–9`: `docs/v2_migration/ANDROID_COMPLIANCE_AND_SECURITY_AUDIT_REPORT.md`
  - سجل بصمات الأساس التاريخي لـ Kotlin (`ملحق النسخ الحوكمي`): `docs/v2_migration/KOTLIN_FREEZE_CERTIFICATE.md` + `KOTLIN_FROZEN_SHA256.json` (`188` بصمة أساس تاريخية؛ `Room v8` يبقى مجمّداً)
  - مخطط البيانات وDrizzle: `docs/v2_migration/POSTGRES_DRIZZLE_SCHEMA_BLUEPRINT.md`
  - كتالوج REST/Zod/OpenAPI: `docs/v2_migration/OPENAPI_REST_ZOD_CONTRACT_CATALOG.md`
  - حزمة المتجهات الذهبية الـ 22: `docs/v2_migration/GOLDEN_ACCOUNTING_VECTORS_22.json`
  - دليل إقلاع الويب والخادم الموحّد: `docs/v2_migration/WEB_FULLSTACK_BOOTSTRAP_HANDOFF.md`
- **التسلسل المرجعي الحاكم:** `AGENTS.md §§0, 2..9` (السلطة التنفيذية والمحاسبية والأمنية) ↔ `ADR-023` + `CON-01..CON-15` (السلطة المعمارية الحاسمة للمكدس وتعدد المنصات) ↔ هذه المواصفة (السلطة التشغيلية للوحدات والعقود). تبقى `ADR_022_SUPREME_WEB_ARCHITECTURE.md` و`MIZAN_EXECUTIVE_REPORT_AND_UNIFIED_SPEC.md` محفوظتين كمرجع تاريخي (`SUPERSEDED`) دون حذف.

---

## 1. هوية النظام والمعمارية العليا المعتمدة (`ADR-023`)

منصة **MIZAN ERP** نظام محاسبي ومالي وإداري محايد عالمياً (`Global-Neutral` مع قوالب وضرائب اختيارية — `CON-13`) يعمل بمبدأ القيد المزدوج الصارم والدفتر غير القابل للتعديل، ويُبنى على المعمارية الثنائية الأصلية الموحدة المعتمدة من المالك:

- **عميل Android الأصلي:** `Kotlin + Jetpack Compose + Room v8` (وضعان منفصلان: `Standalone Local Mode` بحالة `LOCAL_COMMITTED` و`Cloud-Linked Mode` بحالة `CLOUD_POSTED` — `CON-02`, `CON-11`).
- **منصة الويب المستقلة (`Frontend`):** `React + TypeScript + Vite + PWA` (`Online-Only` صارم، عربي `RTL` أصلي + تبديل فوري إلى الإنجليزية `LTR`).
- **الخادم الموحّد (`Backend`):** `Node.js + TypeScript` (بنية طبقات نظيفة تخدم العميلين معاً دون أي محرك محاسبي موازٍ).
- **العقود (`API`):** `REST (/api/v1) + Zod (إدخال وإخراج) + OpenAPI 3.1` بغلاف أوامر واستجابات واحد و`17` رمز خطأ معياري.
- **قاعدة البيانات السحابية (`Database`):** `Google Cloud SQL for PostgreSQL` (هدف معماري مؤجل التفعيل والفوترة وفق `CON-06`) + `Drizzle ORM` + ترحيلات SQL `Forward-Only` (مصدر الحقيقة السحابي الوحيد؛ **Firestore محظور مالياً وفق `CON-10`**).
- **المصادقة (`Authentication`):** `Firebase Authentication` بهوية موحدة للتطبيقين (تحقق خادمي إلزامي عبر `Firebase Admin SDK` وربط `uid` بـ `principals`؛ **ممنوع `signInAnonymously`**).
- **الاستضافة (`Hosting`):** `Google Cloud Run` *(مؤجل حتى التحقق الحي وموافقة النشر المستقلة — `CON-06`)*.
- **الذكاء الاصطناعي (`AI`):** `Gemini API` عبر خادم Backend حصراً (`Server Gemini` في `V1.0`) خلف `AiPrivacySanitizer` والصلاحيات، مع حظر مطلق للترحيل المالي التلقائي (`CON-07`).

### سياسة المنصة والعمل دون اتصال `[محسوم: CON-02 — معتمد؛ مع بقاء TD-06 غير محسوم]`
- وفق قرار المالك المعتمد (`Q-06 / ADR-011 / CON-02`): عميل **`React PWA` يعمل بنمط `Online-Only`** لكافة الأوامر المالية والدفترية الجديدة، بينما يعمل عميل Android بوضعين منفصلين (`Standalone` و`Cloud-Linked`):
  - لا يوجد دفتر أستاذ محلي في المتصفح ولا `IndexedDB Outbox` مالية ولا ترحيل محلي.
  - يقتصر دور `Service Worker` على تخزين الأصول الثابتة (`Static Versioned Assets`) لتوفير تجربة PWA قابلة للتثبيت.
  - عند انقطاع الشبكة أو غموض نتيجة أمر مالي، يُحسم الموقف عبر استعلام عدم التكرار الموثّق `GET /api/v1/entities/{ae_id}/idempotency/{key}` قبل أي إعادة محاولة.
  - مسارات المزامنة (`/api/v1/sync/*`) وأدوار الأجهزة المربوطة (`devices`) مخصّصة لوضع Android `Cloud-Linked` المراقَب فقط ولا يستدعيها عميل الويب مطلقاً.
  - **تحفّظ `TD-06` (`OPEN / UNDECIDED`):** لا يُحذف أو يُعطّل أي ملف أوفلاين تاريخي في أرشيف الويب المنفصل إلا بقرار مالك صريح.

---

## 2. حدود الملكية والحياد العالمي (`ADR-002`, `ADR-007`, `OD-02`, `OD-03`, `OD-15`)

### أ. التسلسل الهرمي للكيانات `[محسوم: CON-01 — معتمد]`
1. **`Principal`:** هوية مستخدم داخلية (`UUID`) مربوطة بمعرّف `Firebase Auth UID` الخارجي.
2. **`Workspace`:** جذر التعاون والعضوية والمشاركة الاختيارية لهويات الأطراف (`workspace_party_identities`).
3. **`Accounting Entity (AE)`:** حدود الدفتر المحاسبي والمالي والتجاري. لكل AE دفتر أستاذ مستقل، عملة أساس مستقلة، شجرة حسابات مستقلة، فترات مالية مستقلة، ومخزون وخزينة مستقلة. يمكن إنشاء AE شخصي بلا كيان قانوني أو شركة وهمية.
4. **`Legal Entity` (`0..1` لكل AE):** كيان قانوني اختياري يرتبط بالـ AE عبر `accounting_entity_legal_entity_links` بقيد `UNIQUE (accounting_entity_id)`. يمكن لكيان قانوني واحد أن يرتبط بأكثر من AE دون دمج دفاترها.
5. **`Site / Branch`:** بُعد تشغيلي ومكاني داخل AE واحد، وليس دفتر أستاذ مستقلاً.

### ب. الحياد العالمي وبوابة عملة الأساس (`ADR-007`, `ADR-014 / Q-03`)
- يبدأ كل AE جديد بإعداد فارغ (`Empty Setup`): لا دولة مفروضة، لا عملة مفروضة، لا نسبة ضريبة مفروضة، لا شجرة حسابات مفروضة. القوالب اختيارية، مرقمة الإصدار، وتعرض الكائنات قبل التطبيق.
- **بوابة عملة الأساس (`Base Currency Gate`):** يُسمح أن يكون `accounting_entities.base_currency_code IS NULL` فقط قبل أول قيد مرحّل. يُحظر ترحيل أي قيد أو رصيد افتتاحي قبل ضبط عملة أساس واحدة (`currencies.is_base = true` متطابق مع `base_currency_code`). بعد أول قيد مرحّل، يُقفل تغيير عملة الأساس أو دقتها (`minor_unit_scale`) في الموقع.

---

## 3. الثوابت المحاسبية والرياضية غير القابلة للكسر (`ADR-004`, `ADR-005`)

1. **صفر فواصل عائمة (`Zero Floating-Point`):**
   - جميع المبالغ تُخزّن كـ `BIGINT` موقّع (`64-bit signed integer`) بالوحدة الصغرى (`amount_minor`, `base_amount_minor`)، وتُجرى العمليات الوسيطة في Node.js عبر `BigInt` مع حراس فحص التجاوز (`64-bit signed overflow guard`).
   - تُنقل جميع المبالغ في REST JSON كنصوص عشرية صحيحة (`"-12345"`) ويُرفض أي رقم عشري أو صيغة علمية (`1e5`) بـ `422 VALIDATION_FAILED`.
   - الكميات تُخزّن كأعداد صحيحة مقيسة (`quantity_scaled`) أو `NUMERIC` دقيق مرتبط بدقة وحدة القياس (`unit_scale`) مستقلة عن دقة العملة *(ملاحظة تدقيق `AUD-09`: توحيد سقف `minor_unit_scale` بين `0..4` و`0..6` وربط `QTY_SCALE = 100L` في `Room v8` مع `unit_scale` المرن خاضعان لقرار المالك قبل الدفعة 2/3)*.
2. **أسعار الصرف والتحويل (`FX Policy` — مُسنَدة إلى `05-ACCOUNTING-ENGINE.md` و`GOLDEN_ACCOUNTING_VECTORS_22.json`):**
   - تُخزّن بدقة `NUMERIC(18,6)` موجبة (`> 0`) وباتجاه تسعير مباشر موحّد: `Base Major / Foreign Major` وفق `05-ACCOUNTING-ENGINE.md` (`L1549, L1596, L2936, L3109`) والمتجهات الذهبية الـ `22`.
   - جدول `exchange_rates` **Append-Only** بسلسلة إصدارات (`revision / supersedes_id`)؛ يُمنع تعديل سعر صرف تاريخي.
   - التقريب الحتمي الموثّق في المتجهات الذهبية (`FX-REALIZED`, `FX-UNREALIZED`, `ROUNDING`): `HALF_AWAY_FROM_ZERO` مع توجيه فروق التقريب إلى حساب فروق تقريب مُهيّأ صراحةً (`PM-AE-ROUNDING-RESIDUAL`) دون أي تسويات صامتة.
3. **دفتر الأستاذ الصارم (`Append-Only Double-Entry Ledger`):**
   - فصل جداول المسودات (`journal_drafts`, `journal_draft_lines`) عن القيود المرحّلة (`journal_entries`, `postings`).
   - مشغلات PostgreSQL مؤجلة (`DEFERRABLE INITIALLY DEFERRED`) تفرض عند `COMMIT`:
     - عدد السطور `>= 2` وكل سطر `amount_minor <> 0`.
     - توازن تام (`SUM(amount_minor) = 0`) لكل عملة على حدة، وتوازن تام (`SUM(base_amount_minor) = 0`) بعملة الأساس.
     - صلاحية الحساب (`is_postable = true` ونفس `accounting_entity_id`).
     - وقوع `entry_date` ضمن فترة مالية مفتوحة (`status = 'open'`)، مع منع تداخل الفترات بقيد `EXCLUDE USING gist`.
   - منع `UPDATE / DELETE / TRUNCATE` على `journal_entries` و`postings` و`audit_logs` بمشغلات PostgreSQL وسحب الامتيازات (`REVOKE TRUNCATE`).
   - **العكس والتصحيح (`Reversal`):** التصحيح حصراً بقيد عكسي مرتبط (`reversal_of_id UNIQUE`) بتاريخ `>=` تاريخ القيد الأصلي، وبعكس تام للقيود والدفاتر المساعدة (AR/AP/Inventory/Treasury/Assets) في نفس المعاملة الذرية.
4. **حزمة التكافؤ الـ 22 (`22 Golden Accounting Vectors`):**
   - جميع الوحدات المرحّلة (`13 POSTING_MODULE` + `6 AE System Events`) مربوطة بحزمة `docs/v2_migration/GOLDEN_ACCOUNTING_VECTORS_22.json` التي تغطي `22/22` متجهاً متوازناً بـ `BigInt` مع عكسها التام.

---

## 4. خارطة الوحدات الـ 60 ومصفوفة الإصدار المرحلي (`Q-07`, `Q-08`, `ADR-017`) `[محسوم: CON-03 — سياسة ALL المرحلية]`

تحتفظ الخارطة النهائية بجميع الـ **60 وحدة** وكافة كيانات Android (`63` جدول `Room v8`). التوزيع المرحلي المعتمد (`CON-03`) هو:

### أ. الإصدار الأول `V1.0_FIRST_RELEASE` (`33` وحدة مرتبة طوبولوجياً بلا اعتماد أمامي)

| المرحلة | العدد | الوحدات (المعرّف والاسم) | التصنيف المحاسبي (`POSTING` / `NON_POSTING`) | بوابة الخروج |
|---|---:|---|---|---|
| **`P0`** | `4` | `1` General Ledger، `2` Chart of Accounts، `3` Journals & Financial Periods، `55` Audit & Compliance | جميعها `NON_POSTING` (الأستاذ هو الوجهة والباقي تأسيس/تدقيق؛ خرائط الإقفال/الافتتاح أحداث نظام AE) | اختبارات عدائية لتوازن القيد وAppend-Only وGiST وRLS بدور `mizan_app` |
| **`P1`** | `6` | `45` Approvals، `48` Roles & Permissions، `52` Reports & Analytics (المجموعة المالية الأساسية)، `56` Backup & Restore، `57` Offline Operations & Sync *(اختبارات غياب Web Offline + عقود)*، `58` PDF & Export (`CSV/PDF A4`) | جميعها `NON_POSTING` | اختبارات RBAC الـ `173`، تقارير SQL متطابقة مع Fixtures، Restore Drill معزول، منع Formula Injection في CSV |
| **`P2A`** | `9` | `4` Customers، `5` Suppliers، `6` Unified Parties، `18` Inventory (`POSTING`: `INV-FIFO/WAVG`)، `19` Warehouses *(مدمجة بتحصينات الدفعة 1 — `CON-05`)*، `20` Stock Transfers، `21` Stock Adjustments (`POSTING`: `INV-ADJUST`)، `22` Units of Measure، `23` Costing & Valuation (`POSTING`: `INV-FIFO/WAVG`) | `3 POSTING` (`18,21,23`) + `6 NON_POSTING` (`4,5,6,19,20,22`) | مطابقة قيمة المخزون مع GL، تزامن السحب ومنع السالب، حراس المستودعات السبعة، حساب `isPostable` لفروق الجرد |
| **`P2B`** | `11` | `10` Sales & Invoicing (`O2C-INVOICE`)، `12` Sales Returns (`O2C-RETURN`)، `16` Supplier Invoices (`P2P-INVOICE`)، `17` Purchase Returns (`P2P-RETURN`)، `25` Cash Management (`CASH-VARIANCE`)، `26` Treasury (`TREASURY-TRANSFER`)، `27` Banks، `28` Receipts & Payments (`O2C-COLLECTION`, `P2P-PAYMENT`)، `29` Bank Reconciliation، `30` Receivables، `31` Payables | `7 POSTING` (`10,12,16,17,25,26,28`) + `4 NON_POSTING` (`27,29,30,31`) | تطابق دفاتر AR/AP والخزينة والبنك مع حسابات الرقابة في GL، منع التخصيص الزائد والتكرار |
| **`P2C`** | `3` | `32` Fixed Assets (`ASSET-ACQUIRE/GAIN/LOSS`)، `33` Depreciation (`ASSET-DEPRECIATE`)، `34` Expenses (`EXPENSE`) | `3 POSTING` (`32,33,34`) | تطابق Roll-Forward الأصول والإهلاك والمصروفات مع GL ومنع Self-Approval |

- **إجمالي وحدات الترحيل في V1.0:** `13 POSTING_MODULE` + `20 NON_POSTING_MODULE` + `6` خرائط أحداث نظام AE (`PM-AE-BANK-FEE`, `PM-AE-OPENING-BALANCE`, `PM-AE-ANNUAL-CLOSE`, `PM-AE-FX-REALIZED`, `PM-AE-FX-UNREALIZED`, `PM-AE-ROUNDING-RESIDUAL`) = **`22/22` تغطية كاملة للمتجهات الذهبية**.

### ب. الوحدات المؤجلة رسمياً `DEFERRED_POST_V1_0` (`27` وحدة محفوظة في الخارطة)
- **`V1.x` (`16` وحدة):** `7` CRM، `8` Quotations، `9` Sales Orders، `11` Delivery، `13` Purchasing، `14` Purchase Orders، `15` Receiving، `35` Revenues (Deferred/Earned)، `46` Workflows، `47` Branch Management، `49` Attachments، `50` Document Centre، `51` Notifications، `53` Integrations، `54` API Management، `59` A4 Printing المباشر.
- **`V2+` (`11` وحدة):** `24` POS، `36` HR، `37` Employees، `38` Payroll، `39` Projects، `40` Time Tracking، `41` Work Orders، `42` Manufacturing، `43` Bookings، `44` Rentals، `60` Thermal Printing 80mm.
- *ملاحظة عميل Android الأصلي النشط (`ADR-023`):* الوحدات `24 (POS)` و`36-38 (HR/Payroll)` و`44 (Rentals)` و`47 (Branches)` و`49 (Attachments)` و`59-60 (Printing)` عاملة ومحفوظة في عميل Android (`Room v8`)، وتُدرج في الخادم/الويب مرحلياً وفق `MASTER_CROSSWALK_AND_FEATURE_INVENTORY.md`.

---

## 5. حوكمة الذكاء الاصطناعي الخادمي (`Server Gemini Governance`) `[محسوم: CON-07 — معتمد]`

لإدماج قدرات الذكاء الاصطناعي المطلوبة في المعمارية الجديدة دون المساس بأي ثابت محاسبي أو أمني:
1. **حصرية الاستدعاء الخادمي:** لا يُخزّن أي مفتاح Gemini في الواجهة ولا يستدعي المتصفح أو عميل Android Gemini مباشرةً؛ جميع الطلبات تمر عبر مسار محمي في Node.js (`/api/v1/entities/{ae_id}/ai/*`).
2. **الحد المحاسبي الأحمر (صفر ترحيل آلي):** يُمنع منعاً باتاً منح أي نموذج ذكاء اصطناعي صلاحية ترحيل قيود أو تعديل أرصدة أو اعتماد مستندات. يقتصر دوره على:
   - **استخراج مسودات فواتير/مستندات (`Invoice Draft Extractor`):** يعيد كائن JSON محقق بـ `Zod` يُعرض في شاشة مراجعة بشرية قبل إرساله كأمر إنشاء مسودة قياسي.
   - **المستشار المالي التحليلي (`Financial Advisor`):** يقرأ مجاميع SQL مقنّعة (`Read-Only Aggregated KPIs`) ويقدم تفسيرات وتنبيهات مقترحة مع إخلاء مسؤولية واضح.
3. **مرشّح الخصوصية الإلزامي (`AiPrivacySanitizer`):** يحجب أرقام الحسابات البنكية، الهويات القانونية، أرقام الهواتف، والبريد الإلكتروني قبل إرسال أي سياق لـ Gemini، ويفرض فحص صلاحية `inventory.cost.read` قبل إدراج أي أرقام تكلفة أو هامش ربح.
4. **صلاحيات وحصص مستقلة:** مفاتيح صلاحية صريحة (`ai.advisor.read`، `ai.scanner.extract`)، وحدود معدل منفصلة، وفشل صريح (`503 QUOTA_EXCEEDED` / `429 RATE_LIMITED`) دون التأثير على أي وحدة محاسبية.

---

## 6. تحصينات الدفعة 1 الموروثة من عميل Android (`Inherited Hardening Rules`) `[محسوم: CON-05 — معتمد]`

تُدمج القواعد المثبتة باختبارات حقيقية (`25/25 PASS`) في وحدة المستودعات (`M19`) وتُعمم كمبدأ قياسي في جميع وحدات `MIZAN v2.0`:
1. **حالات المستودع:** `draft → active → suspended → closed` (المغلق/المؤرشف للقراءة فقط؛ أي تعديل يعيد `409 CONFLICT` برمز تفصيلي `WAREHOUSE_ARCHIVED_EDIT_FORBIDDEN`).
2. **حارس المخزون السالب:** منع تغيير سياسة `allow_negative_stock` من `true` إلى `false` إذا كان في المستودع أي صنف برصيد حالي `< 0` (`409 CONFLICT: WAREHOUSE_HAS_NEGATIVE_STOCK`).
3. **حماية الإغلاق والحذف المرجعي:** منع إغلاق مستودع يحمل رصيداً أو حجزاً أو تحويلاً أو جرداً مفتوحاً (`WAREHOUSE_HAS_PENDING_OPERATIONS`)، ومنع الحذف الصلب للمستودع المرتبط بأي سجل في الجداول السبع المرجعية (مع تفضيل الإغلاق/الأرشفة المدقّقة ومنع الحذف في سياسة RLS `DELETE USING false`).
4. **التحقق الحي للعضوية داخل المعاملة:** عدم الاعتماد على مطالبة JWT/الجلسة وحدها؛ إعادة التحقق من العضوية النشطة والدور داخل نفس معاملة PostgreSQL.
5. **أخطاء الأعمال داخل النوافذ الحوارية (`In-Dialog Error UX`):** عرض أخطاء `409/422` داخل النافذة المفتوحة دون إغلاقها أو مسح مدخلات المستخدم، مع تعطيل زر الإرسال أثناء التنفيذ.
6. **سلامة حسابات التسوية:** اختيار حساب فروق الجرد والتسويات من الحسابات القابلة للترحيل فقط (`is_postable = true` ضمن نفس AE).

---

## 7. نظام التصميم وتجربة المستخدم لواجهة `React PWA`

- **الجمالية والهوية:** دقة تحريرية مالية هادئة (`Editorial Financial Precision`)، عربية `RTL` أصلية وتبديل فوري لـ `LTR` بالخصائص المنطقية (`ms-*`, `me-*`, `ps-*`, `pe-*`, `text-start`, `text-end`).
- **الطباعة:** `IBM Plex Sans Arabic` للواجهات والنصوص + `IBM Plex Mono` مع `font-variant-numeric: tabular-nums` لكافة المبالغ والكميات وأسعار الصرف والرموز.
- **الألوان وإمكانية الوصول (`WCAG 2.2 AA`):** وضع فاتح ووضع داكن؛ لون أساسي زمردي عميق (`Primary`)؛ عدم الاعتماد على اللون وحده لتمييز المدين/الدائن أو حالة السند (إشارة + أيقونة + نص)؛ أهداف لمس لا تقل عن `44x44px` (و`48dp` مرجعياً للجوال)؛ دعم كامل للوحة المفاتيح وقارئ الشاشة.
- **الاستجابة والتخطيط (`360px` إلى سطح المكتب العريض):** شريط سياق دائم يعرض `Workspace / Accounting Entity / Active Period / Site`، شريط جانبي قابل للطي على سطح المكتب وشريط تنقل سفلي متكيّف على الجوال، وتصفير كامل لذاكرة React/Query Cache فوراً عند تبديل الـ AE أو تسجيل الخروج.

---

## 8. بوابة القبول المزدوجة (`Q-12 / ADR-021`) وتصنيف الصدق التحقّقي

1. **البوابة الأولى (`READY FOR OWNER APPROVAL`):** تتحقق بتسليم المواصفة الموحدة وجدول القرارات (`CON-01..CON-15`) وتقرير التدقيق المستقل (`ANDROID_COMPLIANCE_AND_SECURITY_AUDIT_REPORT.md`).
2. **البوابة الثانية (`READY FOR MODULE IMPLEMENTATION`):** إلزامية قبل أول سطر تنفيذ لكل وحدة، وتشمل: ملفات SQL/Drizzle DDL + سياسات `ENABLE/FORCE RLS` + عقود Zod وOpenAPI + اختبارات `PostgreSQL NOBYPASSRLS` العدائية (على إصدار متوافق ومُختبَر فعلياً `16/17/18`) + اختبارات `22 Golden Vectors` + اختبارات الواجهة.
3. **وسوم الصدق الإلزامية:** `CODE PRESENT`, `BUILD VERIFIED`, `TEST VERIFIED`, `INTEGRATION VERIFIED`, `SECURITY VERIFIED`, `DEVICE VERIFIED`, `NOT VERIFIED`, `BLOCKED`, `HISTORICAL`, `PROHIBITED`, `DESIGN`. لا يجوز ادعاء أي وسم دون تشغيل فعلي على الحالة الدقيقة للمستودع.
