"""Trains child heads on the face embeddings and measures them (second try). Runs in CI only. Nothing here ships.

    python -m export.child_train --embeddings build/embed --out build/child

- Data: export/child_embed.py. Needs numpy only.
- Heads: age groups from the embedding, as one linear layer or with one hidden layer. P(0-9) is the sum of the two
  youngest groups; P(0-2) is the youngest alone. Open Images adults train as "20 and up", with no exact group.
- Thresholds: picked on the train faces with out-of-fold answers (no image is judged by a head that saw it), so that
  at most a given share of girls 10-19 and of women 20+ would be called a child in one capture. The validation faces
  only measure.
- Votes: the head must pass the threshold in the first 1, 2 or 3 views. No face found counts as not called a child.
"""

from __future__ import annotations

import argparse
import itertools
import json
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from export.face_data import AGES

BABY, KID, TEEN = 0, 1, 2
OLDER = tuple(range(TEEN + 1, len(AGES)))
FOLDS = 5
EPOCHS = 40
BATCH = 512
RATE = 3e-3
DECAY = 1e-3
DROPOUT = 0.2
HEADS = {"linear": 0, "hidden-256": 256}
TARGETS = {"0-9": (BABY, KID), "0-2": (BABY,)}
LIMITS = (0.01, 0.005, 0.002, 0.001)
VOTES = (1, 2, 3)
SEED = 20261223


@dataclass(frozen=True)
class Faces:
    embeddings: np.ndarray  # (images, views, dim), NaN where no face was found
    age: np.ndarray
    female: np.ndarray
    image: np.ndarray

    @staticmethod
    def load(path: Path) -> Faces:
        with np.load(path) as data:
            return Faces(data["embeddings"].astype(np.float32), data["age"], data["female"], data["image"])

    def only(self, keep: np.ndarray) -> Faces:
        return Faces(self.embeddings[keep], self.age[keep], self.female[keep], self.image[keep])


def join(parts: Sequence[Faces]) -> Faces:
    names = ("embeddings", "age", "female", "image")
    return Faces(*(np.concatenate([getattr(part, name) for part in parts]) for name in names))


def softmax(logits: np.ndarray) -> np.ndarray:
    shifted = np.exp(logits - logits.max(axis=1, keepdims=True))
    return shifted / shifted.sum(axis=1, keepdims=True)


class AgeHead:
    """Embedding to age groups. `hidden` 0: one linear layer. Trained with Adam, weight decay and dropout."""

    def __init__(self, hidden: int, seed: int = SEED):
        self.hidden = hidden
        self.rng = np.random.default_rng(seed)
        self.params: list[np.ndarray] = []

    def _forward(self, x: np.ndarray, drop: bool = False) -> tuple[list[np.ndarray], np.ndarray]:
        inputs = [x]
        if self.hidden:
            h = np.maximum(x @ self.params[0] + self.params[1], 0)
            if drop:
                h = h * (self.rng.random(h.shape) >= DROPOUT) / (1 - DROPOUT)
            inputs.append(h)
        return inputs, softmax(inputs[-1] @ self.params[-2] + self.params[-1])

    def fit(self, x: np.ndarray, allowed: np.ndarray, weight: np.ndarray, epochs: int = EPOCHS) -> AgeHead:
        """`allowed` (images, groups): the groups each face may belong to. The loss is -log of their summed P."""
        self.mean, self.std = x.mean(axis=0), x.std(axis=0) + 1e-6
        x = ((x - self.mean) / self.std).astype(np.float32)
        sizes = [x.shape[1], *([self.hidden] if self.hidden else []), allowed.shape[1]]
        self.params = []
        for a, b in itertools.pairwise(sizes):
            self.params += [self.rng.normal(0, np.sqrt(1 / a), (a, b)).astype(np.float32), np.zeros(b, np.float32)]
        first = [np.zeros_like(p) for p in self.params]
        second = [np.zeros_like(p) for p in self.params]
        steps = epochs * int(np.ceil(len(x) / BATCH))
        step = 0
        for _ in range(epochs):
            order = self.rng.permutation(len(x))
            for at in range(0, len(x), BATCH):
                batch = order[at : at + BATCH]
                inputs, p = self._forward(x[batch], drop=True)
                share = p * allowed[batch]
                share /= np.maximum(share.sum(axis=1, keepdims=True), 1e-12)
                delta = (p - share) * weight[batch, None] / len(batch)
                grads = [inputs[-1].T @ delta, delta.sum(axis=0)]
                if self.hidden:
                    back = (delta @ self.params[2].T) * (inputs[1] > 0)
                    grads = [inputs[0].T @ back, back.sum(axis=0), *grads]
                step += 1
                rate = RATE * 0.5 * (1 + np.cos(np.pi * step / steps))
                for i, g in enumerate(grads):
                    first[i] = 0.9 * first[i] + 0.1 * g
                    second[i] = 0.999 * second[i] + 0.001 * g * g
                    move = first[i] / (1 - 0.9**step) / (np.sqrt(second[i] / (1 - 0.999**step)) + 1e-8)
                    decay = DECAY * self.params[i] if i % 2 == 0 else 0.0
                    self.params[i] = (self.params[i] - rate * (move + decay)).astype(np.float32)
        return self

    def probability(self, x: np.ndarray) -> np.ndarray:
        return self._forward((x - self.mean) / self.std)[1]


