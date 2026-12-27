# MNN Model Bridge (v2.0.0 — Shizuku)

A lightweight, strictly local native Android app (`com.mnnbridge.app`) that uses **Shizuku** (no PC, no notification-reply pairing service, no runtime permissions, no cloud) to import local MNN model folders straight into **MNN Chat's Model Hub** (`/data/local/tmp/mnn_models/<modelName>`).

## Features

- **Powered by Shizuku**: Uses an AIDL `UserService` running as `uid=2000` (ADB shell) or `uid=0` (root) via `dev.rikka.shizuku:api:13.1.5` & `provider:13.1.5`. Zero foreground services, zero notification permissions, zero embedded ADB/TLS native libraries.
- **Local MNN Folder Picker & Validation**: Uses Android SAF (`OpenDocumentTree`), auto-detects single nested subfolders containing `config.json`, parses MNN metadata (`llm_model`, `llm_weight`, `backend_type`, `precision`, `thread_num`, `use_mmap`, modality), warns on GGUF/safetensors files, missing weights, or disabled `use_mmap` on large models (> 1.5 GB).
- **Optional Runtime Tuning**: Override `backend_type`, `precision`, `thread_num`, and `use_mmap` in `config.json` during install without losing existing keys.
- **Fast Local Copy + Shizuku FD Streaming**: Copies directly on-device when SAF resolves to a readable POSIX path, or streams smoothly over a `ParcelFileDescriptor` into the Shizuku `UserService` with real-time byte progress and MB/s speed.
- **Permission Hardening**: Automatically runs `chmod 755 /data/local/tmp/mnn_models && chmod -R a+rX /data/local/tmp/mnn_models/<modelName>` after every install to prevent MNN Chat `AccessDeniedException`, plus one-tap permission repair in **Model Hub**.
- **MNN Chat Management**: Lists installed models, previews `config.json`, deletes models, and force-stops/relaunches MNN Chat (`com.alibaba.mnnllm.android.release` or `com.alibaba.mnnllm.android`).

## How to Use

1. Install and start **Shizuku** (via Wireless debugging or root/Sui).
2. Open **MNN Model Bridge** → tap **Grant Shizuku Access** (or open the **Shizuku** tab).
3. In the **Add Model** tab, tap **Select Local MNN Model Folder**, pick your exported MNN directory (containing `config.json` and `.mnn` files), optionally adjust runtime tuning, and tap **Add to MNN Chat Model Hub**.
4. Tap **Restart & Open MNN Chat** — your model appears immediately under MNN Chat's local models list.

## Build Commands

```bash
cd /home/antigravity/mnn-model-bridge
./gradlew testDebugUnitTest assembleRelease lintDebug --no-daemon
```

## Privacy & Permissions

- **Zero runtime permissions** requested in the manifest (only Shizuku Binder IPC and SAF folder selection).
- Zero backend, zero analytics, `android:allowBackup="false"`.
