# MNN Model Bridge

A strictly local native Android app (`com.mnnbridge.app`) that connects to **on-device Wireless Debugging (ADB over Wi-Fi loopback)** — no computer, USB cable, or cloud account required — and lets you select any local MNN model folder on your phone and install it straight into **MNN Chat's Model Hub** (`/data/local/tmp/mnn_models/<modelName>`).

## Features

- **No-PC On-Device Wireless ADB Pairing**: Uses `libadb-android` with an mDNS-backed foreground service and an inline notification reply (`RemoteInput`) so you can enter the 6-digit Wireless Debugging pairing code without closing Android's pairing dialog.
- **Manual / Remote Wi-Fi ADB**: Supports entering any host IP (`127.0.0.1` for this phone, or another device's LAN IP), pairing port, pairing code, and connect port with one-tap mDNS port detection.
- **Local MNN Folder Picker & Validation**: Uses Android SAF (`OpenDocumentTree`), auto-detects single nested subfolders containing `config.json`, parses MNN metadata (`llm_model`, `llm_weight`, `backend_type`, `precision`, `thread_num`, `use_mmap`, modality), flags GGUF/safetensors files that still need `llmexport`, and warns on missing weights or disabled `use_mmap` on large models (> 1.5 GB).
- **Optional Runtime Tuning**: Override `backend_type`, `precision`, `thread_num`, and `use_mmap` in `config.json` during install without losing any other fields.
- **Fast Local Copy + ADB Sync `SEND` Fallback**: Copies directly on-device over ADB shell when SAF resolves to a readable POSIX path, and streams bytes cleanly over the AOSP ADB Sync `SEND` protocol when it doesn't.
- **Permission Hardening (fixes MNN Chat `AccessDeniedException`)**: Automatically runs `chmod 755 /data/local/tmp/mnn_models && chmod -R a+rX /data/local/tmp/mnn_models/<modelName>` after every install and offers one-tap permission repair in the **Model Hub** tab.
- **MNN Chat Management**: Lists installed models in `/data/local/tmp/mnn_models/`, previews `config.json`, deletes models, and force-stops/relaunches MNN Chat (`com.alibaba.mnnllm.android.release` or `com.alibaba.mnnllm.android`) so its model cache refreshes immediately.

## Build Requirements

- Android SDK Platform 35 & Build Tools 35.0.0
- JDK 17+
- Gradle Wrapper (`./gradlew`, Gradle 8.8)

## Build Commands

```bash
cd /home/antigravity/mnn-model-bridge
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew lintDebug
```

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install over ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## How to Use (On-Device, No PC)

1. Open **MNN Model Bridge** → **Wireless ADB** tab.
2. Tap **Start** on *Start Pairing Notification* (grant notification permission on Android 13+).
3. Tap **Open** to jump to **Developer Options** → enable **Wireless debugging** → tap **Pair device with pairing code**.
4. Pull down the notification shade and enter the 6-digit pairing code directly inside the **MNN Model Bridge** notification. The app pairs and auto-connects.
5. Switch to the **Add Model** tab, tap **Select Local MNN Model Folder**, pick your exported MNN directory (containing `config.json`, `llm.mnn`, weights, tokenizer), optionally tune runtime settings, and tap **Add to MNN Chat Model Hub**.
6. Tap **Restart & Open MNN Chat** — your model appears under MNN Chat's local models list immediately.

## Privacy & Security

- Zero backend, zero sign-in, zero analytics, and `android:allowBackup="false"`.
- Your RSA-2048 ADB host key and certificate stay solely in app-private storage (`0600` permissions) and can be regenerated anytime via **Reset Key**.
