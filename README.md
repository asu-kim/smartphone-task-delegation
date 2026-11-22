# Task-scoped calendar delegation on Android

Three installed apps let the owner approve three half-hour slots and authorize a scheduling helper to receive the first available one. The demo fixture has appointments at 10:00 and 14:00 UTC on 15 March 2027. The helper should display **Slot received · 11:00 UTC**. [Recorded helper screen](evidence/helper-result.png)

## Run the demo in Android Studio

1. In Device Manager, start the API 37 ARM64 **Pixel 10 Pro XL** AVD named `Pixel_10_Pro_XL`. Use this AVD for synthetic research data. The scripts select it by AVD name, API and ABI even when other devices are attached. A separately named equivalent research AVD can be selected with `RESEARCH_AVD`.
2. From this repository, run `./scripts/setup-demo.sh`. It starts the research Auth, runs the host privilege example on first provision, builds the debug apps and JVM tests, installs each app, provisions its own credentials and prints its OS UID and calendar grants. Keep the Mac awake while using the demo. The first run downloads public dependencies and the model.
3. In Android Studio choose **File → Open** and select this directory as a Gradle project. If it is already open as a plain folder, link `settings.gradle` as a Gradle project. Use the bundled Studio JDK 25, the Gradle wrapper and the `debug` variant. Select **broker** in the run configuration, the Pixel as the device, and click **Run**. You can also launch **Calendar broker** from the emulator's app drawer.
4. Tap **Prepare demo calendar**. Wait for **Verified · 10:00 busy · 11:00 free · 14:00 busy**. Tap **Open scheduling assistant → Review meeting times**. The broker presents the three ordered candidates, the helper identity, a ten-minute deadline and one use. Tap **Approve one use**.
5. Tap **Delegate to helper** in the assistant, then **Receive selected slot** in the helper. A second receipt attempt displays the broker's used-task denial. To try cancellation, start a new approval, delegate, then go back to the assistant before receiving. Tap **Cancel approval**. The assistant displays the broker's decision and the SST revocation outcome. **Retry revocation** repeats the policy request.
6. For a model-driven request choose **Use on-device model** in place of **Review meeting times**. The assistant routes a fixed meeting request through MiniLM, then opens the same broker approval. The scripted path is the default.

On the recorded emulator the identities were as follows. Android assigns the numeric UIDs on installation. [Package-manager observations](evidence/pixel-api37/identities.json)

| App module | Application ID | UID | SST entity / group | Calendar permission |
|---|---|---:|---|---|
| Assistant | org.example.calendar.assistant | 10232 | cal.assistant / Assistant | None |
| Helper | org.example.calendar.helper | 10233 | cal.helper / Helper | None |
| Broker | org.example.calendar.broker | 10234 | cal.broker / Schedule | Read and write |

## Reproduce the measurements

Run this from the project root with the research AVD booted.

```sh
./scripts/run-emulator-study.sh
```

The command connects to or starts Auth, checks the local model files, builds the debug and benchmark APKs and tests, installs the benchmark apps, drives owner approvals on screen, and exports the experiment. It reinstalls the debug apps and finishes by exercising the visible demo. Each invocation writes a new directory under `.local/runs/` and prints its path. An optional first argument names a new output directory. Running the benchmark takes control of the emulator screen and finishes or cancels the previous synthetic task. An interrupted capture keeps its directory.

To regenerate the published table from the saved helper observations, run the following commands. The comparison uses Python's standard library and needs only the recording.

```sh
python3 scripts/compare.py evidence/pixel-api37/observations.jsonl .local/recomputed
diff -u evidence/pixel-api37/comparison.csv .local/recomputed/comparison.csv
```

The recorded comparison is below. A pair is eligible when two different busy masks give the same first available slot. A different payload means a byte difference in the helper's decrypted UTF-8 reply. All task, key, and trial identifiers are outside those bytes. The eight masks make four answer groups of sizes 4, 2, 1 and 1. This yields seven eligible unordered pairs. [Measured table](evidence/pixel-api37/comparison.csv) · [Individual pairs](evidence/pixel-api37/pairs.csv)

| Helper interface | Correct | Distinct payloads | Same-answer pairs distinguished |
|---|---:|---:|---:|
| Event rows | 8/8 | 8 | 7/7 |
| Free/busy | 8/8 | 8 | 7/7 |
| Selected slot | 8/8 | 4 | 0/7 |

The two broader response serializers and the fixture and probe services are part of the `benchmark` build. Every comparison uses the same approval UI, assistant and helper packages, candidate order, calendars, service grants and peer protocol. The row mode includes the full provider projection for matching events. The protected build accepts a task handle and returns a single slot field. Provider column sets and local event IDs can affect byte lengths on a different system image.

