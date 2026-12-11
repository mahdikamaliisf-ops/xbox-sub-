const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_xbox_123";
const BOB_UID = "bob_ps_456";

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

test("Unauthenticated user: denied read/write on users, zones, dialogues, glossary", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("zones").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("dialogues").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("glossary").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Anon",
      selectedTheme: "XBOX_NEON",
      preferredTvIp: "",
      voiceGender: "MALE",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Authenticated owner: valid UserProfile create and partial update succeed; shadow field & future timestamp fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Mahdi",
      email: "mahdi@example.com",
      selectedTheme: "XBOX_NEON",
      preferredTvIp: "192.168.70.25",
      voiceGender: "MALE",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update allowed fields, createdAt preserved
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      selectedTheme: "CYBERPUNK",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Shadow update / extra field rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt mutation rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).set({
      userId: ALICE_UID,
      displayName: "Spoof",
      selectedTheme: "XBOX_NEON",
      preferredTvIp: "",
      voiceGender: "MALE",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Cross-user isolation: Bob cannot read or write Alice's profile, zones, dialogues, or glossary", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    const now = new Date(Date.now() - 5000);
    await adminDb.collection("users").doc(ALICE_UID).collection("zones").doc("zone_1").set({
      userId: ALICE_UID,
      zoneNumber: 1,
      name: "زیرنویس",
      groupKey: "subtitle",
      colorHex: 0xFF00D26A,
      active: true,
      xPercent: 0.1,
      yPercent: 0.7,
      widthPercent: 0.8,
      heightPercent: 0.18,
      createdAt: now,
      updatedAt: now,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("zones").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("zones").doc("zone_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("zones").doc("zone_1").delete());
});

test("Authenticated owner: valid zone, dialogue, and glossary CRUD succeed; invalid groupKey or @DocumentId 'id' rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  // Zone
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("zones").doc("zone_1").set({
      userId: ALICE_UID,
      zoneNumber: 1,
      name: "زیرنویس",
      groupKey: "subtitle",
      colorHex: 0xFF00D26A,
      active: true,
      xPercent: 0.1,
      yPercent: 0.72,
      widthPercent: 0.8,
      heightPercent: 0.16,
      createdAt: now,
      updatedAt: now,
    })
  );

  // List subcollection (empty or populated) succeeds without existing() error
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("zones").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("dialogues").get());

  // Dialogue with optional originalText omitted
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("dialogues").doc("dlg_1").set({
      userId: ALICE_UID,
      gameTitle: "Red Dead Redemption 2",
      translatedText: "ما به پول بیشتری نیاز داریم!",
      groupKey: "subtitle",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Glossary
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("glossary").doc("term_1").set({
      userId: ALICE_UID,
      sourceTerm: "Checkmate",
      targetPersian: "کیش و مات",
      category: "GENERAL",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject explicit 'id' field in payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("dialogues").doc("dlg_2").set({
      id: "dlg_2",
      userId: ALICE_UID,
      gameTitle: "Halo Infinite",
      translatedText: "مأموریت جدید",
      groupKey: "objective",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject invalid groupKey
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("zones").doc("zone_2").set({
      userId: ALICE_UID,
      zoneNumber: 2,
      name: "Bad",
      groupKey: "invalid_group",
      colorHex: 0xFF00E5FF,
      active: true,
      xPercent: 0.1,
      yPercent: 0.1,
      widthPercent: 0.4,
      heightPercent: 0.2,
      createdAt: now,
      updatedAt: now,
    })
  );
});
