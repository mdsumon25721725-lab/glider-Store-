import * as crypto from "crypto";
import { initializeApp } from "firebase-admin/app";
import { getAuth, DecodedIdToken } from "firebase-admin/auth";
import { FieldValue, getFirestore, Timestamp } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { onRequest, Request } from "firebase-functions/v2/https";
import type { Response } from "express";
import * as nodemailer from "nodemailer";

initializeApp();

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-gliderst-c095fc00-3c92-49f2-8c54-a749f5150f14";
const ADMIN_EMAIL = (process.env.ADMIN_EMAIL || "mdsumon25721725@glider.top").toLowerCase();
const ALLOWED_DOMAIN = (process.env.ALLOWED_DOMAIN || "glider.top").toLowerCase();
const OTP_TTL_MS = 10 * 60 * 1000;
const OTP_RESEND_COOLDOWN_MS = 60 * 1000;
const OTP_MAX_ATTEMPTS = 5;
const OTP_MAX_PER_HOUR = 6;
const SAFE_ID_REGEX = /^[a-zA-Z0-9_-]{1,128}$/;
const EMAIL_REGEX = /^[^\s@]+@glider\.top$/i;

const db = getFirestore(DATABASE_ID);
const auth = getAuth();
const storage = getStorage();

function getHmacSecret(): string {
  const secret = process.env.GLIDER_OTP_HMAC_SECRET;
  if (!secret || secret.length < 16) {
    throw new Error(
      "Server misconfiguration: GLIDER_OTP_HMAC_SECRET is missing or shorter than 16 characters."
    );
  }
  return secret;
}

function sha256Hex(value: string): string {
  return crypto.createHash("sha256").update(value).digest("hex");
}

function hmacOtp(email: string, otp: string): string {
  return crypto
    .createHmac("sha256", getHmacSecret())
    .update(`${email.toLowerCase()}:${otp}`)
    .digest("hex");
}

function constantTimeHexEquals(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  try {
    return crypto.timingSafeEqual(Buffer.from(a, "hex"), Buffer.from(b, "hex"));
  } catch {
    return false;
  }
}

