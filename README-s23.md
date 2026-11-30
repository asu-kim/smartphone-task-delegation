# Run the office study on a Galaxy S23

This guide covers a physical Galaxy S23 running Android 13 (API 33), connected by USB to an Apple-silicon Mac. The Mac builds the apps and runs the office agent. The phone runs the assistant, helper and calendar broker.

## 1. Prepare the Mac and phone

Install the [Mac build dependencies](README.md#build-and-dependencies). In Android Studio’s **Tools → SDK Manager**, install **Android SDK Platform 37**, **Android SDK Build-Tools 36.0.0** and **Android SDK Platform-Tools**. API 37 is the compile SDK on the Mac. The S23 can stay on API 33.

On the S23, open **Settings → About phone → Software information** and tap **Build number** seven times. Enable **Settings → Developer options → USB debugging**, connect the phone using a USB data cable and unlock it. Accept the USB debugging prompt on the phone.

## 2. Verify the USB connection

Run the commands in the same terminal. Adjust the checkout and SDK paths if yours differ.

```bash
cd "$HOME/calendar-delegation-android"
git switch s23
export ANDROID_HOME="$HOME/Library/Android/sdk"
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" devices -l
```

Find the USB row for the S23. Its status should be `device`. An additional `emulator-5554` row is fine. If the phone shows `unauthorized`, unlock it and accept the debugging prompt. If the USB row is missing, reconnect the cable and repeat the listing.

The S23 used in this checkout has serial `RFCW316DZ2T`. Substitute the serial from your USB row when using another phone. Check the same device the study will select:

```bash
export RESEARCH_USB_SERIAL=RFCW316DZ2T
"$adb" -s "$RESEARCH_USB_SERIAL" get-state
"$adb" -s "$RESEARCH_USB_SERIAL" shell getprop ro.build.version.sdk
```

For the tested S23, these commands print `device` and `33`. If the runner reports a `get-devpath` error, repeat these checks and confirm the exported serial still matches the authorized USB row.

## 3. Install and open the apps manually (optional)

To check the app screen before the experiment, build the three debug APKs, install them and start **Scheduling assistant**. The `-d` flag selects the single USB phone even when an emulator is running. With multiple USB phones attached, replace `-d` with `-s "$RESEARCH_USB_SERIAL"`.

```bash
./scripts/build.sh assembleDebug
"$adb" -d install -r broker/build/outputs/apk/debug/broker-debug.apk
"$adb" -d install -r helper/build/outputs/apk/debug/helper-debug.apk
"$adb" -d install -r assistant/build/outputs/apk/debug/assistant-debug.apk
"$adb" -d shell am start -n org.example.calendar.assistant/.MainActivity
```

For the interactive helper demo, run `./scripts/setup-demo.sh` with the serial exported. This provisions credentials and the USB connection to the Mac authentication service. On the phone, open **Calendar broker → Prepare demo calendar → Open scheduling assistant**.

## 4. Run the standard office study

You can go straight from the USB checks to this step. Keep the S23 connected and unlocked while the study uses its screen.

```bash
./scripts/run-office-study.sh
```

The runner builds and installs the study apps, provisions authentication over USB, and uses two synthetic contacts and a local study calendar. On API 33, email selection uses Samsung Contacts. The runner restores the debug apps after capture. The separate `--paired` protected comparison uses the API 37 emulator.

On success, the terminal prints `Office capture and derived tables saved in …`. Open `results/summary.json` inside that run directory for case counts and latency measurements, or `results/outcomes.csv` for the observed outcomes. The earlier Gradle `BUILD SUCCESSFUL` message marks only the build stage.
