"""Report of the classifier speed variants. Benchmark only: nothing here changes models.json or a shipped file.

    python -m export.variants_report --shipped build/classifier/<ship> --face build/face/<ship> \
        --variants build/variants --data data --faces data-faces --gpu build/gpu --models build/models \
        --out build/variants-report

Reads the shipped gender.tflite with its two heads (classifier.json, face.json), each variant from export.variants,
and the GPU checks from export.gpu_check. Writes <out>/:
- report.md: the tables, also for $GITHUB_STEP_SUMMARY. report.json: the same numbers.
- phone-test.md: the app's LiteRT version and options, and how to load a variant on a phone.
- phone/<variant>/: a models folder for a debug build (`-Pghadd.modelsDir`), the variant as the encoder.

Needs numpy, pillow and ai-edge-litert (no PyTorch).
"""

from __future__ import annotations

import argparse
import copy
import json
import re
import shutil
import statistics
import time
from pathlib import Path

import numpy as np

from export import config

SETS = ("body", "face", "face_small")
SET_TITLES = {"body": "Body", "face": "Face", "face_small": "Small face"}
REPO = Path(__file__).resolve().parents[2]
LIBS_VERSIONS = REPO / "android" / "gradle" / "libs.versions.toml"


def pct(value: float | None) -> str:
    return "-" if value is None or value != value else f"{value:.1%}"


def answer_stats(female: np.ndarray, women: np.ndarray) -> dict:
    """Accuracy, sure answers and harmful errors of P(female) answers against the true labels."""
    female = np.asarray(female, dtype=np.float64)
    women = np.asarray(women, dtype=bool)
    right = (female >= 0.5) == women
    confidence = np.maximum(female, 1.0 - female)
    stats: dict = {
        "crops": int(women.size),
        "accuracy": float(np.mean(right)),
        "women": float(np.mean(right[women])) if women.any() else float("nan"),
        "men": float(np.mean(right[~women])) if (~women).any() else float("nan"),
        "womenCount": int(women.sum()),
        "menCount": int((~women).sum()),
    }
    for threshold in config.SPEED_SURE:
        stats[f"sure{round(threshold * 100)}"] = float(np.mean(confidence >= threshold))
    sure = confidence >= config.SPEED_HARMFUL
    stats["sureRight"] = float(np.mean(right[sure])) if sure.any() else float("nan")
    stats["womenCalledMen"] = int(np.sum(women & (1.0 - female >= config.SPEED_HARMFUL)))
    stats["menCalledWomen"] = int(np.sum(~women & (female >= config.SPEED_HARMFUL)))
    return stats


def harmful(stats: dict) -> int:
    return stats["womenCalledMen"] + stats["menCalledWomen"]


def same_label(first: np.ndarray, second: np.ndarray) -> float:
    return float(np.mean((np.asarray(first) >= 0.5) == (np.asarray(second) >= 0.5)))


def gpu_verdict(entry: dict | None, accelerator_works: bool | None) -> str:
    """compatible, not compatible or unknown. LiteRT's own GPU accelerator wins over the analyzer when it works
    on this runner: it is closer to the app's runtime."""
    if not entry:
        return "unknown"
    accelerator = entry.get("accelerator") or {}
    if accelerator_works and "fullyAccelerated" in accelerator:
        return "compatible" if accelerator["fullyAccelerated"] else "not compatible"
    verdict = (entry.get("analyzer") or {}).get("verdict")
    return verdict if verdict in ("compatible", "not compatible") else "unknown"


