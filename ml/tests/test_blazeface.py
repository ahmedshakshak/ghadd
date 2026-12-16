import numpy as np
import pytest

from ghadd_ml.blazeface import anchor_centers, decode_faces, sigmoid

SHORT_RANGE = [{"stride": 8, "perCell": 2}, {"stride": 16, "perCell": 6}]


def test_short_and_full_range_anchor_counts():
    assert len(anchor_centers(128, SHORT_RANGE, 0.5)) == 896
    assert len(anchor_centers(192, [{"stride": 4, "perCell": 1}], 0.5)) == 2304


def test_anchor_order_is_rows_then_columns_then_anchors_per_cell():
    centers = anchor_centers(128, SHORT_RANGE, 0.5)
    assert centers[0].tolist() == [4.0, 4.0]
    assert centers[1].tolist() == [4.0, 4.0]
    assert centers[2].tolist() == [12.0, 4.0]
    assert centers[32].tolist() == [4.0, 12.0]
    # The stride-16 group starts after 16 x 16 x 2 anchors, six per cell.
    assert centers[512:518].tolist() == [[8.0, 8.0]] * 6
    assert centers[-1].tolist() == [120.0, 120.0]


def _outputs(anchors: int, hits: dict[int, tuple[list[float], float]]) -> tuple[np.ndarray, np.ndarray]:
    boxes = np.zeros((1, anchors, 16), dtype=np.float32)
    scores = np.full((1, anchors, 1), -10.0, dtype=np.float32)
    for index, (box, logit) in hits.items():
        boxes[0, index, :4] = box
        scores[0, index, 0] = logit
    return boxes, scores


def test_decodes_boxes_relative_to_the_anchor_center():
    anchors = anchor_centers(128, SHORT_RANGE, 0.5)
    boxes, scores = _outputs(896, {2: ([1.0, -2.0, 20.0, 10.0], 3.0)})
    found, conf = decode_faces(boxes, scores, anchors, score_threshold=0.5, iou_threshold=0.3)
    # Anchor 2 is centered at (12, 4).
    assert found.tolist() == [[3.0, -3.0, 23.0, 7.0]]
    assert conf[0] == pytest.approx(sigmoid(3.0))


def test_threshold_and_nms():
    anchors = anchor_centers(128, SHORT_RANGE, 0.5)
    hits = {
        0: ([0.0, 0.0, 8.0, 8.0], 1.0),  # weaker duplicate of anchor 1
        1: ([0.0, 0.0, 8.0, 8.0], 2.0),
        600: ([0.0, 0.0, 30.0, 30.0], 0.5),
        700: ([0.0, 0.0, 30.0, 30.0], -1.0),  # below 0.5 after the sigmoid
        800: ([0.0, 0.0, 0.0, 30.0], 4.0),  # zero width
    }
    found, conf = decode_faces(*_outputs(896, hits), anchors, score_threshold=0.5, iou_threshold=0.3)
    assert len(found) == 2
    assert conf[0] == pytest.approx(sigmoid(2.0))
    assert conf[1] == pytest.approx(sigmoid(0.5))


def test_scores_are_clipped_before_the_sigmoid():
    assert sigmoid(np.array([1e6, -1e6])).tolist() == pytest.approx([1.0, 0.0])


def test_rejects_outputs_that_do_not_fit_the_anchors():
    anchors = anchor_centers(128, SHORT_RANGE, 0.5)
    with pytest.raises(ValueError, match="anchors"):
        decode_faces(*_outputs(895, {}), anchors, score_threshold=0.5, iou_threshold=0.3)
