const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");
const { test, describe, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");

const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-pulsehor-dda5d7ee-b99c-4b79-ad94-99c0991aeda9";
const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

let testEnv;

function dbFor(uid) {
  if (!uid) {
    return testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  }
  return testEnv.authenticatedContext(uid).firestore(DATABASE_ID);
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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

describe("Partha AI Firestore Security Rules", () => {
  const pastTime = (offsetMs = 2000) => new Date(Date.now() - offsetMs);

  const validUserDoc = (uid) => ({
    userId: uid,
    displayName: "Dibyendu",
    email: "dev@example.com",
    preferredMode: "search",
    firebaseAiConnected: true,
    createdAt: pastTime(5000),
    updatedAt: pastTime(5000),
  });

  const validThreadDoc = (uid) => ({
    userId: uid,
    title: "Android 17 SDK notes",
    mode: "chat",
    lastPrompt: "How do I target Android 17?",
    lastReply: "Use compileSdk 37 and targetSdk 37.",
    messageCount: 2,
    createdAt: pastTime(5000),
    updatedAt: pastTime(5000),
  });

  test("unauthenticated users cannot read, list, or write /users or /partha_threads", async () => {
    const anonDb = dbFor(null);
    await assertFails(anonDb.collection("users").doc(ALICE_UID).get());
    await assertFails(anonDb.collection("users").get());
    await assertFails(anonDb.collection("users").doc(ALICE_UID).set(validUserDoc(ALICE_UID)));
    await assertFails(
      anonDb.collection("users").doc(ALICE_UID).collection("partha_threads").doc("t1").get()
    );
    await assertFails(
      anonDb.collection("users").doc(ALICE_UID).collection("partha_threads").get()
    );
  });

  test("owner can create, read, update, and delete own ParthaUserWorkspace", async () => {
    const aliceDb = dbFor(ALICE_UID);
    const ref = aliceDb.collection("users").doc(ALICE_UID);

    await assertSucceeds(ref.set(validUserDoc(ALICE_UID)));
    const snap = await assertSucceeds(ref.get());
    assert.equal(snap.exists, true);
    assert.equal(snap.data().displayName, "Dibyendu");

    await assertSucceeds(
      ref.update({
        preferredMode: "chat",
        firebaseAiConnected: true,
        updatedAt: pastTime(100),
      })
    );

    await assertSucceeds(ref.delete());
  });

  test("users cannot read, write, list, or delete another user's workspace or threads", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore(DATABASE_ID);
      await adminDb.collection("users").doc(ALICE_UID).set(validUserDoc(ALICE_UID));
      await adminDb
        .collection("users")
        .doc(ALICE_UID)
        .collection("partha_threads")
        .doc("t1")
        .set(validThreadDoc(ALICE_UID));
    });

    const bobDb = dbFor(BOB_UID);
    await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
    await assertFails(bobDb.collection("users").get());
    await assertFails(bobDb.collection("users").doc(ALICE_UID).set(validUserDoc(BOB_UID)));
    await assertFails(
      bobDb.collection("users").doc(ALICE_UID).update({
        displayName: "Hacked",
        updatedAt: pastTime(100),
      })
    );
    await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
    await assertFails(
      bobDb.collection("users").doc(ALICE_UID).collection("partha_threads").doc("t1").get()
    );
    await assertFails(
      bobDb.collection("users").doc(ALICE_UID).collection("partha_threads").get()
    );
  });

  test("rejects tampered userId, extra keys, invalid mode, future timestamps, or immutable field changes", async () => {
    const aliceDb = dbFor(ALICE_UID);
    const ref = aliceDb.collection("users").doc(ALICE_UID);

    // Spoofed userId
    await assertFails(ref.set(validUserDoc(BOB_UID)));

    // Invalid enum mode
    await assertFails(
      ref.set({
        ...validUserDoc(ALICE_UID),
        preferredMode: "admin_shell",
      })
    );

    // Unexpected extra key
    await assertFails(
      ref.set({
        ...validUserDoc(ALICE_UID),
        role: "admin",
      })
    );

    // Future timestamp rejected
    await assertFails(
      ref.set({
        ...validUserDoc(ALICE_UID),
        createdAt: new Date(Date.now() + 60000),
      })
    );

    // Empty displayName
    await assertFails(
      ref.set({
        ...validUserDoc(ALICE_UID),
        displayName: "",
      })
    );

    // Create valid doc, then test immutability of createdAt & userId
    await assertSucceeds(ref.set(validUserDoc(ALICE_UID)));
    await assertFails(
      ref.update({
        userId: BOB_UID,
        updatedAt: pastTime(100),
      })
    );
    await assertFails(
      ref.update({
        createdAt: new Date(0),
        updatedAt: pastTime(100),
      })
    );
  });

  test("owner can create, ordered-list, get, update, and delete own partha_threads with schema validation", async () => {
    const aliceDb = dbFor(ALICE_UID);
    const threadsCol = aliceDb.collection("users").doc(ALICE_UID).collection("partha_threads");
    const threadRef = threadsCol.doc("sess_101");

    await assertSucceeds(threadRef.set(validThreadDoc(ALICE_UID)));
    await assertSucceeds(threadRef.get());

    const listSnap = await assertSucceeds(
      threadsCol.orderBy("updatedAt", "desc").limit(20).get()
    );
    assert.equal(listSnap.size, 1);

    await assertSucceeds(
      threadRef.update({
        title: "Updated title",
        messageCount: 4,
        updatedAt: pastTime(100),
      })
    );

    // Negative messageCount rejected
    await assertFails(
      threadRef.update({
        messageCount: -1,
        updatedAt: pastTime(100),
      })
    );

    // Invalid document ID rejected
    await assertFails(threadsCol.doc("bad.id!").set(validThreadDoc(ALICE_UID)));

    await assertSucceeds(threadRef.delete());
  });
});
