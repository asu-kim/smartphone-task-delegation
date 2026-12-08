# Android emulator deployment

### Before the first run on an Apple-silicon Mac

1. Install Android Studio and the host tools listed under [Build and dependencies](../README.md#build-and-dependencies). Open this checkout in Android Studio and complete its setup wizard if prompted.
2. Open **Tools → SDK Manager** and note the **Android SDK Location**. Under **SDK Platforms**, enable **Show Package Details** and select **Android SDK Platform 37** and an API 37 **ARM 64 v8a** system image. Under **SDK Tools**, select **Android SDK Platform-Tools**, **Android Emulator**, and **Android SDK Build-Tools 36.0.0** (enable **Show Package Details** to see versions). Click **Apply**, review the licenses, and wait for installation to finish.
3. In a terminal at the repository root, set the SDK path for both Gradle and the device scripts. Use the path shown in SDK Manager if it differs from the default below. The last command should print the installed adb version.

   ```sh
   export ANDROID_HOME="$HOME/Library/Android/sdk"
   "$ANDROID_HOME/platform-tools/adb" version
   ```

4. In **Tools → Device Manager**, create a **Pixel 10 Pro XL** virtual device with the API 37 ARM64 image. Set its AVD name to `Pixel_10_Pro_XL`. Start it, wait for the Android home screen, and unlock it. From the same terminal, run `"$ANDROID_HOME/platform-tools/adb" devices` and check that the emulator is listed with status `device`.

From the repository root, run the office study on the named emulator.

```sh
./android-emulator/run-office-study.sh
```

For the paired comparison, pass `--paired` to the same launcher. See the [study guide](../README.md#paired-policy-comparison) for output locations and analysis.
