# Selective revocation for smartphone-to-edge agent delegation

The Android broker lets the owner approve a scheduling task and a separate unsent invitation for the same office agent. Both use the same SST service group. The Mac runs Java Auth and a Node process with its own entity credentials. Android holds the calendar, the email returned by the system Contact Picker and the SQLite draft. The office client obtains an opaque task handle and either the first available time or a draft acknowledgment.

## Reproduce the office study

### Galaxy S23 over USB (Android 13 / API 33)

Install the same Mac build dependencies and SDK Platform 37 described below. Enable USB debugging on the phone, connect it with a data cable, authorize the Mac and unlock the screen. In the project directory, select the serial printed next to the USB device:

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
"$ANDROID_HOME/platform-tools/adb" devices -l
export RESEARCH_USB_SERIAL="<your USB serial>"
./scripts/setup-demo.sh
```

Open **Calendar broker**, seed the study calendar using its on-screen control, and open **Scheduling assistant**. Keep the USB connection active for the Mac Auth service. After reconnecting USB, rerun setup to restore the reverse port mapping.

For the standard automated office study, use the same terminal and keep the phone unlocked. The runner installs the benchmark apps, seeds two synthetic contacts and a local study calendar, and restores the debug apps on exit. On API 33 the broker requests a single email through Samsung Contacts. The paired protected comparison uses the API 37 emulator picker. Unset `RESEARCH_USB_SERIAL` to return to emulator selection.

```sh
./scripts/run-office-study.sh
```

### Before the first run on an Apple-silicon Mac

1. Install Android Studio and the host tools listed under [Build and dependencies](#build-and-dependencies). Open this checkout in Android Studio and complete its setup wizard if prompted.
2. Open **Tools → SDK Manager** and note the **Android SDK Location**. Under **SDK Platforms**, enable **Show Package Details** and select **Android SDK Platform 37** and an API 37 **ARM 64 v8a** system image. Under **SDK Tools**, select **Android SDK Platform-Tools**, **Android Emulator**, and **Android SDK Build-Tools 36.0.0** (enable **Show Package Details** to see versions). Click **Apply**, review the licenses, and wait for installation to finish.
3. In a terminal at the repository root, set the SDK path for both Gradle and the device scripts. Use the path shown in SDK Manager if it differs from the default below. The last command should print the installed adb version.

   ```sh
   export ANDROID_HOME="$HOME/Library/Android/sdk"
   "$ANDROID_HOME/platform-tools/adb" version
   ```

4. In **Tools → Device Manager**, create a **Pixel 10 Pro XL** virtual device with the API 37 ARM64 image. Set its AVD name to `Pixel_10_Pro_XL`. Start it, wait for the Android home screen, and unlock it. From the same terminal, run `"$ANDROID_HOME/platform-tools/adb" devices` and check that the emulator is listed with status `device`.

### Run the study

From the same terminal, run the command below. The script downloads the checksum-pinned macOS and Android llama.cpp binaries and model weights into the ignored workspace, starts independent inference processes and provisions a separate loopback Auth on port 25970. The Android client sees Auth at 10.0.2.2. The Mac office client uses an ephemeral adb forward to the broker listener. Each run selects the named AVD and uses its screen for fixture and approval actions. At the end it restores the protected debug applications with the office-study credentials.

```sh
./scripts/run-office-study.sh
```

The command creates a new directory under `.local/office/runs/`. A first argument can specify a new output directory. Source, APK and evidence digests, runtime pins and host placement are in the manifest. The approved office candidates are on April 12, 2027 UTC. The fixed invitation time is 11:00 UTC on that date. Instrumentation seeds two synthetic contacts under its fixture identity. The installed broker uses the API 37 picker and has no address-book permission.

### Paired policy comparison

Run the following from this checkout on the same named AVD. Supply a new output directory for each capture.

```sh
./scripts/run-office-study.sh --paired .local/office/runs/paired-repeat
```

Each of eight benchmark trials seeds the calendar and creates two new grants for `cal.office`. The benchmark-only service-wide control commits the ordinary local cancellation and calls the same SST withdrawal operation used when the final grant ends. The selective policy retains the original service policy while a sibling is live. Each trial either holds its initial SST session or closes it and requests a fresh key. Read-only queries record the sibling's state and deadline, the total draft delta, and the invitation row. A separately labeled regrant can restore access to a still-live grant after measurement. Captures retain the Auth acknowledgments and key decisions, broker arrivals and committed replies, and exact decrypted edge replies.

The command then force-stops and relaunches the broker in one selective trial, runs a controlled edge-model choice before cancellation in another, reinstalls the protected debug APK, and repeats the selective matrix through owner controls. The read-only protected verifier uses the broker UID. Each manifest identifies the tested sources and hashes its raw streams.

The recorded matrix used one trial per cancellation direction per cell. Both policies completed the surviving task on the held session (2/2 each). On forced reconnect the selective arm completed 2/2. Service-wide withdrawal completed 0/2 because Auth denied both fresh-key requests while both siblings were still locally approved. Two separate service regrants restored access to those original siblings. The force-stop trial required an explicit activity relaunch and listener bind. In the stale-choice trial the broker denied the model-selected scheduling request and committed the surviving draft. All four selective trials on the protected APK completed their siblings. [Raw evidence and manifests](evidence/paired-api37/) · [Generated comparison](evidence/paired-api37/results/comparison.csv)

Regenerate all counts, exact per-trial replies and database effects without a device or credentials.

```sh
python3 scripts/paired_results.py evidence/paired-api37 .local/recomputed-paired
diff -ru evidence/paired-api37/results .local/recomputed-paired
```

The first attempt completed the benchmark matrix, restart, model choice, explicit regrants and one protected case. Three later protected cases stopped before approval because Android brought the assistant activity to the front. The full repeat started each protected case with a fresh activity stack. The first attempt's raw files and verifier failure are retained separately under [attempts/01](evidence/paired-api37/attempts/01/). Its trials are excluded from the primary counts.

The protected APK has a separate screen-driven check. After the full run, the following command uses the actual owner controls, checks that a selected-email preview is denied, cancels scheduling and redeems the invitation over the held SST session. A read-only Java verifier runs under the broker UID on the emulator. It queries the draft count and the row for this synthetic task. [Protected APK observation](evidence/office-protected/observed.json)

```sh
OFFICE_STUDY=1 python3 evidence/office-protected/check.py .local/office/protected-repeat.json
```

The recorded office evidence is in [evidence/office-api37](evidence/office-api37/). Recompute the study and the historical Android-only comparison without a device, keys or model downloads.

```sh
python3 scripts/office_results.py evidence/office-api37 .local/recomputed-office
diff -ru evidence/office-api37/results .local/recomputed-office
python3 scripts/compare.py evidence/pixel-api37/observations.jsonl .local/recomputed-baseline
diff -u evidence/pixel-api37/comparison.csv .local/recomputed-baseline/comparison.csv
```

The edge trace contains its decrypted application replies, including intentionally disclosed synthetic fields in the calendar and contact controls. The broker request trace records the operation, phase, session and handle actually received. The phone trace records picker approvals, committed cancellation states and independent read-only database queries. The Auth trace records policy acknowledgments and key decisions. Case names associate the traces. Only the benchmark build contains fixture, inspection, barrier, detailed serializers and preview implementations. The controls have no email-sending capability.

The study drives both cancellation directions, final withdrawal, both SQLite transaction orderings, repeats, overlapping expiry, a stale withdrawal retry and an alternative provisioned principal. It compares all three calendar interfaces and both selected-contact workflows. Qwen2.5-0.5B-Instruct on Android proposes operations. On the Mac, a separate SmolLM2-360M-Instruct process chooses a tool by name from the approved list. The client binds that choice to an available handle. The two fixed requests were used during development. [Earlier model pilot](evidence/office-model-pilot/)

## Use the protected office workflow

After provisioning, choose **Prepare office calendar** in the broker. In the assistant, choose **Review office scheduling** and **Review office invitation**, selecting a contact email and approving each task. Active approvals have individual cancellation buttons. The phone's **Retry office policy** action rereads live grants before it requests any SST withdrawal. To use the local generative route interactively, the two study inference servers must be running on their respective loopback interfaces. The complete reproduction starts and stops them automatically. To keep both servers running for an interactive session after the study, run the following in a separate terminal and press Control-C when finished.

```sh
OFFICE_STUDY=1 PYTHONPATH=scripts python3 - <<'PYMODELS'
import signal
from office_runtime import Device, models
with models(Device()):
    print("The phone and Mac models are ready.", flush=True)
    try:
        signal.pause()
    except KeyboardInterrupt:
        pass
PYMODELS
```

To interact directly with the office entity after approving tasks, use the following from this checkout. Replace the emulator serial with the named research AVD's serial if necessary.

```sh
adb_bin="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
peer_port=$("$adb_bin" -s emulator-5554 forward tcp:0 tcp:24980)
node sst/office.cjs .local/office/office "$peer_port"
```

Enter `{"id":1,"cmd":"open"}`. Use the returned session string in `{"id":2,"cmd":"call","session":"SESSION","task":"","operation":"list_grants"}`. An offer contains the handle and its approved operation. Pass both to a subsequent `call` on the same session. The transport creates the signed response to a fresh broker challenge. End with `{"id":4,"cmd":"close","session":"SESSION"}` and remove the port forward with `"$adb_bin" -s emulator-5554 forward --remove "tcp:$peer_port"`.

## Android-only calendar baseline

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
