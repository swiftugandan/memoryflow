const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

let testEnv;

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

test("unauthenticated users cannot read or write MemoryFlow documents", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("items").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("items").doc("item_1").set({
      userId: ALICE_UID,
      type: "url",
      title: "Unauthorized",
      aiSummary: "",
      enrichmentStatus: "pending",
      bookmarked: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("owner can create, update, query, and delete valid MemoryItem and ProjectLens docs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  const itemRef = aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("item_1");
  await assertSucceeds(
    itemRef.set({
      userId: ALICE_UID,
      type: "url",
      title: "Calm Technology Principles",
      rawUrl: "https://calmtech.com",
      sourceDomain: "calmtech.com",
      userWhisper: "Avoid noisy streak counters",
      aiSummary: "Ambient design principles that respect attention.",
      concepts: ["Calm Technology", "UX"],
      entities: [],
      nuggets: ["Prefer peripheral cues"],
      relatedItemIds: [],
      relatedBridges: [],
      enrichmentStatus: "enriched",
      bookmarked: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    itemRef.update({
      bookmarked: true,
      updatedAt: updated,
    })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("items")
      .orderBy("createdAt", "desc")
      .limit(200)
      .get()
  );

  const projRef = aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1");
  await assertSucceeds(
    projRef.set({
      userId: ALICE_UID,
      title: "Local-First Habit Tracker",
      subtitle: "Calm daily rituals",
      brainDump: "No anxiety streaks",
      notes: [],
      status: "in_progress",
      coverStyle: "forest",
      aiSynthesis: "",
      matchedItemIds: [],
      matchedBridges: [],
      pinnedItemIds: ["item_1"],
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .orderBy("updatedAt", "desc")
      .limit(80)
      .get()
  );

  await assertSucceeds(projRef.delete());
  await assertSucceeds(itemRef.delete());
});

test("cross-user reads, updates, and deletes are strictly denied", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("collisions")
      .doc("col_1")
      .set({
        userId: ALICE_UID,
        itemAId: "a",
        itemATitle: "Item A",
        itemBId: "b",
        itemBTitle: "Item B",
        headline: "Unexpected synthesis",
        synthesis: "Connects acoustics and minimal lighting.",
        conceptTags: ["Audio", "Design"],
        dismissed: false,
        createdAt: now,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceColRef = bobDb.collection("users").doc(ALICE_UID).collection("collisions").doc("col_1");
  await assertFails(aliceColRef.get());
  await assertFails(aliceColRef.update({ dismissed: true }));
  await assertFails(aliceColRef.delete());
});

test("unknown fields, future timestamps, and invalid enums are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const future = new Date(Date.now() + 60000);

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("bad_1").set({
      userId: ALICE_UID,
      type: "url",
      title: "Extra Key",
      aiSummary: "",
      enrichmentStatus: "pending",
      bookmarked: false,
      adminOverride: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("bad_2").set({
      userId: ALICE_UID,
      type: "url",
      title: "Future Date",
      aiSummary: "",
      enrichmentStatus: "pending",
      bookmarked: false,
      createdAt: future,
      updatedAt: future,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").doc("bad_3").set({
      userId: ALICE_UID,
      role: "system",
      text: "Invalid role",
      createdAt: now,
    })
  );
});

test("owner can create, query by threadId, and delete threaded chat messages, while updates and cross-user reads fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const msgRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("chat_messages")
    .doc("msg_thread_1");

  await assertSucceeds(
    msgRef.set({
      userId: ALICE_UID,
      threadId: "thread_project_alpha",
      role: "user",
      text: "How do my calm tech saves apply to this project?",
      citedItemIds: [],
      ideaTags: [],
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("chat_messages")
      .where("threadId", "==", "thread_project_alpha")
      .limit(250)
      .get()
  );

  await assertFails(msgRef.update({ text: "Tampered" }));
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("chat_messages")
      .where("threadId", "==", "thread_project_alpha")
      .get()
  );
  await assertSucceeds(msgRef.delete());
});

test("owner can create document/audio memories and manage chat_threads metadata while cross-user access is denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const docItemRef = aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("doc_1");
  await assertSucceeds(
    docItemRef.set({
      userId: ALICE_UID,
      type: "document",
      title: "Studio Specs PDF",
      aiSummary: "Acoustic panels and cedar framing dimensions.",
      enrichmentStatus: "enriched",
      bookmarked: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  const audioItemRef = aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("audio_1");
  await assertSucceeds(
    audioItemRef.set({
      userId: ALICE_UID,
      type: "audio",
      title: "Morning Walk Voice Idea",
      aiSummary: "Spoken note about ambient lighting sensors.",
      enrichmentStatus: "enriched",
      bookmarked: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  const threadRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("chat_threads")
    .doc("thread_studio");

  await assertSucceeds(
    threadRef.set({
      userId: ALICE_UID,
      threadId: "thread_studio",
      customTitle: "Backyard Studio Brainstorm",
      pinned: true,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    threadRef.update({
      customTitle: "Studio Lighting & Joinery",
      pinned: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read/write on chat_threads must fail
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("chat_threads").doc("thread_studio").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("chat_threads").doc("thread_studio").update({
      pinned: true,
    })
  );

  // Owner cleanup (used by account deletion)
  await assertSucceeds(threadRef.delete());
  await assertSucceeds(docItemRef.delete());
  await assertSucceeds(audioItemRef.delete());
});

test("owner can manage smart_categories and classify items while invalid enums, out-of-range confidence, and cross-user writes fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 4000);
  const updated = new Date(Date.now() - 1000);

  const catRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("smart_categories")
    .doc("cat_arch");

  await assertSucceeds(
    catRef.set({
      userId: ALICE_UID,
      name: "Quiet Architecture",
      description: "Daylight, cedar framing, and acoustic sanctuary craft.",
      iconKey: "architecture",
      colorToken: "forest",
      keywords: ["architecture", "daylight", "cedar"],
      userEdited: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    catRef.update({
      name: "Sanctuary Spaces",
      userEdited: true,
      updatedAt: updated,
    })
  );

  // Cross-user read & write on smart_categories must fail
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("smart_categories").doc("cat_arch").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("smart_categories").doc("cat_arch").delete()
  );

  // Valid MemoryItem classification update succeeds
  const itemRef = aliceDb.collection("users").doc(ALICE_UID).collection("items").doc("cls_item_1");
  await assertSucceeds(
    itemRef.set({
      userId: ALICE_UID,
      type: "text",
      title: "Clerestory Window Study",
      aiSummary: "Diffused north daylight keeps studio acoustics warm.",
      enrichmentStatus: "enriched",
      bookmarked: false,
      categoryId: "cat_arch",
      categoryName: "Sanctuary Spaces",
      intent: "inspiration",
      classificationConfidence: 0.89,
      classificationState: "auto_applied",
      classificationLocked: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Invalid intent enum or out-of-range confidence fails
  await assertFails(
    itemRef.update({
      intent: "random_invalid_intent",
      updatedAt: updated,
    })
  );
  await assertFails(
    itemRef.update({
      classificationConfidence: 1.45,
      updatedAt: updated,
    })
  );

  await assertSucceeds(itemRef.delete());
  await assertSucceeds(catRef.delete());
});

test("owner can persist chat_threads summaries and lazy item_media while invalid payloads and cross-user access fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const later = new Date(Date.now() - 500);

  const threadRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("chat_threads")
    .doc("thread_summary_1");

  await assertSucceeds(
    threadRef.set({
      userId: ALICE_UID,
      threadId: "thread_summary_1",
      autoTitle: "Cedar studio acoustics",
      lastMessagePreview: "Here are 3 acoustic panel notes from your archive...",
      messageCount: 2,
      lastMessageAt: now,
      pinned: false,
      updatedAt: now,
    })
  );

  // Negative messageCount must fail
  await assertFails(
    threadRef.update({
      messageCount: -1,
      updatedAt: later,
    })
  );

  const mediaRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("item_media")
    .doc("item_media_1");

  await assertSucceeds(
    mediaRef.set({
      userId: ALICE_UID,
      itemId: "item_media_1",
      thumbnailBase64: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
      updatedAt: now,
    })
  );

  await assertSucceeds(mediaRef.get());

  // Mismatched itemId must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("item_media")
      .doc("item_media_2")
      .set({
        userId: ALICE_UID,
        itemId: "wrong_id",
        thumbnailBase64: "abc123",
        updatedAt: now,
      })
  );

  // Oversized thumbnail (> 300,000 chars) must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("item_media")
      .doc("item_media_big")
      .set({
        userId: ALICE_UID,
        itemId: "item_media_big",
        thumbnailBase64: "a".repeat(300001),
        updatedAt: now,
      })
  );

  // Cross-user read/write on item_media must fail
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("item_media").doc("item_media_1").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("item_media").doc("item_media_1").delete()
  );

  await assertSucceeds(mediaRef.delete());
  await assertSucceeds(threadRef.delete());
});