The recorded access trials cover an approved task delivered before grant, successful fresh redemption, a second attempt, wrong SST recipient, wrong Binder caller, changed order, expiry, owner cancellation, and concurrency. The post-revoke test requests a new key from Auth and separately redeems over a session established before cancellation. The concurrent case issues two Binder requests from separate threads over two authenticated peer sessions. Trial observations are written before assertions and each case has its own cleanup. The model record is a separate intent-routing request with two anchor embeddings. The comparison table uses 24 scripted trials. [Device observations](evidence/pixel-api37/observations.jsonl) · [Redacted Auth requests](evidence/pixel-api37/auth-trace.jsonl) · [Host privilege example](evidence/pixel-api37/host-example.json)

## Build and dependencies

The tested Mac used Android Studio Rabbit 2 with JBR 25, Gradle 9.4.1, AGP 9.2.0, SDK platform 37.0 and Build Tools 36.0.0. The apps compile against API 37, target API 35 and emit Java 17 bytecode. Install Platform Tools, Emulator, and an API 37 ARM64 system image through SDK Manager. Host setup uses Git, Python 3, Node.js with npm, Maven, OpenSSL, curl, and JDK 17 for Auth. On macOS the defaults are the Studio JBR, the normal user Android SDK, and Homebrew's openjdk@17. Use `STUDIO_JDK`, `ANDROID_HOME`, and `AUTH_JAVA_HOME` for other installations. [Run manifest and source digest](evidence/pixel-api37/manifest.json)

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew assembleDebug testDebugUnitTest
./gradlew assembleBenchmark :assistant:assembleBenchmarkAndroidTest
```

The official Gradle wrapper includes its JAR, Unix and Windows launchers, and a pinned distribution checksum. Gradle bundles the pinned SST public client as an app asset. The setup script provisions private files separately using `adb run-as` for the receiving package. Model weights reside in the assistant's private files. Generated Auth state, build logs, model downloads, and research keys are in the ignored, owner-only `.local/` tree. The study exports only its synthetic records, configuration, status and allow-listed Auth fields.

## Auth and the application boundary

SST v2.1.0 pins the C example at `cf95b850ec6eb23368f277593a7f632fa98b1ee4`. That example requests a key and opens a secure peer session. Its public C header and the legacy Android example lack the Node client's privilege grant/revoke entry points. This project uses the Node entity library and Java Auth from the same `9831f2c044f5b63a93c20fab59f1e7fa4ed48c13` release. Javet embeds the client inside each Android process. A small tracked patch binds SST listeners to loopback, pins floating Maven dependencies, and verifies the nonce in the privilege acknowledgment. The authenticated handshake and encrypted peer records are the upstream implementations. [SST release](https://github.com/iotauth/iotauth/tree/v2.1.0) · [C reference](https://github.com/iotauth/sst-c-api/tree/cf95b850ec6eb23368f277593a7f632fa98b1ee4/examples/server_client_example) · [Build patch](sst/loopback.patch)

Auth listens on Mac loopback. Emulator clients reach it at `10.0.2.2:24970`. It receives authorization and key requests. The helper and broker communicate over the emulator's own `127.0.0.1:24980`. The grantor's group-wide permission has a bounded lifetime. A distinct session-key validity period lets the study test local expiry and cancellation on an already authenticated session. The broker queries only its local synthetic calendar, enforces the approved task in SQLite, and commits a use before sending its reply.

The broker maps the kernel-reported Binder UID to a package with the expected signer. Its single-use ticket binds the task, key ID, and caller. Inside the authenticated SST channel the client signs these values and the requested order with an Ed25519 key derived using a domain-separated HKDF from that entity's distribution MAC key. The broker verifies with the public key provisioned for the sending principal and its live session's key ID. An authorized session held by the assistant still fails the helper-recipient check. The helper and assistant have no direct provider privileges.

The model route uses ONNX Runtime Android 1.23.2 and the public quantized all-MiniLM-L6-v2 weights. It shares the ONNX/MiniLM approach of the contextual app prototype and implements a fresh, local intent router. It embeds the request and two intent examples, uses mean pooling and cosine similarity, and does not read calendar information. Upstream runtime and model documentation describe their respective contributions. [ONNX Runtime](https://onnxruntime.ai/docs/tutorials/mobile/) · [Pinned model](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/tree/1110a243fdf4706b3f48f1d95db1a4f5529b4d41) · [Javet](https://github.com/caoccao/Javet)

If the emulator is unavailable, start the named AVD in Device Manager and rerun the command. If Studio syncs but a fresh installation lacks credentials, run `./scripts/setup-demo.sh` to provision the three installed apps. Local Auth startup diagnostics are in `.local/provision.log` and `.local/auth.log`. These verbose logs stay with the private Auth state.
