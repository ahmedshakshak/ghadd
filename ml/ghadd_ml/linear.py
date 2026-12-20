"""L2-regularized logistic regression for a linear head on image embeddings (numpy only)."""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class LinearHead:
    """logit = features @ weight + bias; P(positive) = sigmoid(logit)."""

    weight: np.ndarray
    bias: float

    def logits(self, features: np.ndarray) -> np.ndarray:
        return np.atleast_2d(features) @ self.weight + self.bias

    def probability(self, features: np.ndarray) -> np.ndarray:
        return sigmoid(self.logits(features))


def sigmoid(x: np.ndarray) -> np.ndarray:
    return 0.5 * (1.0 + np.tanh(0.5 * np.asarray(x, dtype=np.float64)))


def fit(features: np.ndarray, labels: np.ndarray, l2: float = 1.0, iterations: int = 50) -> LinearHead:
    """Newton's method on mean log-loss + l2 / (2 n) * |w|^2. The bias is not regularized."""
    x = np.asarray(features, dtype=np.float64)
    y = np.asarray(labels, dtype=np.float64)
    n, dim = x.shape
    design = np.hstack([x, np.ones((n, 1))])
    penalty = np.full(dim + 1, l2 / n)
    penalty[-1] = 0.0
    params = np.zeros(dim + 1)
    for _ in range(iterations):
        p = sigmoid(design @ params)
        gradient = design.T @ (p - y) / n + penalty * params
        hessian = (design * (p * (1 - p))[:, None]).T @ design / n + np.diag(penalty) + 1e-9 * np.eye(dim + 1)
        step = np.linalg.solve(hessian, gradient)
        params -= step
        if np.max(np.abs(step)) < 1e-8:
            break
    return LinearHead(weight=params[:-1], bias=float(params[-1]))


def fit_with_validation(
    features: np.ndarray,
    labels: np.ndarray,
    l2_values: tuple[float, ...] = (0.01, 0.1, 1.0, 10.0, 100.0),
    seed: int = 0,
) -> tuple[LinearHead, float]:
    """Picks l2 on a 20% hold-out split by accuracy, then refits on all data. Returns the head and the chosen l2."""
    rng = np.random.default_rng(seed)
    order = rng.permutation(len(labels))
    cut = max(1, len(order) // 5)
    hold, train = order[:cut], order[cut:]
    best_l2, best_accuracy = l2_values[0], -1.0
    for l2 in l2_values:
        head = fit(features[train], labels[train], l2)
        accuracy = float(np.mean((head.probability(features[hold]) >= 0.5) == labels[hold]))
        if accuracy > best_accuracy:
            best_l2, best_accuracy = l2, accuracy
    return fit(features, labels, best_l2), best_l2


def out_of_fold_logits(
    features: np.ndarray, labels: np.ndarray, l2: float, folds: int = 5, seed: int = 0
) -> np.ndarray:
    """Each row's logit from a head fitted without that row's fold. These are validation answers on the train data."""
    features, labels = np.asarray(features, dtype=np.float64), np.asarray(labels)
    order = np.random.default_rng(seed).permutation(len(labels))
    logits = np.empty(len(labels))
    for held in np.array_split(order, folds):
        rest = np.setdiff1d(order, held)
        logits[held] = fit(features[rest], labels[rest], l2).logits(features[held])
    return logits
