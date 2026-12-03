# BRO Assistant — Fresh GitHub Android Project

This is a new standalone project. It does not depend on Web App Studio, V26/V27, or any earlier BRO ZIP.

## Project structure

- `index.html` — new BRO user interface
- `style.css` — new responsive interface styling
- `script.js` — chat, AI provider requests, voice UI, and quick actions
- `app/` — native Android application
  - `MainActivity.java` — WebView host, speech recognition, text-to-speech, phone intents
  - `DeviceTools.kt` — Kotlin battery and Android settings helpers
- `.github/workflows/build.yml` — GitHub Actions APK build

## Create a new GitHub repository

1. Create an empty repository on GitHub (do not add a README or license there).
2. Extract this ZIP on your computer.
3. Upload all files and folders inside this extracted folder to the repository root. Make sure `.github/workflows/build.yml` is included.
4. Commit to `main` (or `master`).
5. Open GitHub → Actions → **BRO Android APK Build**. It runs on push or can be started with **Run workflow**.
6. When it finishes, open the workflow run and download the **BRO-debug-apk** artifact.

## Add your AI API key

Install the APK, open BRO → Settings, choose the provider, paste your own API key, select or enter a model, then save. No BRO-owned AI backend is included. Requests go directly from the app to the selected provider.

Providers configured in the starter UI: Groq, OpenAI, Gemini-compatible OpenAI endpoint, and DeepSeek. Provider model availability and API compatibility can change; update the model field if the provider changes its model names.

## Native capabilities

- Android speech recognition (microphone permission is requested when needed)
- Android text-to-speech
- Battery percentage through Kotlin
- Open Android Settings
- Open installed YouTube app
- Dialer and SMS bridge methods are present for future UI commands; they open Android's user-confirmation screens, not silent calls or messages
- Vibration

## Important limitations

- This is a starter V1. It does not include always-on background listening, wake-word detection, or an always-running microphone service.
- Phone features depend on Android permissions, installed apps, and device services.
- The API key is saved in this app's local WebView storage. It is not encrypted with Android Keystore. Anyone with access to the unlocked app/device may potentially access it. Use a provider key with appropriate usage limits.
- Android APK build runs in GitHub Actions. This ZIP has not been built on a physical Android device yet; complete the GitHub Actions build and install test before publishing.
- The included APK is a debug build, not a Play Store release-signed APK.

## Build settings

- Application ID: `com.bro.assistant`
- App label: `BRO Assistant`
- Minimum Android: API 23 (Android 6.0)
- Compile/target SDK: 35
- Java: 17
- Kotlin: 2.0.21
- Android Gradle Plugin: 8.7.3
- Gradle: 8.9
