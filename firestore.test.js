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

test("Unauthenticated user cannot list, read, or write conversations or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1").set({
      userId: ALICE_UID,
      title: "Unauthorized",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Authenticated owner can create, list, update, and delete conversations and messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Create conversation (no @DocumentId `id` field in payload)
  const convRef = aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1");
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Kotlin Coroutines Guide",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "Explain structured concurrency",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // List conversations ordered by updatedAt
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").orderBy("updatedAt", "desc").get()
  );

  // Create user message inside conversation
  const msgRef = convRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      userId: ALICE_UID,
      conversationId: "conv_1",
      role: "user",
      content: "Explain structured concurrency",
      modelId: "gemini-3.8-flash",
      modelName: "Gemini 3.8 Flash",
      messageType: "text",
      hasAttachment: false,
      createdAt: now,
    })
  );

  // Create assistant message with optional fields omitted
  const msg2Ref = convRef.collection("messages").doc("msg_2");
  await assertSucceeds(
    msg2Ref.set({
      userId: ALICE_UID,
      conversationId: "conv_1",
      role: "assistant",
      content: "Structured concurrency ensures...",
      modelId: "gemini-3.8-flash",
      modelName: "Gemini 3.8 Flash",
      messageType: "text",
      hasAttachment: false,
      createdAt: new Date(Date.now() - 3000),
    })
  );

  // Partial update on assistant message (streaming finalization)
  await assertSucceeds(
    msg2Ref.update({
      content: "Structured concurrency ensures child coroutines complete before their parent scope.",
    })
  );

  // Partial update on conversation metadata
  await assertSucceeds(
    convRef.update({
      lastMessagePreview: "Structured concurrency ensures child coroutines...",
      messageCount: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // List messages ordered by createdAt
  await assertSucceeds(
    convRef.collection("messages").orderBy("createdAt", "asc").get()
  );

  // Delete message & conversation
  await assertSucceeds(msgRef.delete());
  await assertSucceeds(convRef.delete());
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's chats", async () => {
  const now = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_alice").set({
      userId: ALICE_UID,
      title: "Private Chat",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "Secret",
      messageCount: 1,
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_alice")
      .collection("messages").doc("msg_alice").set({
        userId: ALICE_UID,
        conversationId: "conv_alice",
        role: "user",
        content: "My secret prompt",
        modelId: "gemini-3.8-flash",
        modelName: "Gemini 3.8 Flash",
        messageType: "text",
        hasAttachment: false,
        createdAt: now,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_alice").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_alice").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_alice")
      .collection("messages").doc("msg_alice").get()
  );
});

test("Schema validation rejects ghost fields, immutable mutation, future timestamps, and orphaned messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Reject ghost field `id` or `isAdmin`
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_bad_id").set({
      id: "conv_bad_id",
      userId: ALICE_UID,
      title: "Bad ID",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_future").set({
      userId: ALICE_UID,
      title: "Future",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject orphaned message without parent conversation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("missing_conv")
      .collection("messages").doc("orphan_msg").set({
        userId: ALICE_UID,
        conversationId: "missing_conv",
        role: "user",
        content: "Orphan",
        modelId: "gemini-3.8-flash",
        modelName: "Gemini 3.8 Flash",
        messageType: "text",
        hasAttachment: false,
        createdAt: now,
      })
  );

  // Create valid conversation then test immutable createdAt protection
  const convRef = aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_valid");
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Valid Chat",
      modelId: "gemini-3.8-flash",
      lastMessagePreview: "",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    convRef.update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Accept valid video generation message with 16:9 or 9:16 aspect ratio
  await assertSucceeds(
    convRef.collection("messages").doc("msg_video_ok").set({
      userId: ALICE_UID,
      conversationId: "conv_valid",
      role: "assistant",
      content: "Generated video",
      modelId: "gemini-omni-1.2-flash",
      modelName: "Gemini Omni 1.2 Flash",
      messageType: "video",
      hasAttachment: true,
      videoPrompt: "A glowing crystal waterfall",
      localVideoPath: "/data/user/0/com.aistudio.prismchat.vmqrzw/files/videos/vid_1.mp4",
      videoAspectRatio: "9:16",
      createdAt: now,
    })
  );

  // Reject invalid videoAspectRatio enum value
  await assertFails(
    convRef.collection("messages").doc("msg_video_bad_ratio").set({
      userId: ALICE_UID,
      conversationId: "conv_valid",
      role: "assistant",
      content: "Generated video",
      modelId: "gemini-omni-1.2-flash",
      modelName: "Gemini Omni 1.2 Flash",
      messageType: "video",
      hasAttachment: true,
      videoPrompt: "A glowing crystal waterfall",
      localVideoPath: "/data/user/0/com.aistudio.prismchat.vmqrzw/files/videos/vid_2.mp4",
      videoAspectRatio: "4:3",
      createdAt: now,
    })
  );
});

