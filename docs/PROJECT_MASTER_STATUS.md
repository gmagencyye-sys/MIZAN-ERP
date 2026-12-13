# MIZAN ERP — سجل حالة المشروع والأدلة الموحّد (`Project Master Status & Evidence Ledger`)

- **معرّف الوثيقة:** `MIZAN-MASTER-STATUS-v1.0`
- **تاريخ التحديث:** `2026-12-13`
- **مساحة العمل المحلية المتحقّق منها قرائياً:** `/app/applet` (`LOCAL VERIFIED` عبر `os.getcwd()`).
- **هوية المستودع البعيد:** مجلد `.git` **غير موجود محلياً** (`os.path.exists(".git") == False`)؛ لذا فإن ربط المساحة بمستودع `gmagencyye-sys/MIZAN-ERP` مُثبَت وفق الوثائق وتعليمات المالك فقط (**`REMOTE REPO IDENTITY = NOT VERIFIED LOCALLY`**)، مع إبقاء `gmagencyye-sys/mizan-accounting-pwa` مستبعداً بالكامل وفق `CON-15`.
- **المراجع الموحّدة المرتبطة:** [`MIZAN_MASTER_SPEC_V2_0_UNIFIED.md`](./unified_spec/MIZAN_MASTER_SPEC_V2_0_UNIFIED.md) | [`MIZAN_REFERENCE_AUTHORITY_REGISTER.md`](./governance/MIZAN_REFERENCE_AUTHORITY_REGISTER.md) | [`MIZAN_REFERENCE_CONFLICT_REGISTER.md`](./governance/MIZAN_REFERENCE_CONFLICT_REGISTER.md) | [`MIZAN_UNIFIED_EXECUTION_PLAN.md`](./governance/MIZAN_UNIFIED_EXECUTION_PLAN.md)

---

## 1. معجم تصنيفات الصدق الدليلي المشدّد (مُلزِم في كل التقارير)

| الوسم الرسمي | المعنى الدقيق وغير القابل للتوسيع |
|---|---|
| `CODE PRESENT` | شفرة مصدرية أو ملف SQL أو ملف اختبار موجود فعلياً على القرص — **لا يثبت وحده نجاح البناء أو الاختبار أو التشغيل الحي**. |
| `STATIC FILE INSPECTED` | ملف JSON / OpenAPI / SQL / Kotlin فُحص برمجياً أو نصياً في هذه الجولة دون تشغيل محرك قواعد بيانات أو بناء جديد. |
| `PRIOR LOCAL ARTIFACT ON DISK` | ناتج محفوظ مسبقاً على القرص (مثل ملفات `JUnit XML` بطابع `2026-12-13T18:10..18:11Z`) — **لا يعني إعادة تشغيل الاختبارات في هذه الجولة الوثائقية**. |
| `EXECUTOR REPORT` | نتيجة موثّقة في تقرير سابق أعدّه المنفذ (`BATCH1..5_BUILD_AND_TEST_EVIDENCE.md`) — **لا تُعامل وحدها كإثبات مستقل**. |
| `LOCAL VERIFIED (CURRENT ROUND)` | فحص مباشر نُفذ فعلياً داخل `/app/applet` في هذه الجولة (مثل جرد الـ `54` ملفاً، حساب `SHA-256`، تدقيق `permissions.ts`، فحص الروابط). |
| `GITHUB CI VERIFIED` | تحقق مستقل عبر GitHub Actions / مراجعة Commit بعيد — **حالياً `NOT VERIFIED` لكل البنود من داخل هذه البيئة**. |
| `LIVE DB VERIFIED` | تطبيق فعلي للترحيلات والاختبارات على PostgreSQL / Cloud SQL حي خارجي — **حالياً `NOT VERIFIED` (`CON-06`)**. |
| `DEVICE VERIFIED` | تحقق عملي على جهاز أندرويد فيزيائي (كاميرا، منتقي جهات اتصال، طباعة حرارية، أوفلاين) — **حالياً `NOT VERIFIED`**. |
| `OPEN` / `BLOCKED` | بند غير محسوم أو مؤجّل بقرار مالك (لا يجوز إغلاقه وثائقياً). |
| `HISTORICAL` / `PROHIBITED` | وثيقة تاريخية محفوظة للقراءة فقط / إجراء محظور دون موافقة صريحة مستقلة. |

---

## 2. لوحة الأرقام التقنية المستخرجة مباشرة من الملفات الفعلية ومسارات أدلتها

> **تنبيه منهجي:** جميع القيم التالية استُخرجت برمجياً ومباشرة من الملفات الخام في `/app/applet` خلال هذه الجولة، مع تصحيح الفروقات التي وُجدت في تقارير سابقة.