function applyCors(req: Request, res: Response): boolean {
  const origin = req.headers.origin;
  const allowList = (process.env.ALLOWED_ORIGINS || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  if (origin && allowList.includes(origin)) {
    res.set("Access-Control-Allow-Origin", origin);
    res.set("Vary", "Origin");
  }
  res.set("Access-Control-Allow-Methods", "POST, OPTIONS");
  res.set("Access-Control-Allow-Headers", "Content-Type, Authorization");

  if (req.method === "OPTIONS") {
    res.status(204).send("");
    return true;
  }
  return false;
}

function normalizeEmail(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim().toLowerCase();
  if (trimmed.length < 12 || trimmed.length > 160) return null;
  if (!trimmed.endsWith(`@${ALLOWED_DOMAIN}`) || !EMAIL_REGEX.test(trimmed)) return null;
  return trimmed;
}

async function createMailTransport(): Promise<nodemailer.Transporter> {
  const host = process.env.GLIDER_SMTP_HOST;
  const port = parseInt(process.env.GLIDER_SMTP_PORT || "465", 10);
  const secure = (process.env.GLIDER_SMTP_SECURE || "true").toLowerCase() === "true";
  const user = process.env.GLIDER_SMTP_USER;
  const pass = process.env.GLIDER_SMTP_PASS;

  if (!host || !user || !pass) {
    throw new Error(
      "Glider Mail SMTP is not configured on the server (GLIDER_SMTP_HOST / USER / PASS)."
    );
  }

  return nodemailer.createTransport({
    host,
    port,
    secure,
    auth: { user, pass },
  });
}

async function requireAuthenticatedUser(req: Request): Promise<DecodedIdToken> {
  const authHeader = req.headers.authorization || "";
  if (!authHeader.startsWith("Bearer ")) {
    throw new HttpError(401, "Missing Bearer Authorization header.");
  }
  const idToken = authHeader.slice("Bearer ".length).trim();
  if (!idToken) {
    throw new HttpError(401, "Empty Bearer token.");
  }
  const decoded = await auth.verifyIdToken(idToken, true);
  if (!decoded.email || decoded.email_verified !== true) {
    throw new HttpError(403, "Verified email claim is required.");
  }
  if (!decoded.email.toLowerCase().endsWith(`@${ALLOWED_DOMAIN}`)) {
    throw new HttpError(403, `Only @${ALLOWED_DOMAIN} accounts are permitted.`);
  }
  return decoded;
}

async function requireAdminUser(req: Request): Promise<DecodedIdToken> {
  const decoded = await requireAuthenticatedUser(req);
  const email = (decoded.email || "").toLowerCase();
  if (email !== ADMIN_EMAIL) {
    throw new HttpError(403, "Administrator privileges required.");
  }
  const adminDoc = await db.collection("admins").doc(decoded.uid).get();
  if (adminDoc.exists && adminDoc.data()?.active === false) {
    throw new HttpError(403, "Administrator marker is disabled.");
  }
  return decoded;
}

async function writeAuditLog(params: {
  eventType:
    | "sign_in"
    | "sign_out"
    | "apk_submitted"
    | "apk_downloaded"
    | "apk_install_launched"
    | "submission_approved"
    | "submission_rejected"
    | "app_published"
    | "app_unpublished"
    | "user_status_updated"
    | "user_upload_access_updated"
    | "review_submitted";
  actorUid: string;
  actorEmail: string;
  targetType: "session" | "submission" | "app" | "user" | "review";
  targetId: string;
  summary: string;
}): Promise<void> {
  await db.collection("audit_logs").add({
    eventType: params.eventType,
    actorUid: params.actorUid,
    actorEmail: params.actorEmail,
    targetType: params.targetType,
    targetId: params.targetId.slice(0, 128),
    summary: params.summary.slice(0, 400),
    source: "server",
    createdAt: FieldValue.serverTimestamp(),
  });
}

class HttpError extends Error {
  constructor(public readonly statusCode: number, message: string) {
    super(message);
  }
}

// ---- 0. GET /health (Connectivity & Glider Mail config status without exposing secrets) ----
export const health = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  const smtpConfigured = Boolean(
    process.env.GLIDER_SMTP_HOST &&
      process.env.GLIDER_SMTP_USER &&
      process.env.GLIDER_SMTP_PASS
  );
  const hmacConfigured = Boolean(
    process.env.GLIDER_OTP_HMAC_SECRET && process.env.GLIDER_OTP_HMAC_SECRET.length >= 16
  );
  res.status(200).json({
    ok: true,
    project: "gen-lang-client-0675218252",
    allowedDomain: ALLOWED_DOMAIN,
    databaseId: DATABASE_ID,
    smtpConfigured,
    hmacConfigured,
  });
});

