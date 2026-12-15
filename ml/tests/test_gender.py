import numpy as np
import pytest

from ghadd_ml.gender import ensemble, female_probability, softmax, zero_shot_logits


def test_softmax_rows_sum_to_one_and_resist_overflow():
    probs = softmax(np.array([[1000.0, 1000.0], [0.0, np.log(3.0)]]))
    assert probs.sum(axis=1) == pytest.approx([1, 1])
    assert probs[0] == pytest.approx([0.5, 0.5])
    assert probs[1] == pytest.approx([0.25, 0.75])


def test_ensemble_is_normalized_mean():
    vector = ensemble(np.array([[2.0, 0.0], [0.0, 3.0]]))
    assert vector == pytest.approx([np.sqrt(0.5), np.sqrt(0.5)])


def test_zero_shot_logits_average_prompts_per_class():
    prompts = {"female": [[1.0, 0.0], [0.0, 1.0]], "male": [[-1.0, 0.0]]}
    logits = zero_shot_logits(np.array([2.0, 0.0]), prompts, logit_scale=10.0)
    assert logits[0] == pytest.approx([5.0, -10.0])


def test_female_probability_embedding(document):
    spec = document["genderClassifier"]
    probability = female_probability(np.array([[0.9, 0.1], [0.1, 0.9]]), spec)
    assert probability[0] > 0.99
    assert probability[1] < 0.01


def test_female_probability_logits_follow_label_order(document):
    spec = document["genderClassifier"]
    spec["output"] = {"format": "logits", "labels": ["male", "female"]}
    assert female_probability(np.array([[0.0, np.log(3.0)]]), spec)[0] == pytest.approx(0.75)


def test_female_probability_rejects_unknown_format(document):
    spec = document["genderClassifier"]
    spec["output"] = {"format": "boxes"}
    with pytest.raises(ValueError):
        female_probability(np.zeros((1, 2)), spec)
