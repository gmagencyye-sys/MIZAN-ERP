const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");

const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-mizanacc-702f625d-c89e-4208-8d92-9d77be99a84a";

let testEnv;

function pastDate() {
  return new Date(Date.now() - 2000);
}

before(async () => {
  const [host, portStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      host,
      port: parseInt(portStr, 10),
      rules: fs.readFileSync("firestore.rules", "utf8"),
    },
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

function dbFor(uid) {
  const ctx = uid ? testEnv.authenticatedContext(uid) : testEnv.unauthenticatedContext();
  return ctx.firestore({ databaseId: DATABASE_ID });
}

async function seedWorkspace(ownerDb, wsId = "ws-1", ts = pastDate()) {
  await assertSucceeds(
    ownerDb.collection("workspaces").doc(wsId).set({
      ownerUid: "owner-uid",
      companyLocalId: "co-1",
      legalNameAr: "شركة النور للتجارة",
      legalNameEn: "Al-Noor Trading",
      baseCurrencyCode: "YER",
      businessSize: "enterprise",
      enabledModulesCsv: "pos,commercial,inventory,reports",
      country: "YE",
      taxNumber: "",
      memberUids: ["owner-uid"],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  return ts;
}

test("unauthenticated users cannot read or write workspaces, profiles, or invites", async () => {
  const anonDb = dbFor(null);
  await assertFails(anonDb.collection("users").doc("u1").get());
  await assertFails(anonDb.collection("workspaces").doc("ws-1").get());
  await assertFails(anonDb.collection("invites").doc("ABC123").get());
});

test("owner can create user profile and workspace, while cross-user access is denied", async () => {
  const ownerDb = dbFor("owner-uid");
  const strangerDb = dbFor("stranger-uid");
  const ts = pastDate();

  await assertSucceeds(
    ownerDb.collection("users").doc("owner-uid").set({
      uid: "owner-uid",
      displayName: "أحمد المالك",
      email: "owner@example.com",
      activeWorkspaceId: "ws-1",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Updating profile while preserving createdAt succeeds; mutating createdAt fails
  await assertSucceeds(
    ownerDb.collection("users").doc("owner-uid").update({
      activeWorkspaceId: "ws-2",
      updatedAt: pastDate(),
    })
  );
  await assertFails(
    ownerDb.collection("users").doc("owner-uid").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: pastDate(),
    })
  );

  await assertFails(strangerDb.collection("users").doc("owner-uid").get());
  await seedWorkspace(ownerDb, "ws-1", ts);

  await assertSucceeds(
    ownerDb.collection("workspaces").where("memberUids", "array-contains", "owner-uid").get()
  );
  await assertFails(strangerDb.collection("workspaces").doc("ws-1").get());
});

test("journalEntries are strictly append-only (create allowed, update and delete denied)", async () => {
  const ownerDb = dbFor("owner-uid");
  const ts = await seedWorkspace(ownerDb, "ws-1");

  const entryRef = ownerDb.collection("workspaces").doc("ws-1").collection("journalEntries").doc("idem-001");
  await assertSucceeds(
    entryRef.set({
      workspaceId: "ws-1",
      companyId: "co-1",
      entryNumber: 1,
      displayNumber: "B01-D01-0001",
      entryDate: "2026-12-08",
      description: "رأس المال الافتتاحي",
      idempotencyKey: "idem-001",
      requestHash: "sha256-abc",
      reversalOfId: "",
      branchId: "br-1",
      createdByUid: "owner-uid",
      lines: [
        { lineNo: 1, accountId: "acc-1010", currencyCode: "YER", amountMinor: 100000, exchangeRate: "1.000000", baseAmountMinor: 100000, memo: "مدين" },
        { lineNo: 2, accountId: "acc-3010", currencyCode: "YER", amountMinor: -100000, exchangeRate: "1.000000", baseAmountMinor: -100000, memo: "دائن" },
      ],
      createdAt: ts,
    })
  );

  // Append-only enforcement: update and delete MUST fail even for owner!
  await assertFails(entryRef.update({ description: "محاولة تعديل" }));
  await assertFails(entryRef.delete());

  // Invalid single-line entry MUST fail
  await assertFails(
    ownerDb.collection("workspaces").doc("ws-1").collection("journalEntries").doc("idem-bad").set({
      workspaceId: "ws-1",
      companyId: "co-1",
      entryNumber: 2,
      entryDate: "2026-12-08",
      description: "قيد ناقص",
      idempotencyKey: "idem-bad",
      createdByUid: "owner-uid",
      lines: [{ lineNo: 1, accountId: "acc-1010", currencyCode: "YER", amountMinor: 5000 }],
      createdAt: ts,
    })
  );
});

test("ATTACK BLOCKED: uninvited stranger cannot self-join workspace or forge invite", async () => {
  const ownerDb = dbFor("owner-uid");
  const attackerDb = dbFor("attacker-uid");
  const ts = await seedWorkspace(ownerDb, "ws-1");

  // 1. Attacker cannot add themselves directly to workspace memberUids without a claimed invite
  await assertFails(
    attackerDb.collection("workspaces").doc("ws-1").update({
      memberUids: ["owner-uid", "attacker-uid"],
      updatedAt: pastDate(),
    })
  );

  // 2. Attacker cannot supply a fake invite code
  await assertFails(
    attackerDb.collection("workspaces").doc("ws-1").update({
      memberUids: ["owner-uid", "attacker-uid"],
      lastJoinedInviteCode: "FAKE99",
      updatedAt: pastDate(),
    })
  );

  // 3. Attacker cannot forge an invite targeting owner's workspace
  await assertFails(
    attackerDb.collection("invites").doc("HACK99").set({
      inviteCode: "HACK99",
      workspaceId: "ws-1",
      companyLocalId: "co-1",
      companyNameAr: "شركة النور",
      baseCurrencyCode: "YER",
      employeeNameAr: "مهاجم",
      role: "admin",
      branchId: "",
      ownerUid: "attacker-uid",
      status: "active",
      claimedByUid: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("invite-gated join blocks role self-escalation to admin/owner and immediately enforces suspension", async () => {
  const ownerDb = dbFor("owner-uid");
  const empDb = dbFor("emp-uid");
  const ts = await seedWorkspace(ownerDb, "ws-1");

  await assertSucceeds(
    ownerDb.collection("invites").doc("MZN429").set({
      inviteCode: "MZN429",
      workspaceId: "ws-1",
      companyLocalId: "co-1",
      companyNameAr: "شركة النور",
      baseCurrencyCode: "YER",
      employeeNameAr: "خالد الكاشير",
      role: "operator",
      branchId: "br-1",
      ownerUid: "owner-uid",
      status: "active",
      claimedByUid: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Employee looks up code & claims it
  await assertSucceeds(empDb.collection("invites").doc("MZN429").get());
  await assertSucceeds(
    empDb.collection("invites").doc("MZN429").update({
      status: "claimed",
      claimedByUid: "emp-uid",
      updatedAt: pastDate(),
    })
  );

  // Employee joins workspace memberUids WITH verified lastJoinedInviteCode
  await assertSucceeds(
    empDb.collection("workspaces").doc("ws-1").update({
      memberUids: ["owner-uid", "emp-uid"],
      lastJoinedInviteCode: "MZN429",
      updatedAt: pastDate(),
    })
  );

  // ATTACK BLOCKED: Employee cannot self-escalate to owner OR admin (invite role is 'operator')
  await assertFails(
    empDb.collection("workspaces").doc("ws-1").collection("members").doc("emp-uid").set({
      workspaceId: "ws-1",
      uid: "emp-uid",
      displayNameAr: "خالد",
      email: "emp@example.com",
      role: "owner",
      inviteCode: "MZN429",
      branchId: "br-1",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    empDb.collection("workspaces").doc("ws-1").collection("members").doc("emp-uid").set({
      workspaceId: "ws-1",
      uid: "emp-uid",
      displayNameAr: "خالد",
      email: "emp@example.com",
      role: "admin",
      inviteCode: "MZN429",
      branchId: "br-1",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Employee can create their exact invited 'operator' member record
  await assertSucceeds(
    empDb.collection("workspaces").doc("ws-1").collection("members").doc("emp-uid").set({
      workspaceId: "ws-1",
      uid: "emp-uid",
      displayNameAr: "خالد الكاشير",
      email: "emp@example.com",
      role: "operator",
      inviteCode: "MZN429",
      branchId: "br-1",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Active operator can create an invoice
  await assertSucceeds(
    empDb.collection("workspaces").doc("ws-1").collection("invoices").doc("inv-emp-1").set({
      workspaceId: "ws-1",
      companyId: "co-1",
      invoiceType: "sales",
      invoiceNumber: "INV-0001",
      currencyCode: "YER",
      totalMinor: 50000,
      paidMinor: 50000,
      status: "paid",
      idempotencyKey: "inv-emp-1",
      requestHash: "abc123",
      createdByUid: "emp-uid",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Owner suspends employee (active = false)
  await assertSucceeds(
    ownerDb.collection("workspaces").doc("ws-1").collection("members").doc("emp-uid").update({
      active: false,
      updatedAt: pastDate(),
    })
  );

  // ATTACK BLOCKED: Suspended employee immediately loses read & write access to all financial collections & workspace doc
  await assertFails(empDb.collection("workspaces").doc("ws-1").get());
  await assertFails(empDb.collection("workspaces").doc("ws-1").collection("invoices").doc("inv-emp-1").get());
  await assertFails(empDb.collection("workspaces").doc("ws-1").collection("journalEntries").get());
  await assertFails(
    empDb.collection("workspaces").doc("ws-1").collection("invoices").doc("inv-emp-2").set({
      workspaceId: "ws-1",
      companyId: "co-1",
      invoiceType: "sales",
      invoiceNumber: "INV-0002",
      currencyCode: "YER",
      totalMinor: 10000,
      paidMinor: 10000,
      status: "paid",
      idempotencyKey: "inv-emp-2",
      createdByUid: "emp-uid",
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("RBAC ENFORCED: active viewer is strictly read-only on journalEntries, invoices, branches, and rentals", async () => {
  const ownerDb = dbFor("owner-uid");
  const viewerDb = dbFor("viewer-uid");
  const ts = await seedWorkspace(ownerDb, "ws-rbac");

  // Invite viewer
  await assertSucceeds(
    ownerDb.collection("invites").doc("VWR777").set({
      inviteCode: "VWR777",
      workspaceId: "ws-rbac",
      companyLocalId: "co-1",
      companyNameAr: "شركة النور",
      baseCurrencyCode: "YER",
      employeeNameAr: "مراجع مالي",
      role: "viewer",
      branchId: "",
      ownerUid: "owner-uid",
      status: "active",
      claimedByUid: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    viewerDb.collection("invites").doc("VWR777").update({
      status: "claimed",
      claimedByUid: "viewer-uid",
      updatedAt: pastDate(),
    })
  );
  await assertSucceeds(
    viewerDb.collection("workspaces").doc("ws-rbac").update({
      memberUids: ["owner-uid", "viewer-uid"],
      lastJoinedInviteCode: "VWR777",
      updatedAt: pastDate(),
    })
  );
  await assertSucceeds(
    viewerDb.collection("workspaces").doc("ws-rbac").collection("members").doc("viewer-uid").set({
      workspaceId: "ws-rbac",
      uid: "viewer-uid",
      displayNameAr: "مراجع مالي",
      email: "viewer@example.com",
      role: "viewer",
      inviteCode: "VWR777",
      branchId: "",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Viewer CAN read financial collections
  await assertSucceeds(viewerDb.collection("workspaces").doc("ws-rbac").collection("journalEntries").get());
  await assertSucceeds(viewerDb.collection("workspaces").doc("ws-rbac").collection("invoices").get());

  // Viewer CANNOT write journal entries, invoices, branches, or rental assets
  await assertFails(
    viewerDb.collection("workspaces").doc("ws-rbac").collection("journalEntries").doc("je-v1").set({
      workspaceId: "ws-rbac",
      companyId: "co-1",
      entryNumber: 1,
      entryDate: "2026-12-08",
      description: "قيد مرفوض للمراجع",
      idempotencyKey: "je-v1",
      createdByUid: "viewer-uid",
      lines: [
        { lineNo: 1, accountId: "a1", currencyCode: "YER", amountMinor: 100, exchangeRate: "1.000000", baseAmountMinor: 100, memo: "" },
        { lineNo: 2, accountId: "a2", currencyCode: "YER", amountMinor: -100, exchangeRate: "1.000000", baseAmountMinor: -100, memo: "" },
      ],
      createdAt: ts,
    })
  );
  await assertFails(
    viewerDb.collection("workspaces").doc("ws-rbac").collection("invoices").doc("inv-v1").set({
      workspaceId: "ws-rbac",
      companyId: "co-1",
      invoiceType: "sales",
      invoiceNumber: "INV-V1",
      currencyCode: "YER",
      totalMinor: 500,
      paidMinor: 0,
      status: "posted",
      idempotencyKey: "inv-v1",
      createdByUid: "viewer-uid",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    viewerDb.collection("workspaces").doc("ws-rbac").collection("branches").doc("br-v1").set({
      workspaceId: "ws-rbac",
      companyId: "co-1",
      code: "B02",
      nameAr: "فرع غير مخول",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    viewerDb.collection("workspaces").doc("ws-rbac").collection("rentalAssets").doc("ra-v1").set({
      workspaceId: "ws-rbac",
      code: "CAR-V1",
      nameAr: "سيارة",
      purchaseCostMinor: 100000,
      status: "available",
      createdAt: ts,
    })
  );
});

test("v3.0 subscription is read-only and quotaUsage enforces monotonic counters + capped ad bonuses", async () => {
  const ownerDb = dbFor("owner-uid");
  const strangerDb = dbFor("stranger-uid");
  const ts = await seedWorkspace(ownerDb, "ws-sub");

  const subRef = ownerDb.collection("workspaces").doc("ws-sub").collection("subscription").doc("current");
  await assertFails(
    subRef.set({
      planTier: "business_annual",
      expiryDateIso: "2030-12-31",
      updatedAt: ts,
    })
  );
  await assertSucceeds(subRef.get());
  await assertFails(
    strangerDb.collection("workspaces").doc("ws-sub").collection("subscription").doc("current").get()
  );

  const quotaRef = ownerDb.collection("workspaces").doc("ws-sub").collection("quotaUsage").doc("2026-12");
  // ATTACK BLOCKED: inflating bonusOpsFromAds on create MUST fail
  await assertFails(
    quotaRef.set({
      periodKey: "2026-12",
      opsUsed: 0,
      pdfUsed: 0,
      aiScansUsed: 0,
      aiAdvisorUsed: 0,
      bonusOpsFromAds: 99999,
      updatedAt: ts,
    })
  );

  // Valid create + monotonic update + valid ad bonus (+5)
  await assertSucceeds(
    quotaRef.set({
      periodKey: "2026-12",
      opsUsed: 5,
      pdfUsed: 2,
      aiScansUsed: 1,
      aiAdvisorUsed: 1,
      bonusOpsFromAds: 0,
      bonusPdfFromAds: 0,
      bonusCatalogFromAds: 0,
      bonusRentalContractsFromAds: 0,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    quotaRef.update({
      opsUsed: 8,
      pdfUsed: 3,
      aiScansUsed: 1,
      aiAdvisorUsed: 2,
      bonusOpsFromAds: 5,
      updatedAt: pastDate(),
    })
  );
  // ATTACK BLOCKED: huge bonus jump (+500) in one update MUST fail
  await assertFails(
    quotaRef.update({
      opsUsed: 8,
      pdfUsed: 3,
      aiScansUsed: 1,
      aiAdvisorUsed: 2,
      bonusOpsFromAds: 505,
      updatedAt: pastDate(),
    })
  );
  // ATTACK BLOCKED: decrementing opsUsed MUST fail
  await assertFails(
    quotaRef.update({
      opsUsed: 0,
      pdfUsed: 3,
      aiScansUsed: 1,
      aiAdvisorUsed: 2,
      updatedAt: pastDate(),
    })
  );
  // Deleting quota doc MUST fail
  await assertFails(quotaRef.delete());
});

test("branches preserve immutable createdAt on update and reject createdAt overwrite", async () => {
  const ownerDb = dbFor("owner-uid");
  const ts = await seedWorkspace(ownerDb, "ws-br");
  const brRef = ownerDb.collection("workspaces").doc("ws-br").collection("branches").doc("br-1");

  await assertSucceeds(
    brRef.set({
      workspaceId: "ws-br",
      companyId: "co-1",
      code: "B01",
      nameAr: "الفرع الرئيسي",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  // Update preserving createdAt succeeds
  await assertSucceeds(
    brRef.update({
      nameAr: "الفرع الرئيسي - محدث",
      updatedAt: pastDate(),
    })
  );
  // Overwriting createdAt fails
  await assertFails(
    brRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: pastDate(),
    })
  );
});

test("v3.0 rental collections enforce workspace isolation, integer amounts, and append-only maintenance logs", async () => {
  const ownerDb = dbFor("owner-uid");
  const strangerDb = dbFor("stranger-uid");
  const ts = await seedWorkspace(ownerDb, "ws-rent");

  const assetRef = ownerDb.collection("workspaces").doc("ws-rent").collection("rentalAssets").doc("asset-1");
  await assertSucceeds(
    assetRef.set({
      workspaceId: "ws-rent",
      code: "CAR-01",
      nameAr: "تويوتا هايلكس 2025",
      purchaseCostMinor: 12000000,
      status: "available",
      createdAt: ts,
    })
  );
  await assertFails(assetRef.delete());
  await assertFails(strangerDb.collection("workspaces").doc("ws-rent").collection("rentalAssets").doc("asset-1").get());

  const contractRef = ownerDb.collection("workspaces").doc("ws-rent").collection("rentalContracts").doc("cnt-1");
  await assertSucceeds(
    contractRef.set({
      workspaceId: "ws-rent",
      contractNumber: "LTO-2026-001",
      contractType: "lease_to_own",
      rateOrTotalMinor: 15000000,
      status: "active",
      createdAt: ts,
    })
  );
  await assertFails(contractRef.delete());

  const maintRef = ownerDb.collection("workspaces").doc("ws-rent").collection("rentalMaintenanceLogs").doc("m-1");
  await assertSucceeds(
    maintRef.set({
      workspaceId: "ws-rent",
      assetId: "asset-1",
      category: "service",
      costMinor: 45000,
      createdAt: ts,
    })
  );
  await assertFails(maintRef.update({ costMinor: 1000 }));
  await assertFails(maintRef.delete());
});

test("v3.0 beta_feedback is create-only for authenticated users with zero cross-user read or tamper", async () => {
  const userDb = dbFor("beta-user-1");
  const otherDb = dbFor("beta-user-2");
  const anonDb = dbFor(null);
  const ts = pastDate();

  const fbRef = userDb.collection("beta_feedback").doc("fb-001");
  await assertSucceeds(
    fbRef.set({
      uid: "beta-user-1",
      category: "feature",
      message: "إضافة تقارير إيجار منتهي بالتمليك ممتازة جداً",
      appVersion: "3.0.0",
      uiMode: "merchant_simple",
      screenName: "SupportFeedbackScreen",
      createdAt: ts,
    })
  );

  await assertFails(
    anonDb.collection("beta_feedback").doc("fb-anon").set({
      uid: "anon",
      category: "bug",
      message: "unauthenticated attempt",
      appVersion: "3.0.0",
      createdAt: ts,
    })
  );
  await assertFails(
    userDb.collection("beta_feedback").doc("fb-spoof").set({
      uid: "beta-user-2",
      category: "bug",
      message: "spoofed uid attempt",
      appVersion: "3.0.0",
      createdAt: ts,
    })
  );

  await assertFails(fbRef.get());
  await assertFails(otherDb.collection("beta_feedback").doc("fb-001").get());
  await assertFails(fbRef.update({ message: "tampered" }));
  await assertFails(fbRef.delete());
});

test("v3.2 vouchers subcollection is strictly append-only with positive integer amounts and RBAC", async () => {
  const ownerDb = dbFor("owner-uid");
  const strangerDb = dbFor("stranger-uid");
  const ts = await seedWorkspace(ownerDb, "ws-vch");

  const vRef = ownerDb.collection("workspaces").doc("ws-vch").collection("vouchers").doc("vch-fx-1");
  await assertSucceeds(
    vRef.set({
      workspaceId: "ws-vch",
      companyId: "co-1",
      voucherType: "transfer",
      voucherNumber: "TR-0001",
      voucherDate: "2026-12-10",
      currencyCode: "USD",
      amountMinor: 10000,
      targetCurrencyCode: "SAR",
      targetAmountMinor: 37500,
      feeMinor: 200,
      description: "Quick FX exchange USD -> SAR",
      idempotencyKey: "fx-vch-1",
      requestHash: "sha256-fx-1",
      createdByUid: "owner-uid",
      createdAt: ts,
    })
  );

  // Append-only: update and delete MUST fail
  await assertFails(vRef.update({ amountMinor: 99999 }));
  await assertFails(vRef.delete());

  // Stranger read/write MUST fail
  await assertFails(strangerDb.collection("workspaces").doc("ws-vch").collection("vouchers").doc("vch-fx-1").get());

  // Zero or negative amount MUST fail
  await assertFails(
    ownerDb.collection("workspaces").doc("ws-vch").collection("vouchers").doc("vch-zero").set({
      workspaceId: "ws-vch",
      companyId: "co-1",
      voucherType: "receipt",
      voucherNumber: "RC-0001",
      voucherDate: "2026-12-10",
      currencyCode: "YER",
      amountMinor: 0,
      idempotencyKey: "vch-zero",
      createdByUid: "owner-uid",
      createdAt: ts,
    })
  );

  // Spoofed createdByUid MUST fail
  await assertFails(
    ownerDb.collection("workspaces").doc("ws-vch").collection("vouchers").doc("vch-spoof").set({
      workspaceId: "ws-vch",
      companyId: "co-1",
      voucherType: "payment",
      voucherNumber: "PY-0001",
      voucherDate: "2026-12-10",
      currencyCode: "YER",
      amountMinor: 5000,
      idempotencyKey: "vch-spoof",
      createdByUid: "other-uid",
      createdAt: ts,
    })
  );
});

test("v3.2 invoices enforce paidMinor <= totalMinor and immutable header fields on update", async () => {
  const ownerDb = dbFor("owner-uid");
  const ts = await seedWorkspace(ownerDb, "ws-inv-hard");
  const invRef = ownerDb.collection("workspaces").doc("ws-inv-hard").collection("invoices").doc("inv-h1");

  // Overpaid invoice creation MUST fail
  await assertFails(
    invRef.set({
      workspaceId: "ws-inv-hard",
      companyId: "co-1",
      invoiceType: "sales",
      invoiceNumber: "SI-0001",
      currencyCode: "YER",
      totalMinor: 10000,
      paidMinor: 15000,
      status: "paid",
      idempotencyKey: "inv-h1",
      createdByUid: "owner-uid",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Valid partially paid invoice succeeds
  await assertSucceeds(
    invRef.set({
      workspaceId: "ws-inv-hard",
      companyId: "co-1",
      invoiceType: "sales",
      invoiceNumber: "SI-0001",
      currencyCode: "YER",
      totalMinor: 10000,
      paidMinor: 4000,
      status: "partially_paid",
      idempotencyKey: "inv-h1",
      createdByUid: "owner-uid",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Advancing payment to full settlement succeeds
  await assertSucceeds(
    invRef.update({
      paidMinor: 10000,
      status: "paid",
      updatedAt: pastDate(),
    })
  );

  // ATTACK BLOCKED: Mutating immutable invoiceNumber or rolling back paidMinor MUST fail
  await assertFails(
    invRef.update({
      invoiceNumber: "SI-9999",
      updatedAt: pastDate(),
    })
  );
  await assertFails(
    invRef.update({
      paidMinor: 0,
      status: "posted",
      updatedAt: pastDate(),
    })
  );
});

test("v3.2 auditLogs require valid schema and actorUid == auth.uid and stay append-only", async () => {
  const ownerDb = dbFor("owner-uid");
  const ts = await seedWorkspace(ownerDb, "ws-aud");
  const logRef = ownerDb.collection("workspaces").doc("ws-aud").collection("auditLogs").doc("aud-1");

  await assertSucceeds(
    logRef.set({
      actorUid: "owner-uid",
      action: "POST_FX_EXCHANGE",
      entityTable: "vouchers",
      entityId: "vch-1",
      summary: "USD -> SAR exchange posted",
      createdAt: ts,
    })
  );

  // Missing required fields MUST fail
  await assertFails(
    ownerDb.collection("workspaces").doc("ws-aud").collection("auditLogs").doc("aud-bad").set({
      actorUid: "owner-uid",
      createdAt: ts,
    })
  );

  // Tampering or deleting audit log MUST fail
  await assertFails(logRef.update({ summary: "altered" }));
  await assertFails(logRef.delete());
});