def recommend(shipped: dict, row: dict) -> tuple[bool, list[str]]:
    """Whether a variant is worth a phone test, and why not. Rules: config.SPEED_*."""
    if row.get("error"):
        return False, [f"failed ({row['error']})"]
    reasons = []
    for name in SETS:
        drop = shipped["sets"][name]["accuracy"] - row["sets"][name]["accuracy"]
        if drop > config.SPEED_MAX_ACCURACY_DROP:
            reasons.append(f"{SET_TITLES[name].lower()} accuracy {drop * 100:.1f} points lower")
        extra = harmful(row["sets"][name]) - harmful(shipped["sets"][name])
        if extra > config.SPEED_MAX_EXTRA_HARMFUL:
            reasons.append(f"{extra} more harmful errors on the {SET_TITLES[name].lower()} set")
    if row["target"] == "gpu":
        if row["gpu"] == "not compatible":
            reasons.append("the GPU check finds ops that stay on the CPU")
        half = row.get("checks", {}).get("half") or {}
        if half.get("nonFinite"):
            reasons.append(f"float16 math gives {half['nonFinite']} broken embeddings")
        if half.get("sameLabel", 1.0) < config.SPEED_MIN_HALF_AGREEMENT:
            reasons.append(f"float16 math keeps only {pct(half['sameLabel'])} of the labels")
    else:
        speedup = row.get("speedup")
        if speedup is not None and speedup < config.SPEED_MIN_CPU_SPEEDUP:
            reasons.append(f"only {speedup:.2f}x as fast as the shipped file at 2 threads")
    return not reasons, reasons


def recommendation_line(name: str, row: dict, shipped: dict) -> str:
    ok, reasons = recommend(shipped, row)
    if ok:
        where = "GPU" if row["target"] == "gpu" else "CPU"
        extra = " GPU support is not confirmed in CI." if row["target"] == "gpu" and row["gpu"] == "unknown" else ""
        return f"- **{name}**: OK to try on a phone ({where}).{extra}"
    return f"- **{name}**: not yet: " + "; ".join(reasons) + "."


def phone_document(shipped: dict, variant: dict, file: str, sha256: str, size: int) -> dict:
    """models.json for a phone test: the shipped document with the variant as the shared encoder and its heads."""
    document = copy.deepcopy(shipped)
    for section, head in (("genderClassifier", "body"), ("faceGender", "face")):
        if section not in document:
            continue
        entry = document[section]
        entry.update(
            file=file,
            sha256=sha256,
            size=size,
            inputSize=variant["inputSize"],
            precision=variant["precision"],
            head=variant["heads"][head],
            name=f"{entry['name']}-{variant['variant']}",
            weights=f"{entry.get('weights', '')}; speed variant {variant['variant']}, benchmark only, not shipped",
        )
        io = variant.get("io") or {}
        if io.get("input", "float32") != "float32":
            # The app's CPU runner feeds a quantized input; its GPU runner takes float32 inputs only.
            scale, zero_point = io["inputQuantization"]
            entry.update(inputType=io["input"], quantization={"scale": scale, "zeroPoint": zero_point})
    return document


def litert_version(toml: str) -> str | None:
    match = re.search(r'^litert\s*=\s*"([^"]+)"', toml, re.MULTILINE)
    return match.group(1) if match else None


# --- Tables -------------------------------------------------------------------------------------------------------


def summary_table(rows: dict[str, dict]) -> list[str]:
    threads = config.SPEED_THREADS
    lines = [
        "| File | Input | Precision | Meant for | MB | Body acc | Face acc | Small-face acc | Same label as shipped "
        "(body / face) | "
        + " | ".join(f"CPU ms, {t} threads" for t in threads)
        + f" | Speed-up, {threads[0]} threads | GPU check |",
        "|" + " --- |" * (11 + len(threads)),
    ]
    for name, row in rows.items():
        if row.get("error"):
            failed = f"| {name} | {row['inputSize']} | {row['precision']} | {row['target']} | "
            lines.append(failed + f"failed: {row['error'][:120]} |" + " - |" * (6 + len(threads)))
            continue
        sets, agree = row["sets"], row.get("agreement", {})
        same = "-" if not agree else f"{pct(agree['body'])} / {pct(agree['face'])}"
        latency = " | ".join(f"{row['latency'][str(t)]:.1f}" for t in threads)
        speedup = "-" if row.get("speedup") is None else f"{row['speedup']:.2f}x"
        lines.append(
            f"| {name} | {row['inputSize']} | {row['precision']} | {row['target']} | {row['bytes'] / 1e6:.1f} | "
            f"{pct(sets['body']['accuracy'])} | {pct(sets['face']['accuracy'])} | "
            f"{pct(sets['face_small']['accuracy'])} | {same} | {latency} | {speedup} | {row['gpu']} |"
        )
    return lines


