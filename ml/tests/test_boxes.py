import numpy as np
import pytest
from PIL import Image

from ghadd_ml.boxes import Letterbox, coverage, crop, cxcywh_to_xyxy, iou, letterbox, nms


def test_iou_identical_disjoint_and_half():
    a = np.array([[0, 0, 10, 10]])
    b = np.array([[0, 0, 10, 10], [20, 20, 30, 30], [5, 0, 15, 10]])
    assert iou(a, b)[0] == pytest.approx([1.0, 0.0, 50 / 150])


def test_coverage_is_share_of_person_area():
    person = np.array([[0, 0, 10, 20]])
    covers = np.array([[0, 0, 10, 10], [-5, -5, 50, 50]])
    assert coverage(person, covers)[0] == pytest.approx([0.5, 1.0])


def test_cxcywh_to_xyxy():
    assert cxcywh_to_xyxy(np.array([[5, 10, 4, 6]]))[0] == pytest.approx([3, 7, 7, 13])


def test_nms_keeps_best_and_separate_boxes():
    boxes = np.array([[0, 0, 10, 10], [1, 1, 11, 11], [50, 50, 60, 60]])
    scores = np.array([0.8, 0.9, 0.5])
    assert nms(boxes, scores, 0.5).tolist() == [1, 2]
    assert nms(boxes, scores, 0.9).tolist() == [1, 0, 2]
    assert nms(np.empty((0, 4)), np.empty(0), 0.5).tolist() == []


def test_letterbox_pads_portrait_image_and_maps_back():
    image = Image.new("RGB", (100, 200), (255, 0, 0))
    square, box = letterbox(image, 50, (114, 114, 114))
    assert square.size == (50, 50)
    assert (box.width, box.height, box.pad_x, box.pad_y) == (25, 50, 12, 0)
    assert square.getpixel((0, 25)) == (114, 114, 114)
    assert square.getpixel((25, 25)) == (255, 0, 0)
    mapped = box.to_source(np.array([[12, 0, 37, 50]]), 100, 200)
    assert mapped[0] == pytest.approx([0, 0, 100, 200])


def test_letterbox_clips_boxes_to_source():
    box = Letterbox.fit(200, 100, 100)
    assert box.to_source(np.array([[-10, -10, 120, 120]]), 200, 100)[0] == pytest.approx([0, 0, 200, 100])


def test_crop_expands_and_clips():
    image = Image.new("RGB", (100, 100))
    assert crop(image, [10, 10, 30, 50]).size == (20, 40)
    assert crop(image, [10, 10, 30, 50], expand=0.5).size == (40, 70)
    assert crop(image, [90, 90, 100, 100], expand=1.0).size == (20, 20)
