"""Evaluate exported models on labeled screenshots.

    python -m eval --images DIR --labels labels.json --models DIR [--hide-threshold 0.5] [--json report.json]

--models is a folder with models.json and the .tflite files. Needs the `export` extra (LiteRT).
"""

from __future__ import annotations

import argparse
import json
from collections.abc import Iterator
from pathlib import Path

from PIL import Image

from eval import labels
from eval.harness import TARGETS, evaluate, format_table


def samples(images: Path, labeled: list[labels.LabeledImage]) -> Iterator:
    for entry in labeled:
        with Image.open(images / entry.file) as image:
            yield image.convert("RGB"), entry.people


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--images", type=Path, required=True)
    parser.add_argument("--labels", type=Path, required=True)
    parser.add_argument("--models", type=Path, required=True)
    parser.add_argument("--target", choices=TARGETS, action="append")
    parser.add_argument("--hide-threshold", type=float, default=0.5)
    parser.add_argument("--cover", type=float, default=0.5)
    parser.add_argument("--json", type=Path)
    args = parser.parse_args(argv)

    from ghadd_ml.shield import load_tflite

    model = load_tflite(args.models)
    reports = evaluate(
        samples(args.images, labels.load(args.labels)),
        model,
        targets=args.target or TARGETS,
        hide_threshold=args.hide_threshold,
        cover=args.cover,
    )
    print(format_table(reports))
    if args.json:
        args.json.write_text(json.dumps({t: r.to_dict() for t, r in reports.items()}, indent=2) + "\n")


if __name__ == "__main__":
    main()