def safety_table(rows: dict[str, dict]) -> list[str]:
    sure = config.SPEED_SURE
    harm = config.SPEED_HARMFUL
    lines = [
        "| File | Set | Women / men right | "
        + " | ".join(f"Sure (≥ {t})" for t in sure)
        + f" | Right when sure (≥ {harm}) | Women called men (≥ {harm}) | Men called women (≥ {harm}) |",
        "|" + " --- |" * (6 + len(sure)),
    ]
    for name, row in rows.items():
        if row.get("error"):
            continue
        for key in ("body", "face", "face_small"):
            s = row["sets"][key]
            shares = " | ".join(pct(s[f"sure{round(t * 100)}"]) for t in sure)
            lines.append(
                f"| {name} | {SET_TITLES[key]} | {pct(s['women'])} / {pct(s['men'])} | {shares} | "
                f"{pct(s['sureRight'])} | {s['womenCalledMen']} of {s['womenCount']} | "
                f"{s['menCalledWomen']} of {s['menCount']} |"
            )
    return lines


def _accelerator_cell(result: dict | None, works: bool | None) -> str:
    if result is None:
        return "-" if works is not False else "not run (no GPU on the runner)"
    if "error" in result:
        return f"error: {result['error'][:100]}"
    if "fullyAccelerated" not in result:
        return "-"
    cell = "all ops on the GPU" if result["fullyAccelerated"] else "some ops on the CPU"
    if not works:
        cell += " (check not trusted here)"
    if "cosineToCpu" in result:
        cell += f", cosine to CPU {result['cosineToCpu']:.4f}"
    return cell


def _analyzer_cell(analyzer: dict | None) -> str:
    if not analyzer:
        return "-"
    if "error" in analyzer:
        return f"error: {analyzer['error'][:100]}"
    if analyzer["verdict"] == "compatible":
        return f"compatible ({analyzer['ops']} ops)"
    if analyzer["verdict"] == "not compatible":
        return f"{analyzer['unsupportedOps']} of {analyzer['ops']} ops unsupported"
    return "no GPU verdict in the output"


def gpu_table(gpu: dict) -> list[str]:
    works = gpu.get("acceleratorWorks")
    lines = [
        "| Model | Phone (A13, M31 debug reports) | Analyzer | LiteRT GPU accelerator | Same, int8 layers allowed | "
        "int8-weight ops | int8 activations | Over-4-D ops |",
        "|" + " --- |" * 8,
    ]
    for name, entry in gpu.get("models", {}).items():
        census = entry.get("census") or {}
        allowed = entry.get("acceleratorAllowQuantized")
        cells = [
            name,
            config.PHONE_ACCELERATORS.get(name, "-"),
            _analyzer_cell(entry.get("analyzer")),
            _accelerator_cell(entry.get("accelerator"), works),
            "-" if allowed is None else _accelerator_cell(allowed, works),
            _counts(census.get("int8WeightFloatActivation")),
            _counts(census.get("intActivation")),
            _counts(census.get("over4d")),
        ]
        lines.append("| " + " | ".join(cells) + " |")
    return lines


def why_lines(gpu: dict) -> list[str]:
    """What the checks say about the shipped file, in sentences."""
    entry = gpu.get("models", {}).get("shipped")
    if not entry:
        return ["- This run has no GPU check of the shipped file."]
    lines = []
    census = entry.get("census") or {}
    if census.get("opCount") is not None:
        int8 = sum(census.get("int8WeightFloatActivation", {}).values())
        lines.append(f"- The shipped file has {int8} int8-weight ops among its {census['opCount']} ops.")
    analyzer = entry.get("analyzer") or {}
    if analyzer.get("verdict") == "not compatible":
        top = ", ".join(f"{u['op']} ({u['count']})" for u in analyzer["unsupported"][:4])
        lines.append(f"- The analyzer rejects {analyzer['unsupportedOps']} of {analyzer['ops']} ops: {top}.")
    elif analyzer.get("verdict") == "compatible":
        lines.append("- The analyzer finds no op the GPU delegate refuses.")
    works = gpu.get("acceleratorWorks")
    if works:
        checks = (("accelerator", "as the app opens it"), ("acceleratorAllowQuantized", "int8 layers allowed"))
        for key, label in checks:
            result = entry.get(key) or {}
            if "fullyAccelerated" in result:
                where = "every op runs on the GPU" if result["fullyAccelerated"] else "some ops fall back to the CPU"
                lines.append(f"- LiteRT's GPU accelerator, {label}: {where}.")
    elif works is False:
        lines.append("- LiteRT's GPU accelerator found no usable GPU on this runner, so only the analyzer speaks.")
    return lines