def allowed_groups(age: np.ndarray) -> np.ndarray:
    allowed = np.zeros((len(age), len(AGES)), dtype=np.float32)
    known = age >= 0
    allowed[np.flatnonzero(known), age[known]] = 1
    allowed[np.ix_(~known, OLDER)] = 1
    return allowed


def group_weights(age: np.ndarray) -> np.ndarray:
    """Softens the imbalance between age groups: weight 1/sqrt(count), mean 1."""
    _values, index, counts = np.unique(age, return_inverse=True, return_counts=True)
    weight = 1 / np.sqrt(counts[index])
    return (weight / weight.mean()).astype(np.float32)


def train(faces: Faces, hidden: int, epochs: int = EPOCHS) -> AgeHead:
    return AgeHead(hidden).fit(faces.embeddings[:, 0], allowed_groups(faces.age), group_weights(faces.age), epochs)


def out_of_fold(faces: Faces, hidden: int, folds: int = FOLDS, epochs: int = EPOCHS) -> np.ndarray:
    """Each train face's age answer from a head that never saw its image."""
    images, index = np.unique(faces.image, return_inverse=True)
    fold = np.random.default_rng(SEED).permutation(len(images))[index] % folds
    answers = np.empty((len(faces.age), len(AGES)))
    for k in range(folds):
        head = train(faces.only(fold != k), hidden, epochs)
        answers[fold == k] = head.probability(faces.embeddings[fold == k, 0])
    return answers


def score(probability: np.ndarray, target: tuple[int, ...]) -> np.ndarray:
    """log-odds of the target groups, so strict thresholds keep their detail."""
    inside = probability[:, list(target)].sum(axis=1)
    rest = probability[:, [g for g in range(probability.shape[1]) if g not in target]].sum(axis=1)
    return np.log(np.maximum(inside, 1e-12)) - np.log(np.maximum(rest, 1e-12))


def threshold_for(scores: np.ndarray, groups: Sequence[np.ndarray], limit: float) -> float:
    """The lowest threshold at which at most `limit` of every group scores above it."""
    cuts = []
    for group in groups:
        ordered = np.sort(scores[group])[::-1]
        cuts.append(ordered[min(int(limit * len(ordered)), len(ordered) - 1)])
    return float(max(cuts))


def view_scores(head: AgeHead, faces: Faces, target: tuple[int, ...]) -> np.ndarray:
    """(images, views); minus infinity where no face was found."""
    count, views, dim = faces.embeddings.shape
    flat = faces.embeddings.reshape(-1, dim)
    found = ~np.isnan(flat[:, 0])
    scores = np.full(len(flat), -np.inf)
    scores[found] = score(head.probability(flat[found]), target)
    return scores.reshape(count, views)


def test_groups(faces: Faces) -> dict[str, np.ndarray]:
    girl, age = faces.female, faces.age
    return {
        "0-2": age == BABY,
        "3-9": age == KID,
        "girls 10-19": (age == TEEN) & girl,
        "women 20+": (age > TEEN) & girl,
        "boys 10-19": (age == TEEN) & ~girl,
        "men 20+": (age > TEEN) & ~girl,
    }