// ---- 1. POST /requestOtp ----
export const requestOtp = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const email = normalizeEmail(req.body?.email);
    if (!email) {
      res.status(400).json({ error: `A valid @${ALLOWED_DOMAIN} email address is required.` });
      return;
    }

    const challengeId = sha256Hex(email);
    const challengeRef = db.collection("otp_challenges").doc(challengeId);
    const nowMs = Date.now();
    const existingSnap = await challengeRef.get();

    let windowStartMs = nowMs;
    let requestCount = 0;

    if (existingSnap.exists) {
      const data = existingSnap.data() || {};
      const lastSentMs =
        data.lastSentAt instanceof Timestamp ? data.lastSentAt.toMillis() : 0;
      if (nowMs - lastSentMs < OTP_RESEND_COOLDOWN_MS) {
        const waitSec = Math.ceil((OTP_RESEND_COOLDOWN_MS - (nowMs - lastSentMs)) / 1000);
        res.status(429).json({
          error: `Please wait ${waitSec}s before requesting another verification code.`,
          retryAfterSeconds: waitSec,
        });
        return;
      }

      const prevWindowMs =
        data.windowStartAt instanceof Timestamp ? data.windowStartAt.toMillis() : 0;
      if (nowMs - prevWindowMs < 60 * 60 * 1000) {
        windowStartMs = prevWindowMs;
        requestCount = typeof data.requestCount === "number" ? data.requestCount : 0;
        if (requestCount >= OTP_MAX_PER_HOUR) {
          res.status(429).json({
            error: "Hourly verification code limit reached. Try again later.",
          });
          return;
        }
      }
    }

    const otpCode = crypto.randomInt(100000, 1000000).toString();
    const otpHash = hmacOtp(email, otpCode);
    const transporter = await createMailTransport();
    const fromAddr = process.env.GLIDER_MAIL_FROM || `no-reply@${ALLOWED_DOMAIN}`;

    await challengeRef.set({
      emailHash: challengeId,
      otpHash,
      attempts: 0,
      expiresAt: Timestamp.fromMillis(nowMs + OTP_TTL_MS),
      lastSentAt: Timestamp.fromMillis(nowMs),
      windowStartAt: Timestamp.fromMillis(windowStartMs),
      requestCount: requestCount + 1,
      updatedAt: FieldValue.serverTimestamp(),
    });

    await transporter.sendMail({
      from: `Glider Store <${fromAddr}>`,
      to: email,
      subject: `Your Glider Store sign-in code: ${otpCode}`,
      text: `Use verification code ${otpCode} to sign in to Glider Store.\nThis code expires in 10 minutes. If you did not request it, ignore this email.`,
      html: `<div style="font-family:Inter,Arial,sans-serif;padding:24px;background:#0A1628;color:#F8FAFC;border-radius:12px;">
        <h2 style="margin:0 0 12px;color:#38BDF8;">Glider Store Verification</h2>
        <p style="margin:0 0 16px;color:#CBD5E1;">Enter the 6-digit code below to complete sign-in:</p>
        <div style="font-family:'JetBrains Mono',monospace;font-size:32px;letter-spacing:8px;font-weight:700;padding:16px;background:#0F1C2E;border:1px solid #1E3A5F;border-radius:8px;display:inline-block;color:#FFFFFF;">${otpCode}</div>
        <p style="margin:16px 0 0;font-size:12px;color:#94A3B8;">This code expires in 10 minutes. Do not share it with anyone.</p>
      </div>`,
    });

    res.status(200).json({
      sent: true,
      expiresInSeconds: OTP_TTL_MS / 1000,
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : "Failed to dispatch OTP.";
    console.error("requestOtp error:", message);
    res.status(500).json({ error: message });
  }
});