def _counts(counts: dict | None) -> str:
    if counts is None:
        return "-"
    if not counts:
        return "0"
    return ", ".join(f"{op} {n}" for op, n in counts.items())


def gpu_details(gpu: dict, limit: int = 12) -> list[str]:
    lines = []
    for name, entry in gpu.get("models", {}).items():
        unsupported = (entry.get("analyzer") or {}).get("unsupported") or []
        if not unsupported:
            continue
        lines += ["", f"**{name}**: ops the analyzer rejects", "", "| Op | Reason | Count |", "| --- | --- | --- |"]
        for item in unsupported[:limit]:
            reason = item["reason"].replace("|", "/")[:160]
            lines.append(f"| {item['op']} | {reason} | {item['count']} |")
        if len(unsupported) > limit:
            lines.append(f"| ... | {len(unsupported) - limit} more kinds, see `{name}-analyzer.txt` | |")
    return lines


def checks_table(rows: dict[str, dict]) -> list[str]:
    lines = [
        "| File | Rebuilt graph vs Hugging Face (min cosine) | File vs rebuilt graph (min cosine) | "
        "Float16 math: same label, max change of P, broken | Body / face acc with the shipped heads | "
        "Calibration crops |",
        "|" + " --- |" * 6,
    ]
    for name, row in rows.items():
        if name == "shipped" or row.get("error"):
            continue
        checks = row.get("checks", {})
        graph = checks.get("rebuiltVsHuggingFace", {})
        file = checks.get("fileVsRebuilt", {})
        half = checks.get("half")
        if half is None:
            half_cell = "-"
        elif "error" in half:
            half_cell = f"not run: {half['error'][:80]}"
        else:
            half_cell = f"{pct(half['sameLabel'])}, {half['maxDiff']:.3f}, {half['nonFinite']}"
        heads = row.get("shippedHeads", {})
        lines.append(
            f"| {name} | {graph.get('min', float('nan')):.5f} | {file.get('min', float('nan')):.5f} | {half_cell} | "
            f"{pct(heads.get('body'))} / {pct(heads.get('face'))} | {row.get('calibrationCrops') or '-'} |"
        )
    return lines


HOW_TO_READ = """\
## How to read this

- These files are a benchmark. models.json and the shipped files do not change.
- `{gpu}` also ships, as `{gpu_file}` (decision 0056). There its heads are scaled down. Here they are not.
- Shipped: `gender.tflite` from this run, TinyCLIP 39M at 224 px with int8 weights (w8a32).
- Each variant has its own body and face heads. They train like the shipped heads, on the same crops.
- Body: {body:,} Open Images test crops. Face: {face:,} FairFace test faces. Small face: the same, a quarter the size.
- Sure (≥ t): one label at t or more.
- Harmful error: a woman called a man at {harm} or more, or the other way round. Such a vote can reveal a \
person (decision 0042).
- Same label: the share of crops where the variant and the shipped file give the same label.
- CPU ms: one encoder run on this CI runner, XNNPACK, median of {runs}. It is a proxy: compare rows, do not \
quote it as phone time.
- The app uses 2 CPU threads, so the speed-up is at 2 threads.
- GPU check: LiteRT's own GPU accelerator when it works on this runner, else LiteRT's analyzer.
- The analyzer applies the classic GPU delegate's rules. The phone's GPU runtime (ML Drift, OpenCL) may accept more.
- One point on the body set is ten crops. Differences under one or two points are noise.
"""