| المكون / المؤشر | القيمة المثبتة من القرص | مسار الدليل المباشر | التصنيف المشدّد (محلياً) | `GitHub CI` / البيئة الحية |
|---|---|---|---|---|
| **مخطط Android `Room v8`** | `version = 8`، **`63`** جدولاً، `identityHash = a1d6dc6388c58bf16c170de1c4e3c6c3` | `app/schemas/com.example.data.local.MizanDatabase/8.json` (`sha256: c86a20fe1e0209d3de5582fa7a97c21136b11fbd731f81b393d4e3737f8dba2d`) | `STATIC FILE INSPECTED` | `NOT VERIFIED` |
| **مشغلات SQLite في Android** | **`15`** مشغلاً فريداً (`CREATE TRIGGER`) *(تصحيح لرقم `13` في وثائق قديمة)* | `app/src/main/java/com/example/data/local/MizanDatabase.kt` | `CODE PRESENT / STATIC SOURCE INSPECTION` | `NOT VERIFIED` |
| **ملفات ترحيل SQL (`backend-core`)** | **`7`** ملفات أمامية (`0001..0007`) | `backend-core/src/db/migrations/0001..0007*.sql` | `CODE PRESENT / STATIC SQL FILE` *(لا يثبت التطبيق على قاعدة حية)* | `LIVE DB = NOT VERIFIED` |
| **جداول SQL و`FORCE RLS`** | **`32`** `CREATE TABLE` (`10+9+6+6+1`)، منها **`24`** جدولاً بـ `ENABLE + FORCE RLS` (`23` في `0005` + `1` `media_assets` في `0007`) + **`8`** جداول عامة/عضويات/أدوار، و**`0`** أعمدة `FLOAT/REAL/DOUBLE` | `backend-core/src/db/migrations/0001..0007*.sql` | `CODE PRESENT / STATIC SQL INSPECTION` | `LIVE DB = NOT VERIFIED` |
| **عقد `OpenAPI 3.1.0`** | **`15`** مساراً / **`15`** عملية | `backend-core/openapi/mizan-v2.openapi.json` (`sha256: 63bbad58528a6f607bf91b043546970b09e5fb6c8c0d3aa30fe11eda03a04a9c`) | `STATIC FILE INSPECTED` | `NOT VERIFIED` |
| **مصفوفة الصلاحيات (`permissions.ts`)** | المعرّفة في `CORE_RESOURCE_ACTIONS`: **`184`** (`46` مورداً) ← المصدّرة `CANONICAL_PERMISSIONS_173` بعد `.slice(0, 173)`: **`173`** ← المفقودة بالقص: **`11`** ← الوسائط المنفصلة `MEDIA_PROFILE_PERMISSIONS`: **`3`** ← المجموع في `RECOGNIZED_PERMISSION_SET`: **`176`** | `backend-core/src/security/permissions.ts` + `backend-core/src/http/app.ts` + `backend-core/src/contracts/openapi-generator.ts` | **`CODE PRESENT / STATIC AUDIT DEFECT FOUND`** (`CONF-06 OPEN` — يسقط `11` صلاحية منها `ai.advisor.read` و`ai.scanner.extract`) | `NOT VERIFIED` |
| **اعتمادية `hono` في `backend-core`** | `"hono": "^4.7.6"` ضمن `dependencies` | `backend-core/package.json` | `CODE PRESENT` (`CONF-05 OPEN — COMPATIBILITY REVIEW NOTE`) | `NOT VERIFIED` |
| **تقارير `JUnit XML` لـ Android** | **`16`** ملف XML بإجمالي **`106`** اختباراً (`0` فشل / `0` خطأ / `0` تخطي)، طابعها الزمني `2026-12-13T18:10..18:11Z` | `app/build/test-results/testDebugUnitTest/TEST-*.xml` | **`PRIOR LOCAL ARTIFACT ON DISK (NOT RE-RUN IN THIS ROUND)`** | `GITHUB CI = NOT VERIFIED` / `DEVICE = NOT VERIFIED` |
| **ملفات اختبارات `backend-core`** | **`6`** ملفات في `test/` (`27` استدعاء `test()`) + **`1`** ملف في `test-pg/` (`7` استدعاءات `test()`) = **`34`** تعريف اختبار عبر **`7`** ملفات *(تصحيح لوصف `BATCH5`)* | `backend-core/test/*.test.ts` + `backend-core/test-pg/*.test.ts` | **`CODE PRESENT (NOT EXECUTED IN THIS ROUND)`**؛ نتائج `27/27` و`7/7` مسجّلة في `BATCH5` كـ **`EXECUTOR REPORT`** | `GITHUB CI = NOT VERIFIED` |
| **المتجهات المحاسبية الذهبية** | **`22`** متجهاً محاسبياً، `targetArchitecture = ADR-023` | `docs/v2_migration/GOLDEN_ACCOUNTING_VECTORS_22.json` (`sha256: a974e51193ad1c2694933458b189cf594a084751e01bc871d7b9839a18cc22a4`) | `STATIC FILE INSPECTED` (`UNCHANGED`) | `NOT VERIFIED` |
| **قواعد `Firestore` واختباراتها** | `firestore.rules` (`25,936` بايت) + `firestore.test.js` (`24,621` بايت) | `firestore.rules` (`sha256: 6702d3ae...`) + `firestore.test.js` (`sha256: 555347c8...`) | `CODE PRESENT` (`CONF-02 / AUD-08 OPEN`) | `NOT VERIFIED` |
| **جرد الوثائق المحلية قبل التوحيد** | **`54`** ملفاً قائماً مسبقاً (`51` محمياً + `3` محدّثة)، منها **`7`** خطط AI Studio سابقة و**`8`** أزواج مكررة ثنائياً (`0` متعذرة القراءة) | [`MIZAN_REFERENCE_AUTHORITY_REGISTER.md`](./governance/MIZAN_REFERENCE_AUTHORITY_REGISTER.md) | **`LOCAL VERIFIED (CURRENT ROUND)`** | `NOT VERIFIED` |

