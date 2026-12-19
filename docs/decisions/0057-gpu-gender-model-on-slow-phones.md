# 0057. Slow phones run the gender model on the graphics chip

- **Status:** Accepted 2026-12-20 (not shipped yet; the app code is not measured on a phone)
- **Date:** 2026-12-20
- **Type:** Technical
- **Affects:** `core:model` (`GenderModelStatus`, `GpuGenderSkip`, `GpuGenderChoice`), `core:detection` (`ModelSpec.gpu`, `ModelStore.findGpuModel`, `GpuCrashGuard`, `GpuCompileCache`, `GpuGenderAttempt`, `litert/GpuGenderModel`, `litert/ThreadBoundRunner`, `litert/GpuTensorRunner`, `DetectionModels.useGpuGender`, the `fetchModels` tasks, `models.lock.json`), `feature:shield` (`ShieldRuntime`, `ShieldController.onGpuGenderModel`, `FrameAnalyzer.useClassifier`, `ShieldStatus.genderModel`, `ShieldModels.gpuGenderLine`, `report/ShieldReportState`, `report/CaptureLog`), `app` (Diagnostics, `strings_gender_model.xml` in English and Arabic). Amends 0024, 0025, 0029, 0046 and 0055. The model file itself is decision 0056.

## Context

On slow phones the gender model is slow, so light mode exists (0055). Measured on a Galaxy M31 (Exynos 9611, Mali-G72, Android 12) on 2026-12-19:

- The shipped `gender.tflite` has int8 weights. The graphics chip (GPU) cannot compile it. It runs on the processor: 1.2 to 1.6 s per run.
- A float16 file of the same encoder ran fully on the graphics chip: 233 ms per run.
- On the processor that float16 file took 2,040 ms. That is slower than the shipped file.
- The graphics chip needed about 14 s to compile the float16 file.

A Galaxy S942B runs the shipped file in 39 to 75 ms per person. It must stay on it.

So slow phones get a second encoder file, `gender-gpu.tflite`. The app uses it only on the graphics chip, and only when it is faster. Ahmed decided on 2026-12-20 that the file ships inside the app.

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
- A bundled file is copied once to `noBackupFilesDir/models-bundled`, like the other models. The runtime loads files.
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

- `GpuOptions.serializationDir`, `modelCacheKey` and `serializeProgramCache = true` are set.
- The folder is `codeCacheDir/gpu-gender/<sha256>`. The key is the file's sha256.
- Android empties `codeCacheDir` on an app update and on a system update. A new driver then compiles again.
- Each model has its own folder. Folders of other models are removed.
- Saved files that fail to load are deleted. The model compiles again, once.
- `serializeExternalTensors` is not set. See "Not confirmed" below.

### Crash guard (`GpuCrashGuard`)

A compile can kill the whole process in native code. Android then restarts the accessibility service.

- Before the compile, the app writes a marker: the file's sha256 and the app's version code. It is in `noBackupFilesDir/gpu-gender-attempt`.
- The marker is removed when the attempt ends, good or bad.
- A marker for the same hash and version at the next start means the attempt killed the process.
- Then the shield skips the file, logs "crash guard", empties the compile cache and keeps the default model.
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

- `gender gpu variant: compile 13900 ms (cache miss), run 233 ms, default 1217 ms, using gpu`
- `gender gpu variant: default 39 ms, using default (fast phone)`
- `gender gpu variant: default 1217 ms, using default (compile failed): <error>; chip soc <maker> <model>, hardware <name>, backend automatic`

The reasons are: no file, fast phone, compile failed, not faster, crash guard. A crash guard line names the chip too.

`report.json`, `shield.genderModel` (0046):

- `inUse`: `default` or `gpu`. `preparing`: true while the attempt runs.
- `gpuNotUsed`: the reason. `detail`: the file problem, or LiteRT's error text, cut to 300 characters.
- `compileMs`, `cache` (`hit` or `miss`), `runMs`, `defaultMs`.
- `cacheSaved`: compile files were on disk right after the timed runs.
- `gpuBackend`: the backend the app asked for. `automatic`: LiteRT picks OpenCL, or OpenGL without it.
- `chip`: `socManufacturer` and `socModel` (Android 12 and later), `hardware`. They come from `android.os.Build`.

`log.json` says `"genderModel": "gpu"` or `"default"` per capture. The logcat capture line says `gender-gpu`.

Diagnostics has a "Gender model" section: the model in use, the reason, and the times. Arabic follows 0050: «نموذج تمييز الجنس», «النموذج الأساسي», «نموذج معالج الرسوميات».

No personal data is added: times, file problems, an error text and the chip's name. Nothing is sent automatically.

**When a chip fails:** the report names the chip and the error. A fix is a new models release (another export of the file) or a newer LiteRT. Neither needs a change to this logic.

### Build

- The `fetchModels` tasks bundle `gender-gpu.tflite` when `models.json` has a `gpu` section. Both flavors do.
- The file is optional. With no section, or no such file in the release, the build passes and bundles the rest.
- A release build pins `models.json`, which carries the file's sha256. `models.lock.json` may also list `gender-gpu.tflite`. Then a file that cannot be taken fails the build.
- `-Pghadd.bundleGpuModel=false` leaves the file out.
- `-Pghadd.modelsDir=<folder>` takes every file from a local folder. Such builds keep their files apart from downloaded ones. A changed folder is copied again.

## Consequences

- The APK grows by 77.8 MB (74.2 MiB). Android stores `.tflite` files in the APK without compression. An apk debug build with the file is 198 MB.
- A slow phone also stores the copy in `noBackupFilesDir` (77.8 MB) and the compile cache. So it needs about 156 MB for this file, plus the cache.
- A fast phone pays only the APK size. It never copies the file.
- Every user downloads the file, on fast phones too. Check the release bundle against Play's size limit before it ships.
- During the compile both encoders are in memory. On an M31 that is about 14 s at the first start.
- The first minute after the first start still runs on the processor. Later starts should compile faster from the cache.
- A process killed during the attempt for another reason also trips the crash guard. Examples: Android kills the app for memory, or the user force-stops it. That phone then stays on the default model until the next app update or models release.
- Votes from the default heads and from the GPU heads count together for one person. Both heads follow the same rules (0042, 0044).
- Light mode can end after the switch on a phone whose graphics chip runs under 150 ms.

**Not confirmed. Needs a real phone:**

- That this code compiles and switches on an M31. Only the model file was tested there, with a test harness.
- What the compile cache saves. LiteRT 2.4.2 knows three files: program cache, compiled cache, weight cache. Which options write which file is not documented.
- The compile time on a cache hit. The log line shows it.
- When LiteRT writes the files: at the compile, or when the model closes. `cacheSaved` shows the first case.
- Serialization on the OpenGL backend. The library has the message "Serialization is not supported."
- Whether `serializeExternalTensors` would save more of the 14 s. Its header text speaks of "external tensors" only.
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
- **`cacheDir` for the compile cache:** Android may empty it at any time. `codeCacheDir` is emptied on updates only, which is when compiled programs go stale.
- **Download the file after install:** no APK growth, but it needs a download flow that does not exist yet. Ahmed chose "inside the app".
- **Allow two attempts before the crash guard gives up:** fewer false alarms, but a second crash loop in an accessibility service.
