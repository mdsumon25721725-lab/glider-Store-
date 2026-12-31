const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_glider_1";
const ADMIN_EMAIL = "mdsumon25721725@glider.top";
const MEMBER_UID = "member_alice_1";
const MEMBER_EMAIL = "alice@glider.top";
const OTHER_UID = "member_bob_2";
const OTHER_EMAIL = "bob@glider.top";
const OUTSIDER_UID = "outsider_1";
const OUTSIDER_EMAIL = "outsider@gmail.com";

const VALID_SHA256 = "a".repeat(64);
const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function memberCtx(uid, email, verified = true) {
  return testEnv.authenticatedContext(uid, {
    email,
    email_verified: verified,
  });
}

function validSubmissionPayload(uid, email, submissionId, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    appName: "Glider Notes",
    packageName: "top.glider.notes",
    versionName: "1.2.0",
    versionCode: 12,
    category: "Productivity",
    description: "Fast encrypted workspace notes built for Glider members.",
    releaseNotes: "Initial verified release with sync improvements.",
    developerName: "Alice Dev",
    submitterUid: uid,
    submitterEmail: email,
    storagePath: `submissions/${uid}/${submissionId}/app.apk`,
    downloadUrl: "https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0675218252.firebasestorage.app/o/app.apk",
    sha256: VALID_SHA256,
    fileSizeBytes: 4250112,
    minSdk: 24,
    status: "pending",
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

function validPublishedAppPayload(submissionId, publisherUid, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    appName: "Glider Notes",
    packageName: "top.glider.notes",
    versionName: "1.2.0",
    versionCode: 12,
    category: "Productivity",
    description: "Fast encrypted workspace notes built for Glider members.",
    releaseNotes: "Initial verified release with sync improvements.",
    developerName: "Alice Dev",
    publisherUid,
    storagePath: `published/${submissionId}/app.apk`,
    downloadUrl: "https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0675218252.firebasestorage.app/o/published.apk",
    sha256: VALID_SHA256,
    fileSizeBytes: 4250112,
    minSdk: 24,
    downloadCount: 0,
    status: "published",
    sourceSubmissionId: submissionId,
    publishedAt: past,
    updatedAt: past,
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Public catalog: anyone can list published apps, only admin sees unpublished or writes", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("published_apps").doc("app_live").set(validPublishedAppPayload("sub_1", MEMBER_UID));
    await db.collection("published_apps").doc("app_hidden").set(validPublishedAppPayload("sub_2", MEMBER_UID, { status: "unpublished" }));
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertSucceeds(unauthDb.collection("published_apps").where("status", "==", "published").get());
  await assertFails(unauthDb.collection("published_apps").get());
  await assertFails(unauthDb.collection("published_apps").doc("app_hidden").get());

  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  await assertFails(aliceDb.collection("published_apps").doc("app_new").set(validPublishedAppPayload("sub_3", MEMBER_UID)));

  // Verified admin can list all and publish
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();
  await assertSucceeds(adminDb.collection("published_apps").get());
  await assertSucceeds(adminDb.collection("published_apps").doc("app_new").set(validPublishedAppPayload("sub_3", MEMBER_UID)));
});

test("Email spoofing defense: unverified admin email is strictly rejected", async () => {
  const spoofDb = memberCtx("spoof_uid", ADMIN_EMAIL, false).firestore();
  await assertFails(spoofDb.collection("audit_logs").get());
  await assertFails(spoofDb.collection("pending_submissions").get());
  await assertFails(spoofDb.collection("users").get());
  await assertFails(spoofDb.collection("published_apps").doc("app_spoof").set(validPublishedAppPayload("sub_s", "spoof_uid")));
});

test("Domain enforcement: non-@glider.top account cannot submit APKs or create member profiles", async () => {
  const outsiderDb = memberCtx(OUTSIDER_UID, OUTSIDER_EMAIL, true).firestore();
  await assertFails(
    outsiderDb.collection("pending_submissions").doc("sub_out").set(validSubmissionPayload(OUTSIDER_UID, OUTSIDER_EMAIL, "sub_out"))
  );
  await assertFails(
    outsiderDb.collection("users").doc(OUTSIDER_UID).set({
      uid: OUTSIDER_UID,
      email: OUTSIDER_EMAIL,
      displayName: "Outsider",
      role: "member",
      status: "active",
      createdAt: new Date(Date.now() - 2000),
      updatedAt: new Date(Date.now() - 2000),
    })
  );
});

