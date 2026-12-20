"""Gender scores from classifier output: zero-shot prompt embeddings or trained logits."""

from __future__ import annotations

from collections.abc import Mapping, Sequence

import numpy as np

LABELS = ("female", "male")


def softmax(logits: np.ndarray) -> np.ndarray:
    logits = np.asarray(logits, dtype=np.float64)
    shifted = logits - logits.max(axis=-1, keepdims=True)
    exp = np.exp(shifted)
    return exp / exp.sum(axis=-1, keepdims=True)


def l2_normalize(vectors: np.ndarray) -> np.ndarray:
    vectors = np.asarray(vectors, dtype=np.float64)
    norm = np.linalg.norm(vectors, axis=-1, keepdims=True)
    return vectors / np.maximum(norm, 1e-12)


def ensemble(text_embeddings: np.ndarray) -> np.ndarray:
    """Mean of L2-normalized prompt embeddings, normalized again (CLIP prompt ensembling)."""
    return l2_normalize(l2_normalize(text_embeddings).mean(axis=0))


def zero_shot_logits(
    embeddings: np.ndarray, prompts: Mapping[str, Sequence[Sequence[float]]], logit_scale: float
) -> np.ndarray:
    """Logit of class c = logitScale * mean over its prompts p of cos(embedding, p). Columns follow LABELS."""
    image = l2_normalize(np.atleast_2d(embeddings))
    columns = []
    for label in LABELS:
        vectors = l2_normalize(np.asarray(prompts[label], dtype=np.float64))
        columns.append(logit_scale * (image @ vectors.T).mean(axis=1))
    return np.stack(columns, axis=1)


def head_logits(embeddings: np.ndarray, head: Mapping) -> np.ndarray:
    """Logit of female = weights . e + bias, with e the L2-normalized embedding."""
    weights = np.asarray(head["weights"], dtype=np.float64)
    return l2_normalize(np.atleast_2d(embeddings)) @ weights + float(head["bias"])


def head_probability(embeddings: np.ndarray, head: Mapping) -> np.ndarray:
    """P(female) = sigmoid(weights . e + bias), with e the L2-normalized embedding."""
    return 1.0 / (1.0 + np.exp(-head_logits(embeddings, head)))


def female_probability(output: np.ndarray, classifier: Mapping) -> np.ndarray:
    """P(female) for each row of classifier output, following the contract's output format. An embedding
    classifier with a linear `head` uses the head; without one it uses the zero-shot prompts."""
    spec = classifier["output"]
    if spec["format"] == "embedding":
        if "head" in classifier:
            return head_probability(output, classifier["head"])
        logits = zero_shot_logits(output, classifier["prompts"], float(classifier["logitScale"]))
        return softmax(logits)[:, 0]
    if spec["format"] == "logits":
        probs = softmax(np.atleast_2d(output))
        return probs[:, list(spec["labels"]).index("female")]
    raise ValueError(f"unknown classifier output format {spec['format']!r}")
