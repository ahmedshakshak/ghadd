import numpy as np
import pytest

from ghadd_ml.linear import fit, fit_with_validation, sigmoid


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
