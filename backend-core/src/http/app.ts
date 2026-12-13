import { randomUUID } from "node:crypto";
import { Hono } from "hono";
import type { Context } from "hono";
import {
  AccountingConstraintError,
  MoneyOverflowError,
  buildExactReversalLines,
  computeLineGrossMinor,
  computeTaxMinor,
  convertMinorToBase,
  normalizeExchangeRate,
  parseBigIntMinorString,
  safeAdd,
  safeSubtract,
  validateDoubleEntryPostings,
  type ValidatedPostingLine,
} from "../accounting/money-engine.js";
import {
  assertNoSpoofedAttributionFields,
  buildServerDocumentAttribution,
  SystemUtcClock,
  type DocumentAttribution,
  type ServerClock,
} from "../contracts/attribution.js";
import {
  assertIdempotencyHashMatches,
  computeCanonicalRequestHash,
  REQUEST_HASH_VERSION,
} from "../contracts/canonical-hash.js";
import { createCommandEnvelopeSchema } from "../contracts/command-envelope.js";
import {
  AiFinancialAdvisorPayloadSchema,
  AiInvoiceDraftExtractPayloadSchema,
  AppendExchangeRatePayloadSchema,
  CreateSalesInvoicePayloadSchema,
  ExchangeRateOutputSchema,
  JournalEntryOutputSchema,
  PostJournalEntryPayloadSchema,
  ReverseJournalEntryPayloadSchema,
  SalesInvoiceOutputSchema,
} from "../contracts/domain-schemas.js";
import {
  buildErrorResponseEnvelope,
  MizanApiError,
  type ResponseMeta,
} from "../contracts/error-catalog.js";
import { buildMizanOpenApi31Document } from "../contracts/openapi-generator.js";
import { assertAiNeverAutoPosts, sanitizeForServerAi } from "../security/ai-privacy-sanitizer.js";
import { assertPermission, projectSensitiveFields } from "../security/permissions.js";
import {
  authenticateAndResolveContext,
  type MembershipStore,
  type TokenVerifier,
} from "../security/trusted-context.js";

/**
 * MIZAN ERP — Runtime-Agnostic Unified Hono Backend Core (ADR-023)
 *
 * Decoupled from Node HTTP server / Cloudflare Workers adapters.
 * Batch 3 exercises all contracts, RBAC, anti-spoofing, idempotency, BigInt accounting,
 * and Append-Only guarantees via a clean Repository Port (PostgreSQL Drizzle adapter in Batch 4).
 */

export interface StoredExchangeRate {
  readonly id: string;
  readonly accountingEntityId: string;
  readonly fromCurrency: string;
  readonly toCurrency: string;
  readonly effectiveDate: string;
  readonly rate: string;
  readonly source: string;
  readonly revision: number;
  readonly supersedesId: string | null;
  readonly attribution: DocumentAttribution;
}

export interface StoredFiscalPeriod {
  readonly id: string;
  readonly accountingEntityId: string;
  readonly status: "open" | "closing" | "closed" | "locked";
  readonly startDate: string;
  readonly endDate: string;
}

export interface StoredAccount {
  readonly id: string;
  readonly accountingEntityId: string;
  readonly currencyCode: string;
  readonly currencyMinorUnitScale: number;
  readonly isPostable: boolean;
  readonly isFxPosition: boolean;
}

export interface StoredJournalEntry {
  readonly id: string;
  readonly accountingEntityId: string;
  readonly documentNumber: string;
  readonly entryNumber: number;
  readonly fiscalPeriodId: string;
  readonly entryDate: string;
  readonly description: string;
  readonly reversalOfId: string | null;
  readonly lines: readonly (ValidatedPostingLine & { readonly lineNo: number; readonly memo: string })[];
  readonly attribution: DocumentAttribution;
}

export interface StoredIdempotencyRecord {
  readonly accountingEntityId: string;
  readonly key: string;
  readonly requestHash: string;
  readonly requestHashVersion: number;
  readonly resourceId: string;
  readonly responseBody: Record<string, unknown>;
}

