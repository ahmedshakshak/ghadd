# 0057. Slow phones run the gender model on the graphics chip

- **Status:** Accepted 2026-12-20 (not shipped yet; the app code is not measured on a phone). Amended 2026-12-20: the file is not in the APK any more; slow phones download it on Wi-Fi. The compile cache is gone. See the last section.
- **Date:** 2026-12-20
- **Type:** Technical
- **Affects:** `core:model` (`GenderModelStatus`, `GpuGenderSkip`, `GpuGenderChoice`), `core:detection` (`ModelSpec.gpu`, `ModelStore.findGpuModel` and the download files, `GpuCrashGuard`, `GpuVerdictStore`, `GpuGenderAttempt`, `litert/GpuGenderModel`, `litert/ThreadBoundRunner`, `litert/GpuTensorRunner`, `DetectionModels.useGpuGender`, the `fetchModels` tasks, `models.lock.json`), `core:data` (`VerifiedDownload`), `feature:shield` (`GpuModelDownloads`, `ShieldHost.gpuModelDownloads`, `ShieldRuntime`, `ShieldController.onGpuGenderModel`, `FrameAnalyzer.useClassifier`, `ShieldStatus.genderModel`, `ShieldModels.gpuGenderLine`, `report/ShieldReportState`, `report/CaptureLog`), `app` (`GpuModelWorker`, `MODELS_URL`, Diagnostics, `strings_gender_model.xml` in English and Arabic, About's privacy text). Amends 0024, 0025, 0029, 0046 and 0055. The model file itself is decision 0056.

## Context

On slow phones the gender model is slow, so light mode exists (0055). Measured on a Galaxy M31 (Exynos 9611, Mali-G72, Android 12) on 2026-12-19:

- The shipped `gender.tflite` has int8 weights. The graphics chip (GPU) cannot compile it. It runs on the processor: 1.2 to 1.6 s per run.
- A float16 file of the same encoder ran fully on the graphics chip: 233 ms per run.
- On the processor that float16 file took 2,040 ms. That is slower than the shipped file.
- The graphics chip needed about 14 s to compile the float16 file.

A Galaxy S942B runs the shipped file in 39 to 75 ms per person. It must stay on it.

So slow phones get a second encoder file, `gender-gpu.tflite`. The app uses it only on the graphics chip, and only when it is faster. Ahmed decided on 2026-12-20 that the file ships inside the app. Later that day he chose a Wi-Fi download on slow phones instead (amendment below).

## Decision

### The contract (`models.json`)

`models.json` gets one optional object, `gpu` (decision 0056 defines the file):

```json
"gpu": {
  "genderClassifier": { "file": "gender-gpu.tflite", "sha256": "…", "precision": "fp16", "inputSize": 224, "head": { … } },
  "faceGender": { "file": "gender-gpu.tflite", "sha256": "…", "head": { … }, "fusion": { … } }
}
```

- Both entries have the fields of the top-level entries. They name one file.
- Each entry has its own head. `gpu.faceGender` has its own fusion values.
- The top-level entries do not change. A `models.json` without `gpu` is normal.
- The app drops a bad `gpu` section and keeps the rest (`ModelSpec.gpuProblem` says why). Bad means one of: a missing entry, two different files, another model's file, or input that is not float32.

### Finding the file

- `ModelStore.load` does not look at the file. So the shield starts as before.
- `ModelStore.findGpuModel` looks in the downloaded folder first, then in the bundled assets. It checks the sha256.
- The hash fixes the content. So a downloaded file can serve a bundled `models.json`, and the other way round.
- A bundled file is copied once to `noBackupFilesDir/models-bundled`, like the other models. The runtime loads files. Since the amendment only a local test build bundles it.
- A missing or bad file never makes the models "missing". It only means "no file".

### When the shield tries

1. The shield opens the default models and starts, exactly as before. Nothing waits.
2. It reads the default gender model's time, `genderModelMillis` (0055).
3. At or under 150 ms (`LightMode.SLOW_GENDER_MODEL_MILLIS`): a fast phone. The file is never read, copied or loaded.
4. Over 150 ms: the shield prepares the file in the background (`GpuGenderChoice.shouldTry`).

### The attempt

It runs on its own thread, "ghadd-gpu-model". The capture loop keeps running on the default models.

1. The crash guard is checked (below).
2. The file is found and its hash is checked.
3. The graphics chip compiles the file. The accelerator set is the GPU alone.
4. One run is timed as 0039 times a GPU: one warm-up run, then the median of 3 runs.
5. The shield switches only if the file compiled and its time is lower than the default model's (`GpuGenderChoice.verdict`).
6. In every other case the model is closed. The default pair stays.

Only one attempt runs at a time in the process. A service that restarts during a compile waits for it.

### Never on the processor

- `CompiledModel.Options(Accelerator.GPU)` names the GPU alone.
- LiteRT 2.4.2 adds the CPU by itself only for the NPU (`Options.getAccelerators`). Check that again on a LiteRT upgrade.
- `Options.disableAutoFallbackToCpu()` is marked test-only in 2.4.2, so the app does not call it.
- With the GPU alone, LiteRT refuses a model the chip cannot run whole. Its message: "Some ops are not accelerated. Add kLiteRtHwAcceleratorCpu…".
- The app counts that as "compile failed".
- A silent fallback would also lose the timing: 2,040 ms is not faster than the default model.

### Compile cache

Dropped by the amendment below. Every attempt compiles again.

### Crash guard (`GpuCrashGuard`)

A compile can kill the whole process in native code. Android then restarts the accessibility service.

- Before the compile, the app writes a marker: the file's sha256 and the app's version code. It is in `noBackupFilesDir/gpu-gender-attempt`.
- The marker is removed when the attempt ends, good or bad.
- A marker for the same hash and version at the next start means the attempt killed the process.
- Then the shield skips the file, logs "crash guard" and keeps the default model.
- A new app version or a new file hash allows one new attempt.

### The switch

- The compiled model lives on its thread. GPU contexts stay on the thread that made them.
- `ThreadBoundRunner` sends each run from the inference thread to that thread and waits.
- The switch itself runs on the inference thread (`DetectionModels.useGpuGender`). That thread also runs every capture's analysis. So no capture is in the middle of the default model.
- The GPU encoder, `gpu.genderClassifier.head`, `gpu.faceGender.head` and `gpu.faceGender.fusion` come together. They never mix with the default heads.
- `FrameAnalyzer.useClassifier` swaps the classifier. The tracker stays, so tracked people keep their votes.
- After the swap the default gender runner is closed. That frees its memory.
- Without a face path, the GPU body head runs alone, as the default body head did.

### Light mode

- After the switch, `genderModelMillis` is the time of the model in use.
- Light mode on Automatic reads that value (0055). On an M31, 233 ms is still over 150 ms, so light mode stays on.
- Under 150 ms, normal mode starts at the next capture. The switch asks for one capture.

### Logs, reports, Diagnostics

One logcat line per shield start (tag `GhaddShield`):

- `gender gpu variant: compile 4600 ms, run 233 ms, default 1217 ms, using gpu`
- `gender gpu variant: default 39 ms, using default (fast phone)`
- `gender gpu variant: default 1217 ms, using default (compile failed): <error>; chip soc <maker> <model>, hardware <name>, backend automatic`

The reasons are: no file, fast phone, compile failed, not faster, crash guard, waiting for download (amendment). A crash guard line names the chip too.

`report.json`, `shield.genderModel` (0046):

- `inUse`: `default` or `gpu`. `preparing`: true while the attempt runs.
- `gpuNotUsed`: the reason. `detail`: the file problem, or LiteRT's error text, cut to 300 characters.
- `compileMs`, `runMs`, `defaultMs`. The amendment removed `cache` and `cacheSaved`.
- `download`: the download state (amendment).
- `gpuBackend`: the backend the app asked for. `automatic`: LiteRT picks OpenCL, or OpenGL without it.
- `chip`: `socManufacturer` and `socModel` (Android 12 and later), `hardware`. They come from `android.os.Build`.

`log.json` says `"genderModel": "gpu"` or `"default"` per capture. The logcat capture line says `gender-gpu`.

Diagnostics has a "Gender model" section: the model in use, the reason, and the times. Arabic follows 0050: «نموذج تمييز الجنس», «النموذج الأساسي», «نموذج معالج الرسوميات».

No personal data is added: times, file problems, an error text and the chip's name. Nothing is sent automatically.

**When a chip fails:** the report names the chip and the error. A fix is a new models release (another export of the file) or a newer LiteRT. Neither needs a change to this logic.

### Build

Replaced by the amendment below: no build bundles the file by default, and release builds never do.

## Consequences

- Before the amendment the APK grew by 77.8 MB, for every phone. Now it does not grow.
- A slow phone stores the downloaded file once: 77.8 MB, no copy, no compile cache.
- A fast phone never downloads the file.
- During the compile both encoders are in memory. On an M31 that is about 14 s at the first start.
- Until the download lands, the shield runs on the processor. After it, every start compiles again: about 4.6 s on an M31.
- A process killed during the attempt for another reason also trips the crash guard. Examples: Android kills the app for memory, or the user force-stops it. That phone then stays on the default model until the next app update or models release.
- Votes from the default heads and from the GPU heads count together for one person. Both heads follow the same rules (0042, 0044).
- Light mode can end after the switch on a phone whose graphics chip runs under 150 ms.

**Not confirmed. Needs a real phone:**

- That this code compiles and switches on an M31. Only the model file was tested there, with a test harness.
- The capture times during the background compile.
- Which chips are on LiteRT's GPU compatibility list. Others get no GPU accelerator and report "compile failed".

## Alternatives considered

- **Wait for the compile at shield start:** 14 s with no shield. Rejected.
- **Compile on the inference thread:** no capture is checked for 14 s. Rejected.
- **Use the float16 file as the default model everywhere:** 2,040 ms on a slow processor, and fast phones gain nothing.
- **Let LiteRT fall back to the processor for this file:** that is the 2,040 ms case. The file is GPU only.
- **Compile on one thread and run on another:** the OpenGL backend binds its context to a thread. One thread for both is safe.
- **A list of phone models or chips:** it guesses. One timed run measures the real chip.
- **Load the bundled file straight from the APK:** it would save the 77.8 MB copy. The store checks every model from a file, so this waits.
- **Download the file after install:** first rejected, because no download flow existed. Chosen by the amendment.
- **Allow two attempts before the crash guard gives up:** fewer false alarms, but a second crash loop in an accessibility service.

## Amended 2026-12-20: a Wi-Fi download on slow phones, no compile cache

### Context

- Bundling made the Play download about 120 to 130 MB instead of about 50 MB, for every phone.
- Only slow phones use the file. A Galaxy M31 runs it in 250 ms per check, not 1.2 to 1.9 s.
- On the M31 the compile cache saved about 0.4 s per start (4.6 s to 4.2 s). It used 76 MB.

### Decision

**No build bundles the file.**

- `ghadd.bundleGpuModel` is false by default, in both flavors.
- `-Pghadd.bundleGpuModel=true` still bundles it in a local debug build. `-Pghadd.modelsDir=<folder>` still works.
- Release builds never bundle it (`fetchPinnedModels`).
- When `models.lock.json` lists the file, its sha256 must match `models.json`. Else the build fails.
- `core:detection` writes `BuildConfig.BUNDLES_GPU_MODEL`. A unit test checks the default.

**Source.**

- The same GitHub models release the build pins. Release builds: the tag in `models.lock.json`. Debug builds: `models-latest`.
- URL: `https://github.com/ahmedshakshak/ghadd/releases/download/<tag>/gender-gpu.tflite`. The app gets `<tag>` from `BuildConfig.MODELS_URL`.
- Both flavors download it. No Play Asset Delivery.
- The bundled `models.json` is the source of truth. Its `gpu` section gives the name, `sha256` and `size`.
- `ModelSpec` reads `size` now. A `gpu` section without `size` is never downloaded.

**When.** All of these must hold (`GpuDownloadChoice`, `core:model`):

1. The default gender model was measured over 150 ms.
2. The bundled `models.json` has a usable `gpu` section.
3. The file is not on the phone, or fails its check.
4. The crash guard does not hold this file and app version.
5. The phone is on Wi-Fi or another unmetered network.

**The verdict.**

- At each start the shield writes the default model's time to `noBackupFilesDir/gpu-gender-verdict` (`GpuVerdictStore`).
- So the job decides with no shield running.
- A fast verdict cancels a queued download. A file already downloaded stays.

**Scheduling, as the block lists do (0023).**

- The shield queues one WorkManager job, `gpu-model-download` (`GpuModelWorker`), with `ExistingWorkPolicy.KEEP`.
- Constraint: `NetworkType.UNMETERED`. Back-off: exponential from 1 minute. At most 10 runs.
- Not expedited: on Android 11 that needs a foreground service.
- Every request goes through the network WorkManager picked: its socket factory and its DNS. So mobile data is never a fallback.
- The job checks `NET_CAPABILITY_NOT_METERED` on that network. Without it, the job waits.
- When the Wi-Fi goes away, WorkManager stops the job. It runs again on the next unmetered network.

**Download and check (`VerifiedDownload`, `core:data`).**

- The bytes grow in `filesDir/models-partial/<sha256>.part`. `ModelStore` never looks there.
- After a break the next run asks for the rest (`Range`). A server that sends the whole file starts again.
- The finished part must have the `size` and `sha256` of `models.json`. A wrong file deletes the part.
- Then one atomic rename moves it to `filesDir/models/gender-gpu.tflite`. So the target is complete and checked, or absent.
- HTTP 404 or wrong bytes end the job. The next shield start queues it again. Network errors retry.

**Hand-over to the shield.**

- While the file is missing, the shield runs the default model on the processor, as before. Its reason is "waiting for download".
- A file in place counts up `ShieldStatus.gpuModelsLanded`. A waiting shield then runs the attempt at once. No restart.
- A stopped shield does nothing. The next start finds the file and runs the attempt.
- A downloaded file that fails its hash at the attempt is deleted. The shield queues a new download, once per start.

**Storage.**

- The downloaded file is used where it lies. It is never copied.
- A bundled copy in `models-bundled` stays only while the APK carries the file. A downloaded file removes it.
- A new models release with another `gpu` sha256 deletes the old file and old parts. The new file downloads under the same rules.
- A release without a `gpu` section deletes the downloaded file.
- A downloaded models set (a future over-the-air update) keeps the files its own `models.json` names.

**No compile cache.**

- 0.4 s per start does not pay for 76 MB on a phone that is slow, and often short of space.
- The compile runs in the background anyway. The shield keeps working meanwhile.
- `GpuCompileCache`, the serialization options and the retry with stale files are gone. So are `cache` and `cacheSaved` in reports and the "from saved files" line in Diagnostics.
- Android empties `codeCacheDir` on an app update. So old cache files of test builds go by themselves.

**Reports and Diagnostics.**

- `report.json`, `shield.genderModel.download`: `state` (`not needed`, `waiting for wifi`, `downloading`, `downloaded` or `failed`), `bytes` while downloading, `size`, and `reason` (why not needed, or why it failed).
- Diagnostics shows one download line in the "Gender model" section, in English and Arabic.

**Debug builds only.**

- `-Pghadd.gpuModelUrl=<folder URL>` points the download at a test server. Release builds ignore it.
- A debug network security config allows plain HTTP to `10.0.2.2`, `127.0.0.1` and `localhost`.
- `adb shell setprop log.tag.GhaddActAsSlowPhone DEBUG` makes the graphics chip steps treat the default model as 1,000 ms or slower. Light mode still reads the real time. The release copy of `SlowPhoneOverride` always says no.

**Privacy.**

- The download is one HTTPS GET from GitHub. GitHub sees the IP address and the User-Agent, as for the lists (0023).
- No identifier, setting or user data is sent. Play's data safety answers do not change.
- The privacy policy, the store listing, About and `play-console.md` say so.

### Consequences

- The Play download stays about 50 MB for every phone.
- A slow phone downloads 77.8 MB once, on Wi-Fi. Until then it runs the default model.
- A slow phone that never joins Wi-Fi never gets the file.
- Each start of a slow phone compiles again: about 4.6 s in the background.
- Light mode stays Automatic by default (0055).

### Checked on the emulator (2026-12-20)

A debug build (Android 16 emulator) with a local `models.json` that has a `gpu` section, a local HTTP server and the slow-phone switch:

- On mobile data the shield said "waiting for download". The job was queued and never ran. No request reached the server.
- With Wi-Fi on, the job ran once. One GET, one file in `files/models`, an empty part folder, no copy in `models-bundled`.
- The running shield then compiled and timed the file with no restart. The emulator GPU was not faster, so the default model stayed.
- After a shield restart the attempt ran at once. Nothing downloaded again.

### Not confirmed

- A real phone, and a real GitHub release with a `gpu` section. The current `models-latest` has none.
- Resume after a break on GitHub's servers. Unit tests cover it with a test server.
- The behaviour of `NetworkType.UNMETERED` with another VPN app in front.

### Alternatives considered

- **Bundle the file (the first decision):** about 120 to 130 MB for every phone.
- **Play Asset Delivery:** Play only, and Play libraries are out of every build (0040).
- **Download on mobile data when Wi-Fi is rare:** Ahmed ruled it out. 78 MB can cost real money.
- **Keep the compile cache:** 0.4 s per start for 76 MB.
- **A new mechanism outside WorkManager:** the block lists already use WorkManager with network constraints.
