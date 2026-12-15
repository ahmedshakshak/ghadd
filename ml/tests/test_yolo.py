import numpy as np
import pytest

from ghadd_ml.yolo import decode_people


def _output(anchors: list[tuple[float, float, float, float, float, float]]) -> np.ndarray:
    """Rows: cx, cy, w, h, person score, other class score."""
    return np.asarray(anchors, dtype=np.float32).T[None, ...]


def test_decode_normalized_filters_scores_and_suppresses_duplicates():
    output = _output(
        [
            (0.5, 0.5, 0.2, 0.4, 0.9, 0.0),
            (0.51, 0.5, 0.2, 0.4, 0.8, 0.0),
            (0.1, 0.1, 0.1, 0.1, 0.1, 0.9),
            (0.8, 0.8, 0.1, 0.2, 0.3, 0.0),
        ]
    )
    boxes, scores = decode_people(
        output, person_class=0, score_threshold=0.25, iou_threshold=0.5, input_size=100, coordinates="normalized"
    )
    assert scores.tolist() == pytest.approx([0.9, 0.3])
    assert boxes[0] == pytest.approx([40, 30, 60, 70])
    assert boxes[1] == pytest.approx([75, 70, 85, 90])


def test_decode_pixels_and_other_class():
    output = _output([(50, 50, 20, 40, 0.1, 0.9)])
    boxes, scores = decode_people(
        output, person_class=1, score_threshold=0.5, iou_threshold=0.5, input_size=100, coordinates="pixels"
    )
    assert scores.tolist() == pytest.approx([0.9])
    assert boxes[0] == pytest.approx([40, 30, 60, 70])


@pytest.mark.parametrize(("shape", "coordinates"), [((1, 4, 3), "pixels"), ((1, 6, 3), "cm")])
def test_decode_rejects_bad_shape_and_coordinates(shape, coordinates):
    with pytest.raises(ValueError):
        decode_people(
            np.zeros(shape),
            person_class=0,
            score_threshold=0.0,
            iou_threshold=0.5,
            input_size=1,
            coordinates=coordinates,
        )
