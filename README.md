# ClockTock

Manage timers and alarms on a Pixel by talking or typing. Requests are understood on the phone by
Gemini Nano.

- **Timers** live in ClockTock: "10 minutes for pasta", "give it two more minutes", "pause the
  laundry", "how long is left".
- **Alarms** go into Google Clock: "wake me at 7 tomorrow", "every weekday at 6:30 am". Change or
  delete them in Clock, because Android doesn't let other apps do that.
- **Checking alarms**: "how many alarms do I have" lists every alarm in Clock, if you allow it.
  See below.

It needs a phone with Gemini Nano and Android 16 or later. It was built for the Pixel 10.

## Install

Download the APK from the [latest release](../../releases/latest) and open it. Later versions
install over it and keep your timers.

### Seeing every alarm in Clock

Android has no way to ask Clock for its alarms, so ClockTock reads them off Clock's screen using the
Accessibility permission. It does this only when you ask, only in Clock, and it never taps anything.
It keeps the list on the phone and answers later questions from it, without opening Clock, until
Clock is opened again (where alarms may have changed), ClockTock sets an alarm, or a day has passed.
Everything else works without this permission.

Android blocks this permission for apps installed from a file until you unlock it:

1. In ClockTock, tap **See every alarm in Clock**, then **Continue**, then **ClockTock**. Android
   says the app was denied access.
2. Open Settings > Apps > ClockTock, tap the three dots, and choose **Allow restricted settings**.
3. Repeat step 1 and turn ClockTock on.

### Opening it as the assistant

ClockTock can be your phone's digital assistant, so that holding the power button opens it already
listening. This replaces Gemini there, and "Hey Google" stops working. Gemini itself is still in its
app.

1. Settings > Apps > Default apps > Digital assistant app > Default digital assistant app: choose
   **ClockTock**.
2. Android warns that an assistant can read your screen. ClockTock doesn't use that, so on the
   same page you can turn off **Use text from screen** and **Use screenshot**.
3. Settings > System > Gestures > Press & hold power button: choose **Digital assistant**.

With gesture navigation, swiping up from a bottom corner opens it too. Holding Home doesn't: on
Pixels that only opens Circle to Search, and does nothing when Circle to Search is off.

## Build

Needs JDK 17 and the Android SDK.

```bash
./gradlew assembleDebug        # installs as "ClockTock dev", next to the released app
./gradlew testDebugUnitTest
./gradlew lintDebug
```

`connectedDebugAndroidTest` needs a device. `NanoTest` runs the phrases in `Phrases.kt` through the
real Gemini Nano and needs a phone that has it, unlocked, with ClockTock open.

### Testing with a local model

`LocalModelTest` runs the same phrases through the app's prompts on a Mac with Apple silicon, using
Gemma 4 E2B. It is a stand-in for Gemini Nano, so a pass here doesn't prove the phone gets it right.
It needs two downloads, about 3 GB together:

- [`gemma-4-E2B-it.litertlm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) in
  `models/`
- a Java 25 JDK in `models/jdk/`, so that `models/jdk/Contents/Home/bin/java` exists

```bash
./gradlew testDebugUnitTest -PlocalModel --tests '*LocalModelTest*'
```

## Release

```bash
git tag v1.0.1
git push origin v1.0.1
```

A `v*` tag builds a signed APK and attaches it to a new GitHub Release. Pushing to `main` only runs
the checks.

The signing key is in `keystores/` and its password in `keystore.properties`. Neither is in the
repo; GitHub Actions has copies in its secrets, which can't be read back. **Back both up.** Without
them, a new version can't install over an old one.
