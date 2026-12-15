import numpy as np
import pytest
from PIL import Image

from ghadd_ml.shield import Shield


def test_pipeline_maps_boxes_to_source_and_scores_crops(document):
    # 64x32 image letterboxed into 32x32: scale 0.5, pad_y 8. A red woman on the left, a blue man on the right.
    image = Image.new("RGB", (64, 32), (0, 0, 0))
    image.paste((255, 0, 0), (0, 0, 32, 32))
    image.paste((0, 0, 255), (32, 0, 64, 32))
    detector_inputs: list[np.ndarray] = []

    def detect(tensor: np.ndarray) -> np.ndarray:
        detector_inputs.append(tensor)
        # cx, cy, w, h normalized to the 32 px input; person score; other class score.
        anchors = [
            (0.25, 0.5, 0.5, 0.5, 0.9, 0.0),
            (0.75, 0.5, 0.5, 0.5, 0.8, 0.0),
            (0.5, 0.5, 0.1, 0.1, 0.1, 0.9),
            (0, 0, 0, 0, 0, 0),
        ]
        return np.asarray(anchors, dtype=np.float32).T[None, ...]

    def classify(tensor: np.ndarray) -> np.ndarray:
        assert tensor.shape == (1, 3, 8, 8)
        red = tensor[0, 0].mean() > tensor[0, 2].mean()
        return np.array([[1.0, 0.0]] if red else [[0.0, 1.0]], dtype=np.float32)

    people = Shield(document, detect, classify).people(image)

    assert detector_inputs[0].shape == (1, 3, 32, 32)
    assert detector_inputs[0][0, :, 0, 0] == pytest.approx([114 / 255] * 3)
    assert [round(p.score, 2) for p in people] == [0.9, 0.8]
    assert people[0].box == pytest.approx([0, 0, 32, 32])
    assert people[1].box == pytest.approx([32, 0, 64, 32])
    assert people[0].female > 0.99
    assert people[1].female < 0.01