def report_lines(rows: dict[str, dict], gpu: dict, sizes: dict[str, int]) -> list[str]:
    shipped = rows["shipped"]
    lines = [
        "# Classifier speed variants (benchmark, not shipped)",
        "",
        "Weak Mali phones (Galaxy A13, M31) run the shipped encoder on the CPU: 1.2 to 2.9 s per person.",
        "This run asks why it misses the GPU, and which smaller or GPU-friendly files keep the accuracy.",
        "",
        HOW_TO_READ.format(
            body=sizes["body"],
            face=sizes["face"],
            harm=config.SPEED_HARMFUL,
            runs=config.SPEED_TIMED_RUNS,
            gpu=config.SHIP_GPU_VARIANT,
            gpu_file=config.GPU_CLASSIFIER_FILE,
        ).rstrip(),
        "",
        "## Recommendation",
        "",
        *[recommendation_line(name, row, shipped) for name, row in rows.items() if name != "shipped"],
        "",
        "## Accuracy, agreement and speed",
        "",
        *summary_table(rows),
        "",
        "## Safety: sure answers and harmful errors",
        "",
        *safety_table(rows),
        "",
        "## Why the shipped encoder misses the GPU",
        "",
        *why_lines(gpu),
        "",
        "int8-weight ops take float input and int8 weights (w8a32). By default LiteRT's GPU accelerator leaves them "
        "on the CPU (`allowSrcQuantizedFcConvOps` is off; the app sets no GPU options). The detector and face "
        "detector rows show how well each check matches the phones.",
        "",
        *gpu_table(gpu),
        *gpu_details(gpu),
        "",
        "## Checks",
        "",
        "Min cosine near 1 means the same embedding. Float16 math: the plain graph in PyTorch half precision, "
        f"{config.SPEED_HALF_CHECK_CROPS} body and {config.SPEED_HALF_CHECK_CROPS} face crops, as a GPU computes.",
        "",
        *checks_table(rows),
        "",
        "Phone test: see `phone-test.md` in the `classifier-variants` artifact.",
    ]
    return lines


PHONE_NOTE = """\
# Phone test of a classifier speed variant

These files are for a test build only. They never ship.

## How the app runs a model

- Runtime: LiteRT {litert} (`com.google.ai.edge.litert:litert` and `litert-gpu`, `android/gradle/libs.versions.toml`).
- CI measured with ai-edge-litert {python_litert} (Python). Its GPU accelerator is WebGPU.
  The phone's is OpenCL or OpenGL.
- Code: `android/core/detection/src/main/kotlin/com/ghadd/core/detection/litert/TensorRunner.kt` and `LiteRtModels.kt`.
- CPU: `Interpreter(file, Interpreter.Options().setNumThreads(2).setUseXNNPACK(true))`.
- GPU: `CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU), Environment.create())`.
- The app sets no `GpuOptions`, so LiteRT's defaults apply:
  - precision default: float16 math is allowed;
  - `allowSrcQuantizedFcConvOps` off: int8-weight layers stay on the CPU;
  - backend automatic (OpenCL, else OpenGL);
  - `autoFallbackToCpu` on: ops the GPU refuses run on the CPU.
- `TensorRunner.openFastest`: only float32-input models try the GPU. One warm-up run, then 3 timed runs on each.
  The GPU is kept when its median is at most 1.2 times the CPU's.
- The body and face heads share one encoder interpreter (decision 0043).

## Load a variant

1. Download the `classifier-variants` artifact of this run and unzip it.
2. Pick `phone/<variant>/`. It holds models.json, the variant encoder, detector.tflite, face_detector.tflite and
   NOTICE.txt. models.json has the variant's own heads; the fusion values stay as shipped.
3. Delete `android/core/detection/build/generated/ghadd/modelAssets`. Otherwise the build keeps the old files.
4. Build with the folder's absolute path:
   `cd android && ./gradlew assemblePlayDebug -Pghadd.modelsDir=/abs/path/phone/<variant>`
5. Install it. Keep "Help improve detection" on, open a feed, then send a report.
6. Check the report: the classifier's accelerator (gpu or cpu) and the time per person.

## Variants in this run

{variants}
"""


def phone_note(litert: str | None, python_litert: str, variants: list[str]) -> str:
    listed = "\n".join(f"- `phone/{name}/`" for name in variants) or "- none: no variant exported"
    return PHONE_NOTE.format(litert=litert or "unknown", python_litert=python_litert, variants=listed)


