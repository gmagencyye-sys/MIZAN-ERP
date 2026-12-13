import assert from "node:assert/strict";
import { createSign, generateKeyPairSync } from "node:crypto";
import { describe, it } from "node:test";
import { MizanApiError } from "../src/contracts/error-catalog.js";
import {
  createStaticPublicKeyResolver,
  FirebaseIdTokenVerifier,
} from "../src/security/firebase-jwt-verifier.js";
import { createServerAiGateway } from "../src/security/server-ai-gateway.js";

const { privateKey, publicKey } = generateKeyPairSync("rsa", {
  modulusLength: 2048,
  publicKeyEncoding: { type: "spki", format: "pem" },
  privateKeyEncoding: { type: "pkcs8", format: "pem" },
});

const PROJECT_ID = "mizan-erp-test";
const KID = "test-key-2026-12";
const NOW_SEC = 1_765_600_000;

function signJwt(
  header: Record<string, unknown>,
  payload: Record<string, unknown>,
  signKeyPem: string = privateKey
): string {
  const h = Buffer.from(JSON.stringify(header), "utf8").toString("base64url");
  const p = Buffer.from(JSON.stringify(payload), "utf8").toString("base64url");
  const signer = createSign("RSA-SHA256");
  signer.update(`${h}.${p}`);
  signer.end();
  const sig = signer.sign(signKeyPem).toString("base64url");
  return `${h}.${p}.${sig}`;
}

function validClaims(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    aud: PROJECT_ID,
    iss: `https://securetoken.google.com/${PROJECT_ID}`,
    sub: "uid-google-user-1",
    email: "owner@mizan.example",
    iat: NOW_SEC - 60,
    auth_time: NOW_SEC - 60,
    exp: NOW_SEC + 3600,
    firebase: { sign_in_provider: "google.com" },
    ...overrides,
  };
}

describe("FirebaseIdTokenVerifier (RS256 Server-Side Cryptographic Verification)", () => {
  const verifier = new FirebaseIdTokenVerifier({
    projectId: PROJECT_ID,
    keyResolver: createStaticPublicKeyResolver({ [KID]: publicKey }),
    nowSeconds: () => NOW_SEC,
  });

  it("verifies a valid RS256 Google Firebase ID token", async () => {
    const token = signJwt({ alg: "RS256", typ: "JWT", kid: KID }, validClaims());
    const claims = await verifier.verifyBearerToken(token);
    assert.equal(claims.firebaseUid, "uid-google-user-1");
    assert.equal(claims.email, "owner@mizan.example");
    assert.equal(claims.signInProvider, "google.com");
    assert.equal(claims.revoked, false);
  });

  it("rejects alg:none, tampered signatures, wrong audience/issuer, expired tokens, and anonymous sign-in", async () => {
    const algNone = signJwt({ alg: "none", kid: KID }, validClaims());
    await assert.rejects(() => verifier.verifyBearerToken(algNone), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);

    const valid = signJwt({ alg: "RS256", kid: KID }, validClaims());
    const parts = valid.split(".");
    const tamperedPayload = Buffer.from(JSON.stringify(validClaims({ sub: "attacker-uid" }))).toString("base64url");
    const tampered = `${parts[0]}.${tamperedPayload}.${parts[2]}`;
    await assert.rejects(() => verifier.verifyBearerToken(tampered), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);

    const wrongAud = signJwt({ alg: "RS256", kid: KID }, validClaims({ aud: "other-project" }));
    await assert.rejects(() => verifier.verifyBearerToken(wrongAud), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);

    const wrongIss = signJwt({ alg: "RS256", kid: KID }, validClaims({ iss: "https://evil.example/mizan" }));
    await assert.rejects(() => verifier.verifyBearerToken(wrongIss), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);

    const expired = signJwt({ alg: "RS256", kid: KID }, validClaims({ exp: NOW_SEC - 120 }));
    await assert.rejects(() => verifier.verifyBearerToken(expired), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);

    const anonymous = signJwt({ alg: "RS256", kid: KID }, validClaims({ firebase: { sign_in_provider: "anonymous" } }));
    await assert.rejects(() => verifier.verifyBearerToken(anonymous), (e: unknown) => e instanceof MizanApiError && e.httpStatus === 401);
  });

  it("propagates checkRevoked=true revocation status from server revocation checker", async () => {
    const revokingVerifier = new FirebaseIdTokenVerifier({
      projectId: PROJECT_ID,
      keyResolver: createStaticPublicKeyResolver({ [KID]: publicKey }),
      nowSeconds: () => NOW_SEC,
      revocationChecker: {
        async isTokenRevoked({ firebaseUid }) {
          return firebaseUid === "uid-revoked-user";
        },
      },
    });

    const token = signJwt({ alg: "RS256", kid: KID }, validClaims({ sub: "uid-revoked-user" }));
    const claims = await revokingVerifier.verifyBearerToken(token);
    assert.equal(claims.revoked, true);
  });
});

describe("ServerAiGateway (CON-06 Fail-Closed + CON-07 Privacy Sanitizer & No Auto-Post)", () => {
  it("fails closed with 503 DEPENDENCY_UNAVAILABLE when cloud AI is disabled", async () => {
    const gw = createServerAiGateway({ enabled: false });
    await assert.rejects(
      () => gw.adviseFinancialQuestion({ question: "Summarize Q1 cash flow", locale: "en" }),
      (e: unknown) => e instanceof MizanApiError && e.httpStatus === 503 && e.code === "DEPENDENCY_UNAVAILABLE"
    );
  });

  it("redacts PII/secrets BEFORE dispatching to provider and strictly prohibits auto-posting", async () => {
    let capturedPrompt = "";
    const gw = createServerAiGateway({
      enabled: true,
      provider: {
        async generateAdvisory(sanitizedPrompt) {
          capturedPrompt = sanitizedPrompt;
          return "Draft advisory only";
        },
        async extractInvoiceDraft(sanitizedDoc) {
          capturedPrompt = sanitizedDoc;
          return { vendor: "Alpha Trading", lines: [] };
        },
      },
    });

    const res = await gw.adviseFinancialQuestion({
      question: "Email alice@corp.example phone +967771234567 IBAN SA0380000000608010167519",
      locale: "en",
    });
    assert.equal(res.draft_only, true);
    assert.equal(res.auto_posted, false);
    assert.equal(capturedPrompt.includes("alice@corp.example"), false);
    assert.equal(capturedPrompt.includes("SA0380000000608010167519"), false);
    assert.ok(res.redacted_categories.length >= 2);

    await assert.rejects(
      () =>
        gw.extractInvoiceDraft({
          rawInput: { auto_post: true, document_text: "Invoice #1" },
          documentText: "Invoice #1",
          locale: "en",
        }),
      (e: unknown) => e instanceof MizanApiError && e.httpStatus === 403
    );
  });
});