// ---- 2. POST /verifyOtp ----
export const verifyOtp = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const email = normalizeEmail(req.body?.email);
    const otp = typeof req.body?.otp === "string" ? req.body.otp.trim() : "";

    if (!email || !/^\d{6}$/.test(otp)) {
      res.status(400).json({ error: "Valid @glider.top email and 6-digit OTP are required." });
      return;
    }

    const challengeRef = db.collection("otp_challenges").doc(sha256Hex(email));
    const snap = await challengeRef.get();

    if (!snap.exists) {
      res.status(400).json({ error: "No active verification code found. Request a new code." });
      return;
    }

    const data = snap.data() || {};
    const expiresMs = data.expiresAt instanceof Timestamp ? data.expiresAt.toMillis() : 0;
    const attempts = typeof data.attempts === "number" ? data.attempts : 0;

    if (Date.now() > expiresMs) {
      await challengeRef.delete();
      res.status(400).json({ error: "Verification code has expired. Request a new code." });
      return;
    }

    if (attempts >= OTP_MAX_ATTEMPTS) {
      await challengeRef.delete();
      res.status(429).json({ error: "Too many failed attempts. Request a new code." });
      return;
    }

    const expectedHash = typeof data.otpHash === "string" ? data.otpHash : "";
    const providedHash = hmacOtp(email, otp);

    if (!constantTimeHexEquals(expectedHash, providedHash)) {
      await challengeRef.update({ attempts: attempts + 1 });
      res.status(401).json({
        error: "Invalid verification code.",
        attemptsRemaining: Math.max(0, OTP_MAX_ATTEMPTS - (attempts + 1)),
      });
      return;
    }

    await challengeRef.delete();

    let userRecord;
    try {
      userRecord = await auth.getUserByEmail(email);
      if (userRecord.disabled) {
        res.status(403).json({ error: "This account has been suspended by an administrator." });
        return;
      }
      if (!userRecord.emailVerified) {
        userRecord = await auth.updateUser(userRecord.uid, { emailVerified: true });
      }
    } catch {
      userRecord = await auth.createUser({
        email,
        emailVerified: true,
        displayName: email.split("@")[0],
      });
    }

    const isAdmin = email === ADMIN_EMAIL;
    const userRef = db.collection("users").doc(userRecord.uid);
    const userDoc = await userRef.get();
    let uploadAccess = isAdmin;
    if (!userDoc.exists) {
      await userRef.set({
        uid: userRecord.uid,
        email,
        displayName: userRecord.displayName || email.split("@")[0],
        role: isAdmin ? "admin" : "member",
        status: "active",
        uploadAccess: isAdmin,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
        lastSignInAt: FieldValue.serverTimestamp(),
      });
    } else {
      const existingData = userDoc.data() || {};
      if (existingData.status === "suspended") {
        res.status(403).json({ error: "This account has been suspended by an administrator." });
        return;
      }
      uploadAccess = isAdmin || existingData.uploadAccess === true;
      await userRef.update({
        role: isAdmin ? "admin" : "member",
        updatedAt: FieldValue.serverTimestamp(),
        lastSignInAt: FieldValue.serverTimestamp(),
      });
    }

    await auth.setCustomUserClaims(userRecord.uid, {
      gliderMember: true,
      admin: isAdmin,
      uploadAccess,
    });

    if (isAdmin) {
      await db.collection("admins").doc(userRecord.uid).set(
        {
          active: true,
          email,
          grantedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    const customToken = await auth.createCustomToken(userRecord.uid, {
      gliderMember: true,
      admin: isAdmin,
      uploadAccess,
    });

    await writeAuditLog({
      eventType: "sign_in",
      actorUid: userRecord.uid,
      actorEmail: email,
      targetType: "session",
      targetId: userRecord.uid,
      summary: `Verified OTP sign-in for ${email}`,
    });

    res.status(200).json({
      customToken,
      uid: userRecord.uid,
      email,
      isAdmin,
      uploadAccess,
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : "OTP verification failed.";
    console.error("verifyOtp error:", message);
    res.status(500).json({ error: message });
  }
});

// ---- 3. POST /approveSubmission (Admin Only) ----
export const approveSubmission = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const adminToken = await requireAdminUser(req);
    const submissionId = typeof req.body?.submissionId === "string" ? req.body.submissionId.trim() : "";
    const reviewNote = typeof req.body?.reviewNote === "string" ? req.body.reviewNote.trim().slice(0, 1000) : "";

    if (!SAFE_ID_REGEX.test(submissionId)) {
      res.status(400).json({ error: "Invalid submissionId." });
      return;
    }

    const subRef = db.collection("pending_submissions").doc(submissionId);
    const subSnap = await subRef.get();
    if (!subSnap.exists) {
      res.status(404).json({ error: "Submission not found." });
      return;
    }

    const sub = subSnap.data()!;
    if (sub.status !== "pending") {
      res.status(409).json({ error: `Submission is already ${sub.status}.` });
      return;
    }

    const appId = submissionId;
    const bucket = storage.bucket();
    const srcPath = String(sub.storagePath);
    const destPath = `published/${appId}/app.apk`;
    const srcFile = bucket.file(srcPath);
    const destFile = bucket.file(destPath);

    await srcFile.copy(destFile);
    await destFile.setMetadata({
      contentType: "application/vnd.android.package-archive",
      metadata: {
        sourceSubmissionId: submissionId,
        sha256: String(sub.sha256),
        packageName: String(sub.packageName),
      },
    });

    const [signedUrl] = await destFile.getSignedUrl({
      action: "read",
      expires: "2035-01-01",
    });

    const batch = db.batch();
    batch.set(db.collection("published_apps").doc(appId), {
      appName: sub.appName,
      packageName: sub.packageName,
      versionName: sub.versionName,
      versionCode: sub.versionCode,
      category: sub.category,
      description: sub.description,
      releaseNotes: sub.releaseNotes,
      developerName: sub.developerName,
      publisherUid: sub.submitterUid,
      storagePath: destPath,
      downloadUrl: signedUrl,
      sha256: sub.sha256,
      fileSizeBytes: sub.fileSizeBytes,
      minSdk: sub.minSdk ?? 24,
      downloadCount: 0,
      status: "published",
      sourceSubmissionId: submissionId,
      publishedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    batch.update(subRef, {
      status: "approved",
      reviewNote,
      reviewedByUid: adminToken.uid,
      reviewedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    await batch.commit();

    await writeAuditLog({
      eventType: "submission_approved",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "submission",
      targetId: submissionId,
      summary: `Approved ${sub.appName} v${sub.versionName} (${sub.packageName})`,
    });
    await writeAuditLog({
      eventType: "app_published",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "app",
      targetId: appId,
      summary: `Published ${sub.appName} v${sub.versionName}`,
    });

    res.status(200).json({ approved: true, appId, storagePath: destPath });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    const message = err instanceof Error ? err.message : "Failed to approve submission.";
    console.error("approveSubmission error:", message);
    res.status(500).json({ error: message });
  }
});

// ---- 4. POST /rejectSubmission (Admin Only) ----
export const rejectSubmission = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const adminToken = await requireAdminUser(req);
    const submissionId = typeof req.body?.submissionId === "string" ? req.body.submissionId.trim() : "";
    const reviewNote = typeof req.body?.reviewNote === "string" ? req.body.reviewNote.trim().slice(0, 1000) : "";

    if (!SAFE_ID_REGEX.test(submissionId)) {
      res.status(400).json({ error: "Invalid submissionId." });
      return;
    }

    const subRef = db.collection("pending_submissions").doc(submissionId);
    const subSnap = await subRef.get();
    if (!subSnap.exists) {
      res.status(404).json({ error: "Submission not found." });
      return;
    }

    const sub = subSnap.data()!;
    await subRef.update({
      status: "rejected",
      reviewNote,
      reviewedByUid: adminToken.uid,
      reviewedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    await writeAuditLog({
      eventType: "submission_rejected",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "submission",
      targetId: submissionId,
      summary: `Rejected ${sub.appName} v${sub.versionName}`,
    });

    res.status(200).json({ rejected: true, submissionId });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    res.status(500).json({ error: err instanceof Error ? err.message : "Failed to reject submission." });
  }
});

// ---- 5. POST /setAppPublishState (Admin Only) ----
export const setAppPublishState = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const adminToken = await requireAdminUser(req);
    const appId = typeof req.body?.appId === "string" ? req.body.appId.trim() : "";
    const status = req.body?.status;

    if (!SAFE_ID_REGEX.test(appId) || (status !== "published" && status !== "unpublished")) {
      res.status(400).json({ error: "Invalid appId or status." });
      return;
    }

    const appRef = db.collection("published_apps").doc(appId);
    const snap = await appRef.get();
    if (!snap.exists) {
      res.status(404).json({ error: "App not found." });
      return;
    }

    await appRef.update({
      status,
      updatedAt: FieldValue.serverTimestamp(),
    });

    await writeAuditLog({
      eventType: status === "published" ? "app_published" : "app_unpublished",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "app",
      targetId: appId,
      summary: `${status === "published" ? "Published" : "Unpublished"} ${snap.data()?.appName || appId}`,
    });

    res.status(200).json({ updated: true, appId, status });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    res.status(500).json({ error: err instanceof Error ? err.message : "Failed to update app state." });
  }
});