export interface BackendCoreRepository {
  readonly baseCurrencyCodeByEntity: Map<string, { readonly code: string; readonly minorUnitScale: number }>;
  readonly periods: Map<string, StoredFiscalPeriod>;
  readonly accounts: Map<string, StoredAccount>;
  readonly exchangeRates: StoredExchangeRate[];
  readonly journalEntries: Map<string, StoredJournalEntry>;
  readonly reversalsByOriginalId: Map<string, string>;
  readonly idempotencyRecords: Map<string, StoredIdempotencyRecord>;
  readonly salesInvoices: Map<string, Record<string, unknown>>;
  nextSequenceNumber(accountingEntityId: string, seriesCode: string, siteCode: string | null): number;
}

export function createInMemoryCoreRepository(): BackendCoreRepository {
  const counters = new Map<string, number>();
  return {
    baseCurrencyCodeByEntity: new Map(),
    periods: new Map(),
    accounts: new Map(),
    exchangeRates: [],
    journalEntries: new Map(),
    reversalsByOriginalId: new Map(),
    idempotencyRecords: new Map(),
    salesInvoices: new Map(),
    nextSequenceNumber(accountingEntityId: string, seriesCode: string, siteCode: string | null): number {
      const k = `${accountingEntityId}|${siteCode ?? "GLOBAL"}|${seriesCode}`;
      const next = (counters.get(k) ?? 0) + 1;
      counters.set(k, next);
      return next;
    },
  };
}

export interface MizanBackendDeps {
  readonly tokenVerifier: TokenVerifier;
  readonly membershipStore: MembershipStore;
  readonly repo: BackendCoreRepository;
  readonly clock?: ServerClock;
  readonly allowedOrigins?: readonly string[];
}

function buildMeta(c: Context): ResponseMeta {
  const reqId = c.req.header("X-Request-Id")?.trim() || `req_${randomUUID()}`;
  const corrId = c.req.header("X-Correlation-Id")?.trim() || `corr_${randomUUID()}`;
  return {
    correlation_id: corrId,
    trace_id: `trace_${randomUUID().replace(/-/g, "").slice(0, 16)}`,
    request_id: reqId,
  };
}

function requireIdempotencyKeyHeader(c: Context): string {
  const key = c.req.header("Idempotency-Key")?.trim() ?? "";
  if (key.length < 8 || key.length > 128) {
    throw new MizanApiError(
      "VALIDATION_FAILED",
      "Header 'Idempotency-Key' is required and must be 8..128 characters.",
      {
        field_errors: [
          {
            path: "header.Idempotency-Key",
            code: "INVALID_IDEMPOTENCY_KEY",
            message: "Provide a unique Idempotency-Key header (8..128 chars).",
          },
        ],
      }
    );
  }
  return key;
}

function formatDocumentNumber(seriesCode: string, siteCode: string | null, seq: number): string {
  const sitePart = siteCode ? `${siteCode}-` : "";
  return `${seriesCode}-${sitePart}${String(seq).padStart(6, "0")}`;
}

