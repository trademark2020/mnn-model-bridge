# MNN Model Bridge (v2.0.1 — Shevery & Shizuku)

A lightweight, strictly local native Android app (`com.mnnbridge.app`) that uses **Shevery** (including **Stealth Edition**) or **Shizuku** / **Sui** (no PC, no notification-reply pairing service, no runtime permissions, no cloud) to import local MNN model folders straight into **MNN Chat's Model Hub** (`/data/local/tmp/mnn_models/<modelName>`).

## Features

- **Native Shevery + Shizuku Compatibility**:
  - Declares Shevery's native permission (`com.hamondev.shevery.permission.PRIVILEGED_API`), metadata (`com.hamondev.shevery.client.PRIVILEGED_API_SUPPORT`), and `${applicationId}.shevery` `ContentProvider` (`SheveryBinderProvider`) with non-blocking fast-pull against `content://com.hamondev.shevery.shevery` (and legacy `.shizuku`).
  - Also preserves full compatibility with **Shevery Stealth Edition** (randomized package IDs), standard **Shizuku** (`moe.shizuku.privileged.api`), and **Sui** via `dev.rikka.shizuku:api:13.1.5` & `provider:13.1.5`.
  - Runs an AIDL `UserService` as `uid=2000` (ADB shell) or `uid=0` (root) — zero foreground services, zero notification permissions, zero embedded ADB/TLS native libraries.
- **Local MNN Folder Picker & Validation**: Uses Android SAF (`OpenDocumentTree`), auto-detects single nested subfolders containing `config.json`, parses MNN metadata (`llm_model`, `llm_weight`, `backend_type`, `precision`, `thread_num`, `use_mmap`, modality), warns on GGUF/safetensors files, missing weights, or disabled `use_mmap` on large models (> 1.5 GB).
- **Optional Runtime Tuning**: Override `backend_type`, `precision`, `thread_num`, and `use_mmap` in `config.json` during install without losing existing keys.
- **Fast Local Copy + FD Streaming**: Copies directly on-device when SAF resolves to a readable POSIX path, or streams smoothly over a `ParcelFileDescriptor` into the privileged `UserService` with real-time byte progress and MB/s speed.
- **Permission Hardening**: Automatically runs `chmod 755 /data/local/tmp/mnn_models && chmod -R a+rX /data/local/tmp/mnn_models/<modelName>` after every install to prevent MNN Chat `AccessDeniedException`, plus one-tap permission repair in **Model Hub**.
- **MNN Chat Management**: Lists installed models, previews `config.json`, deletes models, and force-stops/relaunches MNN Chat (`com.alibaba.mnnllm.android.release` or `com.alibaba.mnnllm.android`).

## How to Use

1. Install and start **Shevery** (or **Shevery Stealth Edition**), **Shizuku**, or **Sui** via Wireless debugging or root.
2. Open **MNN Model Bridge** → tap **Grant Shevery Access** (or **Grant Shizuku Access**).
3. In the **Add Model** tab, tap **Select Local MNN Model Folder**, pick your exported MNN directory (containing `config.json` and `.mnn` files), optionally adjust runtime tuning, and tap **Add to MNN Chat Model Hub**.
4. Tap **Restart & Open MNN Chat** — your model appears immediately under MNN Chat's local models list.

## Build Commands

```bash
cd /home/antigravity/mnn-model-bridge
./gradlew testDebugUnitTest assembleRelease lintDebug --no-daemon
```

## Privacy & Permissions

- Only requests Shevery/Shizuku Binder IPC permissions (no storage, notification, or foreground-service permissions).
- Zero backend, zero analytics, `android:allowBackup="false"`.