// ---- 6. POST /setUserStatus (Admin Only) ----
export const setUserStatus = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const adminToken = await requireAdminUser(req);
    const userId = typeof req.body?.userId === "string" ? req.body.userId.trim() : "";
    const status = req.body?.status;

    if (!SAFE_ID_REGEX.test(userId) || (status !== "active" && status !== "suspended")) {
      res.status(400).json({ error: "Invalid userId or status." });
      return;
    }
    if (userId === adminToken.uid && status === "suspended") {
      res.status(400).json({ error: "Admin account cannot suspend itself." });
      return;
    }

    await db.collection("users").doc(userId).update({
      status,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await auth.updateUser(userId, { disabled: status === "suspended" });

    await writeAuditLog({
      eventType: "user_status_updated",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "user",
      targetId: userId,
      summary: `Set account status to ${status} for ${userId}`,
    });

    res.status(200).json({ updated: true, userId, status });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    res.status(500).json({ error: err instanceof Error ? err.message : "Failed to update user status." });
  }
});

// ---- 7. POST /setUserUploadAccess (Admin Only) ----
export const setUserUploadAccess = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const adminToken = await requireAdminUser(req);
    const userId = typeof req.body?.userId === "string" ? req.body.userId.trim() : "";
    const uploadAccess = req.body?.uploadAccess === true;

    if (!SAFE_ID_REGEX.test(userId)) {
      res.status(400).json({ error: "Invalid userId." });
      return;
    }

    const targetRef = db.collection("users").doc(userId);
    const snap = await targetRef.get();
    if (!snap.exists) {
      res.status(404).json({ error: "User record not found." });
      return;
    }
    const existingData = snap.data() || {};
    const targetIsAdmin = existingData.role === "admin";

    await targetRef.update({
      uploadAccess: targetIsAdmin ? true : uploadAccess,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await auth.setCustomUserClaims(userId, {
      gliderMember: true,
      admin: targetIsAdmin,
      uploadAccess: targetIsAdmin ? true : uploadAccess,
    });

    await writeAuditLog({
      eventType: "user_upload_access_updated",
      actorUid: adminToken.uid,
      actorEmail: String(adminToken.email),
      targetType: "user",
      targetId: userId,
      summary: `${uploadAccess ? "Granted" : "Revoked"} upload access for ${existingData.email || userId}`,
    });

    res.status(200).json({ updated: true, userId, uploadAccess: targetIsAdmin ? true : uploadAccess });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    res.status(500).json({
      error: err instanceof Error ? err.message : "Failed to update upload access.",
    });
  }
});

