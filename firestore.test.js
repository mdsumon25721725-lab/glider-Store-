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
const APPROVED_UID = "member_uploader_2";
const APPROVED_EMAIL = "uploader@glider.top";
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

test("Domain enforcement: non-@glider.top account cannot submit APKs, review, or create member profiles", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("published_apps").doc("app_live").set(validPublishedAppPayload("sub_1", ADMIN_UID));
  });
  const outsiderDb = memberCtx(OUTSIDER_UID, OUTSIDER_EMAIL, true).firestore();
  await assertFails(
    outsiderDb.collection("pending_submissions").doc("sub_out").set(validSubmissionPayload(OUTSIDER_UID, OUTSIDER_EMAIL, "sub_out"))
  );
  await assertFails(
    outsiderDb.collection("published_apps").doc("app_live").collection("reviews").doc(OUTSIDER_UID).set({
      reviewerUid: OUTSIDER_UID,
      reviewerName: "Outsider",
      rating: 5,
      comment: "Spam",
      positive: true,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Upload Access lock: regular member blocked from uploading until admin grants uploadAccess", async () => {
  const past = new Date(Date.now() - 2000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(MEMBER_UID).set({
      uid: MEMBER_UID,
      email: MEMBER_EMAIL,
      displayName: "Alice",
      role: "member",
      status: "active",
      uploadAccess: false,
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("users").doc(APPROVED_UID).set({
      uid: APPROVED_UID,
      email: APPROVED_EMAIL,
      displayName: "Approved Dev",
      role: "member",
      status: "active",
      uploadAccess: true,
      createdAt: past,
      updatedAt: past,
    });
  });

  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const approvedDb = memberCtx(APPROVED_UID, APPROVED_EMAIL).firestore();
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();

  // Regular member without uploadAccess CANNOT self-grant uploadAccess or create submission
  await assertFails(aliceDb.collection("users").doc(MEMBER_UID).update({ uploadAccess: true, updatedAt: new Date(Date.now() - 500) }));
  await assertFails(
    aliceDb.collection("pending_submissions").doc("sub_denied").set(validSubmissionPayload(MEMBER_UID, MEMBER_EMAIL, "sub_denied"))
  );

  // Approved member CAN submit to own path
  await assertSucceeds(
    approvedDb.collection("pending_submissions").doc("sub_101").set(validSubmissionPayload(APPROVED_UID, APPROVED_EMAIL, "sub_101"))
  );

  // Admin can grant uploadAccess to Alice
  await assertSucceeds(
    adminDb.collection("users").doc(MEMBER_UID).update({ uploadAccess: true, updatedAt: new Date(Date.now() - 500) })
  );
  await assertSucceeds(
    aliceDb.collection("pending_submissions").doc("sub_alice").set(validSubmissionPayload(MEMBER_UID, MEMBER_EMAIL, "sub_alice"))
  );
});

test("Ratings & reviews: public read, @glider.top member can write/update own review, cannot spoof others", async () => {
  const past = new Date(Date.now() - 2000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("published_apps").doc("app_live").set(validPublishedAppPayload("sub_1", ADMIN_UID));
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const bobDb = memberCtx(APPROVED_UID, APPROVED_EMAIL).firestore();

  await assertSucceeds(
    aliceDb.collection("published_apps").doc("app_live").collection("reviews").doc(MEMBER_UID).set({
      reviewerUid: MEMBER_UID,
      reviewerName: "Alice",
      rating: 5,
      comment: "Super smooth and fast app!",
      positive: true,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Unauthenticated public catalog visitor can read reviews
  await assertSucceeds(unauthDb.collection("published_apps").doc("app_live").collection("reviews").get());

  // Bob cannot overwrite Alice's review
  await assertFails(
    bobDb.collection("published_apps").doc("app_live").collection("reviews").doc(MEMBER_UID).update({
      rating: 1,
      comment: "Hijack",
      positive: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Invalid rating (>5) rejected
  await assertFails(
    bobDb.collection("published_apps").doc("app_live").collection("reviews").doc(APPROVED_UID).set({
      reviewerUid: APPROVED_UID,
      reviewerName: "Bob",
      rating: 6,
      comment: "Invalid",
      positive: true,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Audit logs: append-only for members, admin-only reads, zero spoofing of admin events", async () => {
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const adminDb = memberCtx(ADMIN_UID, ADMIN_EMAIL).firestore();
  const past = new Date(Date.now() - 1000);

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

  await assertFails(aliceDb.collection("audit_logs").doc("log_1").get());
  await assertFails(aliceDb.collection("audit_logs").get());
  await assertSucceeds(adminDb.collection("audit_logs").get());
  await assertFails(adminDb.collection("audit_logs").doc("log_1").update({ summary: "Edited" }));
  await assertFails(adminDb.collection("audit_logs").doc("log_1").delete());
});

test("Users cannot self-assign uploadAccess or admin role on account creation", async () => {
  const aliceDb = memberCtx(MEMBER_UID, MEMBER_EMAIL).firestore();
  const past = new Date(Date.now() - 2000);
  await assertFails(
    aliceDb.collection("users").doc(MEMBER_UID).set({
      uid: MEMBER_UID,
      email: MEMBER_EMAIL,
      displayName: "Alice",
      role: "member",
      status: "active",
      uploadAccess: true,
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(MEMBER_UID).set({
      uid: MEMBER_UID,
      email: MEMBER_EMAIL,
      displayName: "Alice",
      role: "member",
      status: "active",
      uploadAccess: false,
      createdAt: past,
      updatedAt: past,
    })
  );
});