export function createMizanBackendApp(deps: MizanBackendDeps): Hono {
  const app = new Hono();
  const clock = deps.clock ?? SystemUtcClock;

  // Strict origin handling — NEVER wildcard CORS on authenticated endpoints
  app.use("/api/v1/*", async (c, next) => {
    const origin = c.req.header("Origin");
    if (origin && deps.allowedOrigins && deps.allowedOrigins.includes(origin)) {
      c.header("Access-Control-Allow-Origin", origin);
      c.header("Vary", "Origin");
    }
    c.header("X-Content-Type-Options", "nosniff");
    c.header("Cache-Control", "no-store");
    await next();
  });

  app.onError((err, c) => {
    const meta = buildMeta(c);
    if (err instanceof MizanApiError) {
      return c.json(buildErrorResponseEnvelope({ error: err, meta }), err.httpStatus);
    }
    if (err instanceof AccountingConstraintError) {
      const mapped = new MizanApiError(err.apiCode, err.message, { sqlstate: err.sqlState });
      return c.json(buildErrorResponseEnvelope({ error: mapped, meta }), mapped.httpStatus);
    }
    if (err instanceof MoneyOverflowError) {
      const mapped = new MizanApiError("VALIDATION_FAILED", err.message, { code: err.code });
      return c.json(buildErrorResponseEnvelope({ error: mapped, meta }), mapped.httpStatus);
    }
    const internal = new MizanApiError(
      "INTERNAL",
      "An unexpected internal error occurred.",
      { correlation_id: meta.correlation_id }
    );
    return c.json(buildErrorResponseEnvelope({ error: internal, meta }), 500);
  });

  // Liveness & OpenAPI 3.1
  app.get("/api/v1/health", (c) =>
    c.json({ ok: true, service: "mizan-backend-core", architecture: "ADR-023", utc: clock.nowUtcIso() }, 200)
  );

  app.get("/api/v1/openapi.json", (c) => c.json(buildMizanOpenApi31Document(), 200));

  // Idempotency recovery endpoint
  app.get("/api/v1/entities/:aeId/idempotency/:key", async (c) => {
    const aeId = c.req.param("aeId");
    const key = c.req.param("key");
    const meta = buildMeta(c);

    await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });

    const record = deps.repo.idempotencyRecords.get(`${aeId}|${key}`);
    if (!record) {
      throw new MizanApiError("NOT_FOUND_OR_FORBIDDEN", "Idempotency record not found.", {
        resource_type: "idempotency_record",
      });
    }
    return c.json({ ok: true, idempotency_key: key, record: record.responseBody, meta }, 200);
  });

  // --- Exchange Rates (AUD-04: STRICT APPEND-ONLY) ---
  app.post("/api/v1/entities/:aeId/exchange-rates", async (c) => {
    const aeId = c.req.param("aeId");
    const meta = buildMeta(c);
    const idemKey = requireIdempotencyKeyHeader(c);
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);

    const parsed = createCommandEnvelopeSchema(AppendExchangeRatePayloadSchema).safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid exchange rate command envelope.", {
        field_errors: parsed.error.issues.map((i) => ({
          path: i.path.join("."),
          code: i.code,
          message: i.message,
        })),
      });
    }
    const env = parsed.data;

    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "exchange_rate.append");

    const { requestHash } = computeCanonicalRequestHash({
      method: "POST",
      path: `/api/v1/entities/${aeId}/exchange-rates`,
      accountingEntityId: aeId,
      payload: env.payload,
      ...(env.expected_version !== undefined ? { expectedVersion: env.expected_version } : {}),
    });

    const idemComposite = `${aeId}|${idemKey}`;
    const existingIdem = deps.repo.idempotencyRecords.get(idemComposite);
    if (existingIdem) {
      assertIdempotencyHashMatches({
        storedHash: existingIdem.requestHash,
        incomingHash: requestHash,
        requestHashVersion: existingIdem.requestHashVersion,
      });
      return c.json(existingIdem.responseBody, 200);
    }

    const normalizedRate = normalizeExchangeRate(env.payload.rate);
    const matchingPrior = deps.repo.exchangeRates
      .filter(
        (r) =>
          r.accountingEntityId === aeId &&
          r.fromCurrency === env.payload.from_currency &&
          r.toCurrency === env.payload.to_currency
      )
      .sort((a, b) => b.revision - a.revision);
    const latest = matchingPrior[0] ?? null;
    const nextRevision = (latest?.revision ?? 0) + 1;
    const rateId = randomUUID();
    const seq = deps.repo.nextSequenceNumber(aeId, "FXR", ctx.entity.site_code);
    const docNum = formatDocumentNumber("FXR", ctx.entity.site_code, seq);

    const attribution = buildServerDocumentAttribution({
      documentNumber: docNum,
      entity: ctx.entity,
      actor: ctx.actor,
      nowUtcIso: clock.nowUtcIso(),
    });

    const stored: StoredExchangeRate = {
      id: rateId,
      accountingEntityId: aeId,
      fromCurrency: env.payload.from_currency,
      toCurrency: env.payload.to_currency,
      effectiveDate: env.payload.effective_date,
      rate: normalizedRate,
      source: env.payload.source,
      revision: nextRevision,
      supersedesId: latest?.id ?? null,
      attribution,
    };
    deps.repo.exchangeRates.push(stored);

    const data = ExchangeRateOutputSchema.parse({
      id: stored.id,
      from_currency: stored.fromCurrency,
      to_currency: stored.toCurrency,
      effective_date: stored.effectiveDate,
      rate: stored.rate,
      source: stored.source,
      revision: stored.revision,
      supersedes_id: stored.supersedesId,
      attribution: stored.attribution,
    });

    const responseBody = {
      ok: true as const,
      command_id: env.command_id,
      resource_id: stored.id,
      result_version: stored.revision,
      operation_state: "SERVER_ACCEPTED" as const,
      attribution,
      data,
      effects: [{ type: "exchange_rate.appended", resource_id: stored.id }],
      meta,
    };

    deps.repo.idempotencyRecords.set(idemComposite, {
      accountingEntityId: aeId,
      key: idemKey,
      requestHash,
      requestHashVersion: REQUEST_HASH_VERSION,
      resourceId: stored.id,
      responseBody,
    });

    return c.json(responseBody, 201);
  });

  // Explicit fail-closed rejection for any attempt to mutate/delete exchange_rates (AUD-04)
  const rejectExchangeRateMutation = () => {
    throw new MizanApiError(
      "CONFLICT",
      "APPEND_ONLY_VIOLATION: exchange_rates cannot be updated or deleted; append a new revision instead.",
      { conflict_reason: "APPEND_ONLY_VIOLATION" }
    );
  };
  app.put("/api/v1/entities/:aeId/exchange-rates/:rateId", rejectExchangeRateMutation);
  app.patch("/api/v1/entities/:aeId/exchange-rates/:rateId", rejectExchangeRateMutation);
  app.delete("/api/v1/entities/:aeId/exchange-rates/:rateId", rejectExchangeRateMutation);

  // --- Journal Entries (Double-Entry Append-Only + TD-06 Draft Boundary + Owner Decision 3 Attribution) ---
  app.post("/api/v1/entities/:aeId/journal-entries", async (c) => {
    const aeId = c.req.param("aeId");
    const meta = buildMeta(c);
    const idemKey = requireIdempotencyKeyHeader(c);
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);

    const parsed = createCommandEnvelopeSchema(PostJournalEntryPayloadSchema).safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid journal entry command envelope.", {
        field_errors: parsed.error.issues.map((i) => ({
          path: i.path.join("."),
          code: i.code,
          message: i.message,
        })),
      });
    }
    const env = parsed.data;

    // Owner Decision 2 (TD-06): Offline local drafts CANNOT post directly as CLOUD_POSTED
    if (env.execution_mode === "CLOUD_LINKED_LOCAL_DRAFT") {
      throw new MizanApiError(
        "CONFLICT",
        "TD-06 Policy: Offline local drafts cannot be auto-posted as committed journal entries before ratified sync verification.",
        { conflict_reason: "OFFLINE_DRAFT_AUTO_POST_FORBIDDEN" }
      );
    }

    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      ...(env.payload.site_id !== undefined ? { siteId: env.payload.site_id } : {}),
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "journal_entry.post");

    const { requestHash } = computeCanonicalRequestHash({
      method: "POST",
      path: `/api/v1/entities/${aeId}/journal-entries`,
      accountingEntityId: aeId,
      payload: env.payload,
      ...(env.expected_version !== undefined ? { expectedVersion: env.expected_version } : {}),
    });

    const idemComposite = `${aeId}|${idemKey}`;
    const existingIdem = deps.repo.idempotencyRecords.get(idemComposite);
    if (existingIdem) {
      assertIdempotencyHashMatches({
        storedHash: existingIdem.requestHash,
        incomingHash: requestHash,
        requestHashVersion: existingIdem.requestHashVersion,
      });
      const replayedData = {
        ...(existingIdem.responseBody["data"] as Record<string, unknown>),
        replayed: true,
      };
      return c.json({ ...existingIdem.responseBody, data: replayedData }, 200);
    }

    const baseCurrency = deps.repo.baseCurrencyCodeByEntity.get(aeId);
    if (!baseCurrency) {
      throw new MizanApiError("CONFLICT", "Accounting entity base currency is not configured.", {
        conflict_reason: "BASE_CURRENCY_UNSET",
      });
    }

    const period = deps.repo.periods.get(env.payload.fiscal_period_id);
    if (!period || period.accountingEntityId !== aeId) {
      throw new MizanApiError("NOT_FOUND_OR_FORBIDDEN", "Fiscal period not found in entity.", {
        resource_type: "fiscal_period",
      });
    }
    if (period.status !== "open") {
      throw new MizanApiError(
        "PERIOD_CLOSED",
        `Cannot post to fiscal period in status '${period.status}'.`,
        {
          period_id: period.id,
          period_status: period.status,
          accounting_date: env.payload.entry_date,
        }
      );
    }
    if (env.payload.entry_date < period.startDate || env.payload.entry_date > period.endDate) {
      throw new MizanApiError(
        "PERIOD_CLOSED",
        `Entry date ${env.payload.entry_date} falls outside fiscal period ${period.startDate}..${period.endDate}.`,
        {
          period_id: period.id,
          period_status: period.status,
          accounting_date: env.payload.entry_date,
        }
      );
    }

    const normalizedLines: (ValidatedPostingLine & { readonly lineNo: number; readonly memo: string })[] =
      env.payload.lines.map((line, index) => {
        const account = deps.repo.accounts.get(line.account_id);
        if (!account || account.accountingEntityId !== aeId) {
          throw new MizanApiError("NOT_FOUND_OR_FORBIDDEN", `Account ${line.account_id} not found in entity.`, {
            resource_type: "ledger_account",
          });
        }
        if (!account.isPostable) {
          throw new MizanApiError("VALIDATION_FAILED", `Account ${line.account_id} is not postable.`, {
            field_errors: [{ path: `payload.lines[${index}].account_id`, code: "NON_POSTABLE_ACCOUNT", message: "Group/header account cannot be posted to." }],
          });
        }
        if (account.currencyCode !== line.currency_code) {
          throw new MizanApiError(
            "VALIDATION_FAILED",
            `Line ${index + 1}: account currency (${account.currencyCode}) does not match line currency (${line.currency_code}).`
          );
        }
        const amountMinor = parseBigIntMinorString(line.amount_minor, `lines[${index}].amount_minor`);
        const rate = normalizeExchangeRate(line.exchange_rate);
        const baseAmountMinor = convertMinorToBase(
          amountMinor,
          rate,
          account.currencyMinorUnitScale,
          baseCurrency.minorUnitScale
        );
        return {
          lineNo: index + 1,
          accountId: account.id,
          currencyCode: line.currency_code,
          amountMinor,
          exchangeRate: rate,
          baseAmountMinor,
          isFxPosition: account.isFxPosition,
          memo: line.memo?.trim() ?? "",
        };
      });

    validateDoubleEntryPostings(baseCurrency.code, normalizedLines);

    const entryId = randomUUID();
    const seq = deps.repo.nextSequenceNumber(aeId, "JE", ctx.entity.site_code);
    const docNum = formatDocumentNumber("JE", ctx.entity.site_code, seq);
    const attribution = buildServerDocumentAttribution({
      documentNumber: docNum,
      entity: ctx.entity,
      actor: ctx.actor,
      nowUtcIso: clock.nowUtcIso(),
      markApproved: true,
    });

    const stored: StoredJournalEntry = {
      id: entryId,
      accountingEntityId: aeId,
      documentNumber: docNum,
      entryNumber: seq,
      fiscalPeriodId: period.id,
      entryDate: env.payload.entry_date,
      description: env.payload.description.trim(),
      reversalOfId: null,
      lines: normalizedLines,
      attribution,
    };
    deps.repo.journalEntries.set(entryId, stored);

    const data = JournalEntryOutputSchema.parse({
      id: stored.id,
      document_number: stored.documentNumber,
      entry_number: stored.entryNumber,
      fiscal_period_id: stored.fiscalPeriodId,
      entry_date: stored.entryDate,
      description: stored.description,
      reversal_of_id: null,
      replayed: false,
      lines: stored.lines.map((l) => ({
        line_no: l.lineNo,
        account_id: l.accountId,
        currency_code: l.currencyCode,
        amount_minor: l.amountMinor.toString(),
        exchange_rate: l.exchangeRate,
        base_amount_minor: l.baseAmountMinor.toString(),
        memo: l.memo,
      })),
      attribution,
    });

    const responseBody = {
      ok: true as const,
      command_id: env.command_id,
      resource_id: stored.id,
      result_version: 1,
      operation_state: "CLOUD_POSTED" as const,
      attribution,
      data,
      effects: [{ type: "journal_entry.posted", resource_id: stored.id }],
      meta,
    };

    deps.repo.idempotencyRecords.set(idemComposite, {
      accountingEntityId: aeId,
      key: idemKey,
      requestHash,
      requestHashVersion: REQUEST_HASH_VERSION,
      resourceId: stored.id,
      responseBody,
    });

    return c.json(responseBody, 201);
  });

  // --- Journal Entry Reversal (Unique, Exact Mirror, Date >= Original) ---
  app.post("/api/v1/entities/:aeId/journal-entries/:entryId/reverse", async (c) => {
    const aeId = c.req.param("aeId");
    const entryId = c.req.param("entryId");
    const meta = buildMeta(c);
    const idemKey = requireIdempotencyKeyHeader(c);
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);

    const parsed = createCommandEnvelopeSchema(ReverseJournalEntryPayloadSchema).safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid reversal command envelope.", {
        field_errors: parsed.error.issues.map((i) => ({
          path: i.path.join("."),
          code: i.code,
          message: i.message,
        })),
      });
    }
    const env = parsed.data;

    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "journal_entry.reverse");

    const original = deps.repo.journalEntries.get(entryId);
    if (!original || original.accountingEntityId !== aeId) {
      throw new MizanApiError("NOT_FOUND_OR_FORBIDDEN", "Original journal entry not found.", {
        resource_type: "journal_entry",
      });
    }
    if (original.reversalOfId !== null) {
      throw new MizanApiError("CONFLICT", "Cannot reverse an entry that is already a reversal.", {
        conflict_reason: "DOUBLE_REVERSAL_FORBIDDEN",
      });
    }
    if (deps.repo.reversalsByOriginalId.has(original.id)) {
      throw new MizanApiError("CONFLICT", "Journal entry has already been reversed.", {
        conflict_reason: "ALREADY_REVERSED",
      });
    }
    if (env.payload.reversal_date < original.entryDate) {
      throw new MizanApiError("VALIDATION_FAILED", "Reversal date cannot precede original entry date.", {
        field_errors: [
          {
            path: "payload.reversal_date",
            code: "REVERSAL_DATE_BEFORE_ORIGINAL",
            message: `Must be on or after ${original.entryDate}.`,
          },
        ],
      });
    }

    const period = deps.repo.periods.get(env.payload.fiscal_period_id);
    if (!period || period.accountingEntityId !== aeId) {
      throw new MizanApiError("NOT_FOUND_OR_FORBIDDEN", "Fiscal period not found.");
    }
    if (period.status !== "open") {
      throw new MizanApiError("PERIOD_CLOSED", "Cannot post reversal into a closed/locked fiscal period.", {
        period_id: period.id,
        period_status: period.status,
        accounting_date: env.payload.reversal_date,
      });
    }

    const mirrorLines = buildExactReversalLines(original.lines).map((l, idx) => ({
      ...l,
      lineNo: idx + 1,
      memo: `Reversal of ${original.documentNumber}: ${env.payload.reason.trim()}`,
    }));

    const reversalId = randomUUID();
    const seq = deps.repo.nextSequenceNumber(aeId, "JE", ctx.entity.site_code);
    const docNum = formatDocumentNumber("JE", ctx.entity.site_code, seq);
    const attribution = buildServerDocumentAttribution({
      documentNumber: docNum,
      entity: ctx.entity,
      actor: ctx.actor,
      nowUtcIso: clock.nowUtcIso(),
      markApproved: true,
    });

    const stored: StoredJournalEntry = {
      id: reversalId,
      accountingEntityId: aeId,
      documentNumber: docNum,
      entryNumber: seq,
      fiscalPeriodId: period.id,
      entryDate: env.payload.reversal_date,
      description: `Reversal (${original.documentNumber}): ${env.payload.reason.trim()}`,
      reversalOfId: original.id,
      lines: mirrorLines,
      attribution,
    };
    deps.repo.journalEntries.set(reversalId, stored);
    deps.repo.reversalsByOriginalId.set(original.id, reversalId);

    const data = JournalEntryOutputSchema.parse({
      id: stored.id,
      document_number: stored.documentNumber,
      entry_number: stored.entryNumber,
      fiscal_period_id: stored.fiscalPeriodId,
      entry_date: stored.entryDate,
      description: stored.description,
      reversal_of_id: stored.reversalOfId,
      replayed: false,
      lines: stored.lines.map((l) => ({
        line_no: l.lineNo,
        account_id: l.accountId,
        currency_code: l.currencyCode,
        amount_minor: l.amountMinor.toString(),
        exchange_rate: l.exchangeRate,
        base_amount_minor: l.baseAmountMinor.toString(),
        memo: l.memo,
      })),
      attribution,
    });

    const responseBody = {
      ok: true as const,
      command_id: env.command_id,
      resource_id: stored.id,
      result_version: 1,
      operation_state: "CLOUD_POSTED" as const,
      attribution,
      data,
      effects: [{ type: "journal_entry.reversed", resource_id: original.id }],
      meta,
    };

    const { requestHash } = computeCanonicalRequestHash({
      method: "POST",
      path: `/api/v1/entities/${aeId}/journal-entries/${entryId}/reverse`,
      accountingEntityId: aeId,
      payload: env.payload,
    });
    deps.repo.idempotencyRecords.set(`${aeId}|${idemKey}`, {
      accountingEntityId: aeId,
      key: idemKey,
      requestHash,
      requestHashVersion: REQUEST_HASH_VERSION,
      resourceId: stored.id,
      responseBody,
    });

    return c.json(responseBody, 201);
  });

  // --- Sales Invoices (CON-08 Canonical + Owner Decision 3 Attribution + Sensitive Field Projection) ---
  app.post("/api/v1/entities/:aeId/sales-invoices", async (c) => {
    const aeId = c.req.param("aeId");
    const meta = buildMeta(c);
    const idemKey = requireIdempotencyKeyHeader(c);
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);

    const parsed = createCommandEnvelopeSchema(CreateSalesInvoicePayloadSchema).safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid sales invoice command envelope.", {
        field_errors: parsed.error.issues.map((i) => ({
          path: i.path.join("."),
          code: i.code,
          message: i.message,
        })),
      });
    }
    const env = parsed.data;

    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      ...(env.payload.site_id !== undefined ? { siteId: env.payload.site_id } : {}),
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "sales_invoice.create");

    const { requestHash } = computeCanonicalRequestHash({
      method: "POST",
      path: `/api/v1/entities/${aeId}/sales-invoices`,
      accountingEntityId: aeId,
      payload: env.payload,
    });
    const idemComposite = `${aeId}|${idemKey}`;
    const existingIdem = deps.repo.idempotencyRecords.get(idemComposite);
    if (existingIdem) {
      assertIdempotencyHashMatches({
        storedHash: existingIdem.requestHash,
        incomingHash: requestHash,
        requestHashVersion: existingIdem.requestHashVersion,
      });
      return c.json(existingIdem.responseBody, 200);
    }

    let subtotal = 0n;
    let taxTotal = 0n;
    let totalCost = 0n;
    for (const line of env.payload.lines) {
      const qtyScaled = parseBigIntMinorString(line.quantity_scaled, "quantity_scaled");
      const unitPrice = parseBigIntMinorString(line.unit_price_minor, "unit_price_minor");
      const lineGross = computeLineGrossMinor(qtyScaled, unitPrice, line.unit_scale);
      const lineTax = computeTaxMinor(lineGross, line.tax_rate_bps);
      subtotal = safeAdd(subtotal, lineGross);
      taxTotal = safeAdd(taxTotal, lineTax);
      if (line.unit_cost_minor !== undefined) {
        const unitCost = parseBigIntMinorString(line.unit_cost_minor, "unit_cost_minor");
        totalCost = safeAdd(totalCost, computeLineGrossMinor(qtyScaled, unitCost, line.unit_scale));
      }
    }
    const grandTotal = safeAdd(subtotal, taxTotal);
    const grossMargin = safeSubtract(subtotal, totalCost);

    const invoiceId = randomUUID();
    const seq = deps.repo.nextSequenceNumber(aeId, "SINV", ctx.entity.site_code);
    const docNum = formatDocumentNumber("SINV", ctx.entity.site_code, seq);
    const nowUtc = clock.nowUtcIso();
    const attribution = buildServerDocumentAttribution({
      documentNumber: docNum,
      entity: ctx.entity,
      actor: ctx.actor,
      nowUtcIso: nowUtc,
    });

    const isDraft = env.execution_mode === "CLOUD_LINKED_LOCAL_DRAFT";
    const fullRecord: Record<string, unknown> = {
      id: invoiceId,
      document_number: docNum,
      status: isDraft ? "draft" : "posted",
      party_id: env.payload.party_id,
      issue_date: env.payload.issue_date,
      due_date: env.payload.due_date,
      currency_code: env.payload.currency_code,
      subtotal_minor: subtotal.toString(),
      tax_total_minor: taxTotal.toString(),
      grand_total_minor: grandTotal.toString(),
      total_cost_minor: totalCost.toString(),
      gross_margin_minor: grossMargin.toString(),
      attribution,
      created_at_utc: nowUtc,
    };

    deps.repo.salesInvoices.set(invoiceId, fullRecord);
    const projected = SalesInvoiceOutputSchema.parse(projectSensitiveFields(ctx.actor.role_code, fullRecord));

    const responseBody = {
      ok: true as const,
      command_id: env.command_id,
      resource_id: invoiceId,
      result_version: 1,
      operation_state: isDraft ? ("LOCAL_DRAFT_STORED" as const) : ("CLOUD_POSTED" as const),
      attribution,
      data: projected,
      effects: [{ type: isDraft ? "sales_invoice.draft_saved" : "sales_invoice.posted", resource_id: invoiceId }],
      meta,
    };

    deps.repo.idempotencyRecords.set(idemComposite, {
      accountingEntityId: aeId,
      key: idemKey,
      requestHash,
      requestHashVersion: REQUEST_HASH_VERSION,
      resourceId: invoiceId,
      responseBody,
    });

    return c.json(responseBody, 201);
  });

  // --- Server-Only AI Gateway (CON-07: Fail-Closed when unconfigured, zero mock AI responses) ---
  app.post("/api/v1/entities/:aeId/ai/financial-advisor", async (c) => {
    const aeId = c.req.param("aeId");
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);
    const parsed = AiFinancialAdvisorPayloadSchema.safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid AI advisor request.");
    }
    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "ai.advisor.read");
    sanitizeForServerAi(parsed.data.question);
    throw new MizanApiError(
      "DEPENDENCY_UNAVAILABLE",
      "Server Gemini gateway is deferred until Owner approves cloud AI provisioning (CON-06 / CON-07).",
      { dependency: "server_gemini_gateway" }
    );
  });

  app.post("/api/v1/entities/:aeId/ai/invoice-draft-extract", async (c) => {
    const aeId = c.req.param("aeId");
    const rawBody: unknown = await c.req.json();
    assertNoSpoofedAttributionFields(rawBody);
    if (rawBody && typeof rawBody === "object") {
      assertAiNeverAutoPosts(rawBody as Record<string, unknown>);
    }
    const parsed = AiInvoiceDraftExtractPayloadSchema.safeParse(rawBody);
    if (!parsed.success) {
      throw new MizanApiError("VALIDATION_FAILED", "Invalid AI invoice draft extraction request.");
    }
    const ctx = await authenticateAndResolveContext({
      authorizationHeader: c.req.header("Authorization"),
      accountingEntityId: aeId,
      tokenVerifier: deps.tokenVerifier,
      membershipStore: deps.membershipStore,
    });
    assertPermission(ctx.actor.role_code, "ai.scanner.extract");
    sanitizeForServerAi(parsed.data.document_text);
    throw new MizanApiError(
      "DEPENDENCY_UNAVAILABLE",
      "Server Gemini gateway is deferred until Owner approves cloud AI provisioning (CON-06 / CON-07).",
      { dependency: "server_gemini_gateway" }
    );
  });

  return app;
}