// ---- 8. POST /recordEvent (Authenticated @glider.top server-side audit write) ----
export const recordEvent = onRequest({ region: "us-central1" }, async (req, res) => {
  if (applyCors(req, res)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "Method not allowed. Use POST." });
    return;
  }

  try {
    const token = await requireAuthenticatedUser(req);
    const eventType = req.body?.eventType;
    const targetType = req.body?.targetType;
    const targetId = typeof req.body?.targetId === "string" ? req.body.targetId.trim() : "";
    const summary = typeof req.body?.summary === "string" ? req.body.summary.trim() : "";

    const allowedClientEvents = [
      "sign_in",
      "sign_out",
      "apk_submitted",
      "apk_downloaded",
      "apk_install_launched",
      "review_submitted",
    ];
    const allowedTargets = ["session", "submission", "app", "user", "review"];
    if (
      !allowedClientEvents.includes(eventType) ||
      !allowedTargets.includes(targetType) ||
      !SAFE_ID_REGEX.test(targetId) ||
      summary.length < 3 ||
      summary.length > 400
    ) {
      res.status(400).json({ error: "Invalid event payload." });
      return;
    }

    await writeAuditLog({
      eventType,
      actorUid: token.uid,
      actorEmail: String(token.email),
      targetType,
      targetId,
      summary,
    });

    res.status(200).json({ recorded: true });
  } catch (err) {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }
    res.status(500).json({ error: err instanceof Error ? err.message : "Failed to record event." });
  }
});