test("APK submission queue: @glider.top member uploads own submission; cross-user & status tampering blocked", async () => {
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const bobDb = memberCtx(OTHER_UID, OTHER_EMAIL).firestore();
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();

  // Valid member submission matching exact storagePath submissions/{uid}/{submissionId}/app.apk
  await assertSucceeds(
    aliceDb.collection("pending_submissions").doc("sub_101").set(validSubmissionPayload(MEMBER_UID, MEMBER_EMAIL, "sub_101"))
  );

  // Wrong storage path rejected
  await assertFails(
    aliceDb.collection("pending_submissions").doc("sub_badpath").set(
      validSubmissionPayload(MEMBER_UID, MEMBER_EMAIL, "sub_badpath", {
        storagePath: "submissions/other/sub_badpath/app.apk",
      })
    )
  );

  // Submitter cannot self-approve
  await assertFails(
    aliceDb.collection("pending_submissions").doc("sub_101").update({
      status: "approved",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Submitter can edit own pending metadata
  await assertSucceeds(
    aliceDb.collection("pending_submissions").doc("sub_101").update({
      releaseNotes: "Updated notes prior to review.",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot read or list Alice's submission
  await assertFails(bobDb.collection("pending_submissions").doc("sub_101").get());
  await assertFails(bobDb.collection("pending_submissions").get());
  await assertSucceeds(aliceDb.collection("pending_submissions").where("submitterUid", "==", MEMBER_UID).get());

  // Admin can list all and approve
  await assertSucceeds(adminDb.collection("pending_submissions").get());
  await assertSucceeds(
    adminDb.collection("pending_submissions").doc("sub_101").update({
      status: "approved",
      reviewNote: "Verified APK signature and checksum.",
      reviewedByUid: ADMIN_UID,
      reviewedAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Terminal state lock: Alice cannot edit after approval
  await assertFails(
    aliceDb.collection("pending_submissions").doc("sub_101").update({
      releaseNotes: "Tamper attempt after approval",
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Users collection: owner cannot self-escalate role; admin can read list and suspend", async () => {
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const bobDb = memberCtx(OTHER_UID, OTHER_EMAIL).firestore();
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();
  const past = new Date(Date.now() - 2000);

  // Reject self-assigned admin role
  await assertFails(
    aliceDb.collection("users").doc(MEMBER_UID).set({
      uid: MEMBER_UID,
      email: MEMBER_EMAIL,
      displayName: "Alice",
      role: "admin",
      status: "active",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Valid member profile creation
  await assertSucceeds(
    aliceDb.collection("users").doc(MEMBER_UID).set({
      uid: MEMBER_UID,
      email: MEMBER_EMAIL,
      displayName: "Alice",
      role: "member",
      status: "active",
      createdAt: past,
      updatedAt: past,
    })
  );

  // PII isolation: Bob cannot read Alice's profile or list users
  await assertFails(bobDb.collection("users").doc(MEMBER_UID).get());
  await assertFails(aliceDb.collection("users").get());

  // Admin can list and suspend
  await assertSucceeds(adminDb.collection("users").get());
  await assertSucceeds(
    adminDb.collection("users").doc(MEMBER_UID).update({
      status: "suspended",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Audit logs: append-only for members, admin-only reads, zero spoofing of admin events", async () => {
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();
  const past = new Date(Date.now() - 1000);

  // Member can record own download/sign-in event
  await assertSucceeds(
    aliceDb.collection("audit_logs").doc("log_1").set({
      eventType: "apk_downloaded",
      actorUid: MEMBER_UID,
      actorEmail: MEMBER_EMAIL,
      targetType: "app",
      targetId: "app_live",
      summary: "Downloaded Glider Notes v1.2.0",
      source: "client",
      createdAt: past,
    })
  );

  // Member cannot spoof admin eventType
  await assertFails(
    aliceDb.collection("audit_logs").doc("log_spoof").set({
      eventType: "submission_approved",
      actorUid: MEMBER_UID,
      actorEmail: MEMBER_EMAIL,
      targetType: "submission",
      targetId: "sub_101",
      summary: "Fake approval log",
      source: "client",
      createdAt: past,
    })
  );

  // Member CANNOT read audit_logs (stealth internal only)
  await assertFails(aliceDb.collection("audit_logs").doc("log_1").get());
  await assertFails(aliceDb.collection("audit_logs").get());

  // Admin CAN read audit_logs, nobody can update or delete
  await assertSucceeds(adminDb.collection("audit_logs").get());
  await assertFails(adminDb.collection("audit_logs").doc("log_1").update({ summary: "Edited" }));
  await assertFails(adminDb.collection("audit_logs").doc("log_1").delete());
});

test("OTP challenges & admins marker docs are locked from all client writes", async () => {
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();
  await assertFails(adminDb.collection("otp_challenges").doc("abc").get());
  await assertFails(adminDb.collection("otp_challenges").doc("abc").set({ otpHash: "x" }));
  await assertFails(adminDb.collection("admins").doc(OTHER_UID).set({ active: true, email: OTHER_EMAIL }));
});