def count(called: np.ndarray, mask: np.ndarray) -> dict[str, int]:
    return {"called": int(np.sum(called & mask)), "people": int(mask.sum())}


def measure(scores: Mapping[str, np.ndarray], groups: Mapping[str, Mapping], cut: float, votes: int) -> dict:
    result = {}
    for name, values in scores.items():
        called = np.all(values[:, :votes] > cut, axis=1)
        result[name] = {group: count(called, mask) for group, mask in groups[name].items()}
    return result


def cell(value: Mapping[str, int]) -> str:
    people = value["people"]
    return f"{value['called']}/{people} ({value['called'] / people:.1%})" if people else "-"


def report(results: list[dict], counts: Mapping) -> str:
    lines = [
        "## Child head, second try (benchmark, not shipped)",
        "",
        f"Trained on {counts['faces']} face images: {counts['groups']}.",
        "",
        "`limit`: the share of girls 10-19 and women 20+ the threshold allowed on the train faces, in one capture.",
        "Good: 0-2 and 3-9 high. Bad: girls 10-19 and women 20+ above 0.",
    ]
    for target in TARGETS:
        for test in results[0]["tests"]:
            columns = list(results[0]["tests"][test])
            lines += ["", f"### Ages {target}, measured on {test}", ""]
            lines += [f"| Head | Limit | Votes | {' | '.join(columns)} |", "|" + " --- |" * (3 + len(columns))]
            for r in results:
                if r["target"] == target:
                    cells = " | ".join(cell(r["tests"][test][c]) for c in columns)
                    lines.append(f"| {r['head']} | {r['limit']:.1%} | {r['votes']} | {cells} |")
    return "\n".join(lines) + "\n"


def run(train_faces: Faces, tests: Mapping[str, Faces], epochs: int = EPOCHS) -> tuple[list[dict], dict]:
    groups = {
        name: {"women": f.female, "men": ~f.female} if (f.age < 0).all() else test_groups(f)
        for name, f in tests.items()
    }
    results, heads = [], {}
    judged = test_groups(train_faces)
    for name, hidden in HEADS.items():
        answers = out_of_fold(train_faces, hidden, epochs=epochs)
        head = heads[name] = train(train_faces, hidden, epochs)
        for target, members in TARGETS.items():
            fold_scores = score(answers, members)
            scores = {test: view_scores(head, faces, members) for test, faces in tests.items()}
            for limit in LIMITS:
                cut = threshold_for(fold_scores, [judged["girls 10-19"], judged["women 20+"]], limit)
                for votes in VOTES:
                    row = {"head": name, "target": target, "limit": limit, "votes": votes, "logOdds": cut}
                    results.append(row | {"tests": measure(scores, groups, cut, votes)})
        print(f"{name} done", flush=True)
    return results, heads


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--embeddings", type=Path, default=Path("build/embed"))
    parser.add_argument("--out", type=Path, default=Path("build/child"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    adults = Faces.load(args.embeddings / "oi-train.npz")
    adults = adults.only(~np.isnan(adults.embeddings[:, 0, 0]))
    adults = Faces(adults.embeddings, adults.age, adults.female, adults.image + 100_000_000)
    faces = join([*(Faces.load(p) for p in sorted(args.embeddings.glob("train-*.npz"))), adults])
    names = ("validation", "validation-small", "oi-adults", "oi-children")
    tests = {name: Faces.load(args.embeddings / f"{name}.npz") for name in names}
    results, heads = run(faces, tests)
    counts = {
        "faces": len(faces.age),
        "groups": {name: int(np.sum(faces.age == i)) for i, name in enumerate(AGES)}
        | {"Open Images adults": int(np.sum(faces.age < 0))},
    }
    (args.out / "child.json").write_text(json.dumps({"train": counts, "results": results}, indent=1) + "\n")
    for name, head in heads.items():
        params = {f"p{i}": p for i, p in enumerate(head.params)}
        np.savez_compressed(args.out / f"head-{name}.npz", mean=head.mean, std=head.std, **params)
    text = report(results, counts)
    (args.out / "child.md").write_text(text)
    print(text)


if __name__ == "__main__":
    main()
