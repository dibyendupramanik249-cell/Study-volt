const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any user or group documents", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("study_plans").get());
  await assertFails(unauth.collection("study_groups").get());
  await assertFails(unauth.collection("group_invites").doc("STUDY1").get());
});

test("User profile, study plans, encrypted notes, encrypted books, and logs enforce owner isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      dailyGoalMinutes: 60,
      notifyLeadMinutes: 30,
      preferredNotifyHour: 19,
      preferredNotifyMinute: 0,
      currentStreak: 3,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user PII read denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Shadow update with ghost field denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Study plan create + partial update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("study_plans").doc("plan_1").set({
      userId: ALICE_UID,
      title: "Linear Algebra Ch 3",
      subject: "Mathematics",
      dueAtMillis: Date.now() + 86400000,
      durationMinutes: 45,
      completed: false,
      notifyEnabled: true,
      notifyLeadMinutes: 30,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("study_plans").doc("plan_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Encrypted book backup
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("encrypted_books").doc("book_1").set({
      userId: ALICE_UID,
      title: "Calculus Vol 1",
      author: "OpenStax",
      subject: "Mathematics",
      sourceRepo: "OpenLibrary",
      externalId: "OL12345",
      encryptedPayload: "base64ciphertext==",
      iv: "base64iv==",
      checksum: "sha256hex",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("encrypted_books").doc("book_1").get()
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_bad").set({
      userId: ALICE_UID,
      subject: "Physics",
      title: "Optics",
      encryptedContent: "cipher",
      iv: "iv",
      encrypted: true,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: now,
    })
  );
});

test("Collaborative study groups: batch create, invite lookup, member join, and real-time posts", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Batch create group + invite
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("study_groups").doc("grp_1"), {
    ownerId: ALICE_UID,
    name: "Algorithms Squad",
    subject: "Computer Science",
    description: "Weekly DP & Graph practice",
    inviteCode: "ALGO26",
    memberUids: [ALICE_UID],
    createdAt: now,
    updatedAt: now,
  });
  batch.set(aliceDb.collection("group_invites").doc("ALGO26"), {
    groupId: "grp_1",
    ownerId: ALICE_UID,
    groupName: "Algorithms Squad",
    subject: "Computer Science",
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batch.commit());

  // Unfiltered group list query must fail
  await assertFails(bobDb.collection("study_groups").get());
  // Invite list query must fail (only single get allowed)
  await assertFails(bobDb.collection("group_invites").get());

  // Bob looks up invite by exact code and joins
  await assertSucceeds(bobDb.collection("group_invites").doc("ALGO26").get());
  await assertSucceeds(
    bobDb.collection("study_groups").doc("grp_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob queries his groups using array-contains
  await assertSucceeds(
    bobDb.collection("study_groups").where("memberUids", "array-contains", BOB_UID).get()
  );

  // Bob creates a discussion post in grp_1 with matching memberUids
  await assertSucceeds(
    bobDb.collection("study_groups").doc("grp_1").collection("posts").doc("post_1").set({
      groupId: "grp_1",
      authorId: BOB_UID,
      authorName: "Bob",
      title: "Dijkstra Notes",
      body: "Sharing shortest-path summary",
      postType: "NOTE",
      memberUids: [ALICE_UID, BOB_UID],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob queries posts with array-contains
  await assertSucceeds(
    bobDb.collection("study_groups").doc("grp_1").collection("posts")
      .where("memberUids", "array-contains", BOB_UID).get()
  );
});