# --- Measuring ----------------------------------------------------------------------------------------------------


def make_phone_folder(target: Path, models: Path, shipped: dict, folder: Path, variant: dict, write) -> None:
    """A models folder for `-Pghadd.modelsDir`: the shipped files with the variant as the shared encoder."""
    target.mkdir(parents=True, exist_ok=True)
    file = f"gender-{variant['variant']}.tflite"
    shutil.copyfile(folder / variant["file"], target / file)
    for extra in ("detector.tflite", "face_detector.tflite", "NOTICE.txt"):
        if (models / extra).is_file():
            shutil.copyfile(models / extra, target / extra)
    write(target, phone_document(shipped, variant, file, variant["sha256"], variant["size"]))


def _tensors(directory: Path, entries: list[dict], spec: dict):
    from PIL import Image

    from ghadd_ml.boxes import letterbox
    from ghadd_ml.tensors import to_input

    for entry in entries:
        with Image.open(directory / entry["file"]) as image:
            square, _ = letterbox(image.convert("RGB"), spec["inputSize"], tuple(spec["resize"]["padColor"]))
        yield to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])


def _latency(path: Path, threads: int) -> float:
    from ai_edge_litert.interpreter import Interpreter

    from export.litert import io_runner

    detail = Interpreter(model_path=str(path)).get_input_details()[0]
    run = io_runner(path, threads)
    tensor = np.random.default_rng(0).standard_normal(tuple(int(v) for v in detail["shape"])).astype(np.float32)
    for _ in range(3):
        run(tensor)
    times = []
    for _ in range(config.SPEED_TIMED_RUNS):
        start = time.perf_counter()
        run(tensor)
        times.append((time.perf_counter() - start) * 1000)
    return statistics.median(times)


def _load_gpu(folder: Path | None, fallback: Path | None) -> dict:
    gpu = json.loads((folder / "gpu.json").read_text()) if folder and (folder / "gpu.json").is_file() else {}
    if fallback and (fallback / "gpu.json").is_file():
        extra = json.loads((fallback / "gpu.json").read_text())
        for name, entry in extra.get("models", {}).items():
            mine = gpu.setdefault("models", {}).setdefault(name, {})
            if "verdict" not in (mine.get("analyzer") or {}):
                mine["analyzer"] = entry.get("analyzer")
    return gpu


