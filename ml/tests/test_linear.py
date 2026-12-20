import numpy as np
import pytest

from ghadd_ml.linear import fit, fit_with_validation, out_of_fold_logits, sigmoid


def _data(seed: int = 0, n: int = 400):
    rng = np.random.default_rng(seed)
    labels = rng.integers(0, 2, n)
    features = rng.normal(size=(n, 5))
    features[:, 0] += np.where(labels == 1, 1.5, -1.5)
    return features, labels


def test_sigmoid_is_stable():
    assert sigmoid(np.array([-1000.0, 0.0, 1000.0])) == pytest.approx([0.0, 0.5, 1.0])


def test_fit_learns_the_informative_feature():
    features, labels = _data()
    head = fit(features, labels, l2=1.0)
    accuracy = np.mean((head.probability(features) >= 0.5) == labels)
    assert accuracy > 0.9
    assert abs(head.weight[0]) > 5 * np.max(np.abs(head.weight[1:]))


def test_stronger_l2_shrinks_weights():
    features, labels = _data()
    assert np.linalg.norm(fit(features, labels, l2=100.0).weight) < np.linalg.norm(fit(features, labels, l2=0.1).weight)


def test_fit_with_validation_returns_a_tried_l2():
    features, labels = _data(seed=1)
    head, l2 = fit_with_validation(features, labels, l2_values=(0.1, 10.0))
    assert l2 in (0.1, 10.0)
    assert np.mean((head.probability(features) >= 0.5) == labels) > 0.9


def test_out_of_fold_logits_come_from_heads_that_did_not_see_the_row():
    features, labels = _data(seed=2, n=50)
    logits = out_of_fold_logits(features, labels, l2=1.0, folds=5, seed=3)
    order = np.random.default_rng(3).permutation(50)
    held = np.array_split(order, 5)[1]
    rest = np.setdiff1d(order, held)
    np.testing.assert_allclose(logits[held], fit(features[rest], labels[rest], 1.0).logits(features[held]))
    # A row's own label does not leak in: one flipped label leaves its own logit unchanged.
    flipped = labels.copy()
    flipped[held[0]] = 1 - flipped[held[0]]
    assert out_of_fold_logits(features, flipped, l2=1.0, folds=5, seed=3)[held[0]] == pytest.approx(logits[held[0]])
    assert np.mean((logits >= 0) == labels) > 0.8
