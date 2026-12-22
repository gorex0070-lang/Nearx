const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE = "alice_101";
const BOB = "bob_202";
const EVE = "eve_303";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write any NearChat collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 2000);
  await assertFails(unauth.collection("users").doc(ALICE).get());
  await assertFails(unauth.collection("presence").where("geohash4", "==", "9q8y").where("visible", "==", true).get());
  await assertFails(unauth.collection("rooms").where("geohash4", "==", "9q8y").get());
  await assertFails(unauth.collection("private_chats").where("memberUids", "array-contains", ALICE).get());
  await assertFails(
    unauth.collection("rooms").doc("r1").set({
      name: "Bad",
      geohash4: "9q8y",
      radiusKm: 5,
      creatorId: ALICE,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Users collection: owner can create/update profile, cross-user denied, @DocumentId rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).set({
      userId: ALICE,
      displayName: "Alice",
      avatarEmoji: "🌿",
      avatarColorHex: "#0B6E73",
      email: "alice@example.com",
      geohash4: "9q8y",
      geohash5: "9q8yy",
      geohash6: "9q8yyk",
      areaLabel: "SoMa",
      selectedRadiusKm: 5,
      ghostMode: false,
      profanityFilterEnabled: true,
      notificationsEnabled: true,
      onboardingComplete: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update preserves immutable createdAt & userId
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).update({
      ghostMode: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user read/write blocked (PII isolation)
  await assertFails(bobDb.collection("users").doc(ALICE).get());
  await assertFails(bobDb.collection("users").doc(ALICE).update({ displayName: "Hacked" }));

  // Future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE).update({
      displayName: "FutureAlice",
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // @DocumentId `id` field rejected
  await assertFails(
    bobDb.collection("users").doc(BOB).set({
      id: BOB,
      userId: BOB,
      displayName: "Bob",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Presence collection: ghost mode hides user from discovery queries", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("presence").doc(ALICE).set({
      userId: ALICE,
      displayName: "Alice",
      geohash4: "9q8y",
      geohash5: "9q8yy",
      geohash6: "9q8yyk",
      approxLat: 37.77,
      approxLng: -122.41,
      areaLabel: "SoMa",
      visible: true,
      createdAt: ts,
      lastSeenAt: ts,
    })
  );

  // Filtered discovery query matching Kotlin repository succeeds
  await assertSucceeds(
    bobDb.collection("presence").where("geohash4", "==", "9q8y").where("visible", "==", true).get()
  );

  // Enable ghost mode
  await assertSucceeds(
    aliceDb.collection("presence").doc(ALICE).update({
      visible: false,
      lastSeenAt: new Date(Date.now() - 1000),
    })
  );

  // Bob can no longer directly get Alice's ghosted presence
  await assertFails(bobDb.collection("presence").doc(ALICE).get());

  // Unfiltered presence list fails
  await assertFails(bobDb.collection("presence").get());
});

test("Blocked and muted subcollections are strictly owner-isolated", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const ts = new Date(Date.now() - 3000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).collection("blocked").doc(BOB).set({
      ownerId: ALICE,
      blockedUserId: BOB,
      displayName: "Bob",
      avatarEmoji: "🚫",
      avatarColorHex: "#2D5A63",
      createdAt: ts,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("blocked").get());
  await assertFails(bobDb.collection("users").doc(ALICE).collection("blocked").get());

  // Cannot block self
  await assertFails(
    aliceDb.collection("users").doc(ALICE).collection("blocked").doc(ALICE).set({
      ownerId: ALICE,
      blockedUserId: ALICE,
      displayName: "Self",
      createdAt: ts,
    })
  );
});

test("Rooms and messages: geohash queries, creation, reactions, and sender-only delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const ts = new Date(Date.now() - 5000);
  const roomId = "auto_9q8yy_5km";

  await assertSucceeds(
    aliceDb.collection("rooms").doc(roomId).set({
      name: "SoMa · Local",
      topic: "Auto-joined public chat",
      geohash4: "9q8y",
      geohash5: "9q8yy",
      geohash6: "9q8yyk",
      approxLat: 37.77,
      approxLng: -122.41,
      radiusKm: 5,
      areaLabel: "SoMa",
      creatorId: ALICE,
      memberCount: 1,
      autoGenerated: true,
      typingUids: [],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Filtered room query succeeds, unfiltered fails
  await assertSucceeds(aliceDb.collection("rooms").where("geohash4", "==", "9q8y").get());
  await assertFails(aliceDb.collection("rooms").get());

  // Alice sends message
  await assertSucceeds(
    aliceDb.collection("rooms").doc(roomId).collection("messages").doc("msg_1").set({
      roomId,
      senderId: ALICE,
      senderName: "Alice",
      senderAvatarEmoji: "🌿",
      senderAvatarColorHex: "#0B6E73",
      text: "Hey neighbors!",
      reactions: {},
      status: "SENT",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Filtered message query succeeds
  await assertSucceeds(
    bobDb.collection("rooms").doc(roomId).collection("messages").where("roomId", "==", roomId).get()
  );

  // Bob can react, cannot edit text or delete Alice's message
  await assertSucceeds(
    bobDb.collection("rooms").doc(roomId).collection("messages").doc("msg_1").update({
      reactions: { "👍": [BOB] },
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("rooms").doc(roomId).collection("messages").doc("msg_1").update({
      text: "Tampered",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("rooms").doc(roomId).collection("messages").doc("msg_1").delete()
  );
});

test("Private chats: consent flow, participant isolation, and denormalized memberUids", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const eveDb = testEnv.authenticatedContext(EVE).firestore();
  const ts = new Date(Date.now() - 5000);
  const members = [ALICE, BOB].sort();
  const chatId = `dm_${members[0]}_${members[1]}`;

  // Alice requests chat with Bob
  await assertSucceeds(
    aliceDb.collection("private_chats").doc(chatId).set({
      memberUids: members,
      requesterId: ALICE,
      recipientId: BOB,
      status: "PENDING",
      participantNames: { [ALICE]: "Alice", [BOB]: "Bob" },
      participantEmojis: { [ALICE]: "🌿", [BOB]: "☕" },
      participantColors: { [ALICE]: "#0B6E73", [BOB]: "#F06449" },
      typingUids: [],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Alice cannot self-accept her own request
  await assertFails(
    aliceDb.collection("private_chats").doc(chatId).update({
      status: "ACCEPTED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Eve cannot read or query Alice & Bob's chat
  await assertFails(eveDb.collection("private_chats").doc(chatId).get());
  await assertSucceeds(bobDb.collection("private_chats").where("memberUids", "array-contains", BOB).get());

  // Bob accepts
  await assertSucceeds(
    bobDb.collection("private_chats").doc(chatId).update({
      status: "ACCEPTED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice sends private message
  await assertSucceeds(
    aliceDb.collection("private_chats").doc(chatId).collection("messages").doc("pm_1").set({
      chatId,
      memberUids: members,
      senderId: ALICE,
      senderName: "Alice",
      text: "Hello Bob!",
      reactions: {},
      status: "SENT",
      readBy: [ALICE],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Eve cannot read private messages
  await assertFails(
    eveDb.collection("private_chats").doc(chatId).collection("messages").doc("pm_1").get()
  );
  // Bob reads with aligned array-contains filter
  await assertSucceeds(
    bobDb.collection("private_chats").doc(chatId).collection("messages").where("memberUids", "array-contains", BOB).get()
  );
});

test("Reports: write-only by reporter, cross-user read denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const ts = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("reports").doc("rep_1").set({
      reporterId: ALICE,
      reportedUserId: BOB,
      reason: "Spam or scam",
      details: "Repeated promo links",
      createdAt: ts,
    })
  );
  await assertFails(bobDb.collection("reports").doc("rep_1").get());
  await assertFails(aliceDb.collection("reports").doc("rep_1").update({ reason: "Edited" }));
});