def main() -> None:
    from ai_edge_litert import __version__ as python_litert

    from export.datasets import load_crops
    from export.litert import io_runner
    from ghadd_ml import contract
    from ghadd_ml.gender import head_probability

    parser = argparse.ArgumentParser()
    parser.add_argument("--shipped", type=Path, required=True, help="classifier job folder: gender.tflite")
    parser.add_argument("--face", type=Path, required=True, help="face job folder of the shipped encoder")
    parser.add_argument("--variants", type=Path, required=True)
    parser.add_argument("--data", type=Path, default=Path("data"))
    parser.add_argument("--faces", type=Path, default=Path("data-faces"))
    parser.add_argument("--gpu", type=Path, help="export.gpu_check folder")
    parser.add_argument("--gpu-fallback", type=Path, help="export.gpu_check --analyzer-only folder")
    parser.add_argument("--models", type=Path, help="the package job's models folder, for the phone folders")
    parser.add_argument("--out", type=Path, default=Path("build/variants-report"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)

    classifier = json.loads((args.shipped / "classifier.json").read_text())["contract"]
    face_head = json.loads((args.face / "face.json").read_text())["contract"]["head"]
    folders = {
        "body": args.data / "openimages" / "test",
        "face": args.faces / "fairface" / "test",
        "face_small": args.faces / "fairface" / "test-small",
    }
    entries = {name: load_crops(folder) for name, folder in folders.items()}
    women = {name: np.array([e["gender"] == "female" for e in found]) for name, found in entries.items()}
    gpu = _load_gpu(args.gpu, args.gpu_fallback)
    works = gpu.get("acceleratorWorks")

    def answers(embeddings: dict[str, np.ndarray], body: dict, face: dict) -> dict[str, np.ndarray]:
        return {name: head_probability(embeddings[name], body if name == "body" else face) for name in SETS}

    shipped_file = args.shipped / "gender.tflite"
    run = io_runner(shipped_file)
    shipped_embeddings = {
        name: np.concatenate([run(t) for t in _tensors(folders[name], entries[name], classifier)]) for name in SETS
    }
    shipped_heads = {"body": classifier["head"], "face": face_head}
    shipped_answers = answers(shipped_embeddings, shipped_heads["body"], shipped_heads["face"])
    latency = {str(t): _latency(shipped_file, t) for t in config.SPEED_THREADS}
    rows: dict[str, dict] = {
        "shipped": {
            "inputSize": classifier["inputSize"],
            "precision": classifier.get("precision", config.CLASSIFIER_PRECISION),
            "target": config.PHONE_ACCELERATORS["shipped"],
            "bytes": shipped_file.stat().st_size,
            "sets": {name: answer_stats(shipped_answers[name], women[name]) for name in SETS},
            "latency": latency,
            "speedup": 1.0,
            "gpu": gpu_verdict(gpu.get("models", {}).get("shipped"), works),
        }
    }

    variants = {}
    for report_file in sorted(args.variants.rglob("variant.json")):
        variant = json.loads(report_file.read_text())
        variants[variant["variant"]] = (report_file.parent, variant)
    order = [name for name in config.SPEED_VARIANTS if name in variants]
    for name in order:
        folder, variant = variants[name]
        row = {
            "inputSize": variant["inputSize"],
            "precision": variant["precision"],
            "target": variant["target"],
            "checks": variant.get("checks", {}),
            "calibrationCrops": variant.get("calibrationCrops"),
            "seconds": variant.get("seconds", {}),
        }
        npz = folder / "embeddings.npz"
        if variant.get("error") or not npz.is_file():
            row["error"] = variant.get("error") or "no embeddings"
            rows[name] = row
            continue
        try:
            with np.load(npz) as stored:
                embeddings = {key: stored[key] for key in SETS}
            own = answers(embeddings, variant["heads"]["body"], variant["heads"]["face"])
            reused = answers(embeddings, shipped_heads["body"], shipped_heads["face"])
            path = folder / variant["file"]
            row.update(
                bytes=path.stat().st_size,
                sets={key: answer_stats(own[key], women[key]) for key in SETS},
                agreement={key: same_label(own[key], shipped_answers[key]) for key in SETS},
                shippedHeads={
                    "body": answer_stats(reused["body"], women["body"])["accuracy"],
                    "face": answer_stats(reused["face"], women["face"])["accuracy"],
                },
                latency={str(t): _latency(path, t) for t in config.SPEED_THREADS},
                gpu=gpu_verdict(gpu.get("models", {}).get(name), works),
            )
            two = str(config.SPEED_THREADS[0])
            row["speedup"] = latency[two] / row["latency"][two]
        except Exception as error:
            row["error"] = f"report: {type(error).__name__}: {str(error)[:300]}"
        rows[name] = row
        print(json.dumps({name: {k: v for k, v in row.items() if k != "checks"}}), flush=True)

    sizes = {name: len(found) for name, found in entries.items()}
    lines = report_lines(rows, gpu, sizes)
    (args.out / "report.md").write_text("\n".join(lines) + "\n")
    (args.out / "report.json").write_text(json.dumps({"rows": rows, "gpu": gpu}, indent=1, default=str) + "\n")

    exported = [name for name in order if not rows[name].get("error")]
    version = litert_version(LIBS_VERSIONS.read_text()) if LIBS_VERSIONS.is_file() else None
    phone_ready = []
    if args.models is not None and (args.models / "models.json").is_file():
        shipped_document = json.loads((args.models / "models.json").read_text())
        for name in exported:
            folder, variant = variants[name]
            target = args.out / "phone" / name
            try:
                make_phone_folder(target, args.models, shipped_document, folder, variant, contract.write)
                phone_ready.append(name)
            except Exception as error:
                print(f"{name}: no phone folder: {error}", flush=True)
                shutil.rmtree(target, ignore_errors=True)
    (args.out / "phone-test.md").write_text(phone_note(version, python_litert, phone_ready))
    print("\n".join(lines))


if __name__ == "__main__":
    main()