---

## 3. ملخص حالة المسارات والوحدات الكبرى

| المسار / القدرة | الحالة الحالية الدقيقة | الدليل / المرجع | الفجوة المتبقية |
|---|---|---|---|
| **تطبيق Android (`Kotlin/Compose + Room v8`)** | `CODE PRESENT` + `PRIOR LOCAL ARTIFACT ON DISK` (`16` XML / `106` اختباراً) | `app/` + `BATCH1..5_BUILD_AND_TEST_EVIDENCE.md` | مراجعة `Batch 5` على GitHub؛ اختبار جهاز فعلي (`DEVICE VERIFIED = NOT VERIFIED`)؛ إغلاق `AUD-08/09/10` |
| **النواة الخلفية (`backend-core`)** | `CODE PRESENT` (`7` ترحيلات، `32` جدولاً، `15` مسار OpenAPI، `34` تعريف اختبار) + `EXECUTOR REPORT` (`BATCH3..5`) | `backend-core/` | إصلاح `CONF-06 (PERM-SLICE)`، مراجعة `CONF-05 (HONO-COMPAT)`، وتطبيق حي على PostgreSQL/Cloud SQL (`CON-06`) |
| **منصة الويب المستقلة (`React + TS + Vite + PWA`)** | `DESIGN / NOT IMPLEMENTED IN MIZAN-ERP` | [`WEB_FULLSTACK_BOOTSTRAP_HANDOFF.md`](./v2_migration/WEB_FULLSTACK_BOOTSTRAP_HANDOFF.md) + [`MIZAN_UNIFIED_EXECUTION_PLAN.md`](./governance/MIZAN_UNIFIED_EXECUTION_PLAN.md) (`Batch 8`) | لم يُنشأ مشروع الويب داخل `/app/applet` بعد؛ مجدول بعد إغلاق `Batch 6` |
| **مزامنة Android `Cloud-Linked`** | `PARTIAL / FAIL-CLOSED` (`TD-02` مغلق محلياً؛ لا عميل REST سحابي بعد) | `SyncOutboxRepository.kt` + `CON-11` | ينتظر قرار إغلاق `TD-06` (`Batch 9`) |
| **المنظومة الوثائقية الموحدة** | **`LOCAL VERIFIED (CURRENT ROUND)`** (`8/8` مخرجات وثائقية، `0` تعديل كود/تاريخ) | `docs/governance/*`, `MIZAN_MASTER_SPEC_V2_0_UNIFIED.md`, `MASTER_CROSSWALK_AND_FEATURE_INVENTORY.md`, `README.md` | تنتظر المراجعة المستقلة من المالك بعد المزامنة |

---

## 4. ما لم يُتحقق منه بصدق (`NOT VERIFIED` — قائمة صريحة)

1. **GitHub البعيد و`GitHub Actions CI`:** غير متاحين للفحص من داخل `/app/applet` (`NO .git`, صفر أوامر `git`).
2. **الأجهزة الحقيقية (`DEVICE VERIFIED`):** لا يوجد جهاز أندرويد فعلي أو محاكي تفاعلي لاختبار الكاميرا أو منتقي جهات الاتصال أو الطباعة الحرارية `80mm` أو سيناريوهات انقطاع الشبكة الحية.
3. **قاعدة بيانات سحابية حية ونشر إنتاجي (`Cloud SQL / Cloud Run / GCS`):** محظور حالياً بموجب `CON-06`؛ ووجود ملفات `0001..0007.sql` لا يثبت تطبيقها على بيئة سحابية حية.
4. **إعادة تشغيل اختبارات Gradle و`backend-core` داخل هذه الجولة الوثائقية:** لم تُعد هذه الدفعة الوثائقية تشغيل البناء أو الاختبارات التنفيذية؛ وإنما وثّقت وجود الملفات والـ XML المحفوظة على القرص بأمانة.
5. **التفاصيل الفرعية المبتورة لـ `OD-2026-12-13-03` و`OD-2026-12-13-04`:** مصنفة `NOT VERIFIED` حتى يثبّت المالك نصها الكامل (`CONF-08`).

---

## 5. إقرار عدم الاعتماد الذاتي
هذا السجل أعدّه المنفذ البرمجي بناءً على الأدلة المحلية المقروءة داخل `/app/applet` فقط، **ولا يُعد اعتماداً نهائياً**؛ ويظل الاعتماد والقرار النهائي لمالك المشروع والمراجعة الهندسية المستقلة.
