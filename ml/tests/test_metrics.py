import numpy as np
import pytest

from ghadd_ml.metrics import (
    Detections,
    accuracy,
    average_precision,
    average_precision_range,
    balanced_accuracy,
    found_truths,
    precision_recall_at,
)

TRUTH = [np.array([[0, 0, 10, 10], [20, 20, 30, 30]]), np.array([[0, 0, 10, 10]])]


def test_perfect_detections_score_one():
    preds = [Detections(TRUTH[0], np.array([0.9, 0.8])), Detections(TRUTH[1], np.array([0.7]))]
    assert average_precision(preds, TRUTH) == pytest.approx(1.0)
    assert average_precision_range(preds, TRUTH) == pytest.approx(1.0)
    assert precision_recall_at(preds, TRUTH, 0.75) == pytest.approx((1.0, 2 / 3))


def test_false_positive_ranked_first_lowers_ap():
    preds = [
        Detections(np.array([[50, 50, 60, 60], [0, 0, 10, 10], [20, 20, 30, 30]]), np.array([0.95, 0.9, 0.8])),
        Detections(TRUTH[1], np.array([0.7])),
    ]
    ap = average_precision(preds, TRUTH)
    assert 0.5 < ap < 1.0


def test_duplicates_count_once():
    twice = np.array([[0, 0, 10, 10], [0, 0, 10, 10]])
    preds = [Detections(twice, np.array([0.9, 0.8])), Detections(np.empty((0, 4)), np.empty(0))]
    precision, recall = precision_recall_at(preds, TRUTH, 0.5)
    assert precision == pytest.approx(0.5)
    assert recall == pytest.approx(1 / 3)


def test_no_predictions():
    preds = [Detections(np.empty((0, 4)), np.empty(0)) for _ in TRUTH]
    assert average_precision(preds, TRUTH) == 0.0


def test_accuracy_and_balanced_accuracy():
    probability = np.array([0.9, 0.8, 0.2, 0.6])
    labels = np.array([1, 1, 0, 0])
    assert accuracy(probability, labels) == pytest.approx(0.75)
    assert balanced_accuracy(probability, labels) == pytest.approx(0.75)
    assert balanced_accuracy(np.array([0.9, 0.9, 0.9]), np.array([1, 1, 0])) == pytest.approx(0.5)


def test_found_truths_flags_each_truth_box():
    preds = [
        Detections(np.array([[20, 20, 30, 30], [0, 0, 10, 10]]), np.array([0.9, 0.1])),
        Detections(TRUTH[1], np.array([0.6])),
    ]
    found = found_truths(preds, TRUTH, 0.5)
    assert found[0].tolist() == [False, True]
    assert found[1].tolist() == [True]
