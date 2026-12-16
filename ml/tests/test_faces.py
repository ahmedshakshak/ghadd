import numpy as np
import pytest
from PIL import Image

from ghadd_ml.blazeface import sigmoid
from ghadd_ml.faces import Face, FacePath, combine, search_region, usable


def test_search_region_is_the_top_square_or_the_whole_wide_box():
    assert search_region([10, 20, 30, 80]).tolist() == [10, 20, 30, 40]
    assert search_region([0, 0, 40, 20]).tolist() == [0, 0, 40, 20]
    with pytest.raises(ValueError):
        search_region([0, 0, 1, 1], "box")


@pytest.mark.parametrize(
    ("body", "face", "expected"),
    [
        (0.7, None, 0.7),  # no usable face: body
        (0.7, 0.95, 0.95),  # both female: the surer one
        (0.3, 0.05, 0.05),  # both male: the surer one
        (0.7, 0.05, 0.05),  # sure face male, weak body female: face
        (0.3, 0.97, 0.97),  # sure face female, weak body male: face
        (0.85, 0.05, None),  # sure face male, strong body female: no answer
        (0.6, 0.3, None),  # unsure face disagrees: no answer
        (None, 0.95, 0.95),  # no body answer: a sure face
        (None, 0.85, None),  # no body answer, unsure face: no answer
        (None, None, None),
    ],
)
def test_combine(body, face, expected):
    assert combine(body, face, face_sure=0.9, body_sure=0.8) == expected


def test_usable_needs_score_and_size(with_faces):
    fusion = with_faces["faceGender"]["fusion"]
    assert usable(Face(np.array([0, 0, 4, 5]), 0.6, 0.5), fusion)
    assert not usable(Face(np.array([0, 0, 3, 5]), 0.9, 0.5), fusion)
    assert not usable(Face(np.array([0, 0, 10, 10]), 0.59, 0.5), fusion)
    assert not usable(None, fusion)


class Fakes:
    """Face detector with one face at anchor 5 (center 6, 6 of the 16 px input), box 4 x 4 px."""

    def __init__(self):
        self.inputs = []

    def detect(self, tensor):
        self.inputs.append(tensor)
        boxes = np.zeros((1, 16, 16), dtype=np.float32)
        scores = np.full((1, 16, 1), -10.0, dtype=np.float32)
        boxes[0, 5, :4] = [0.0, 0.0, 4.0, 4.0]
        scores[0, 5, 0] = 3.0
        return [scores, boxes]  # order differs from the contract on purpose

    def classify(self, tensor):
        self.inputs.append(tensor)
        return np.array([[2.0, 0.0]], dtype=np.float32)


@pytest.mark.parametrize(
    ("person", "face"),
    [
        ([0, 0, 40, 100], [10, 10, 20, 20]),  # region 40 x 40, scale 0.4
        ([10, 20, 30, 80], [15, 25, 20, 30]),  # region 20 x 20 at (10, 20), scale 0.8
        ([0, 0, 40, 20], [10, 0, 20, 10]),  # wide box: whole box, padded 4 px top and bottom
    ],
)
def test_find_maps_the_face_back_to_the_image(with_faces, person, face):
    fakes = Fakes()
    path = FacePath(with_faces, fakes.detect, fakes.classify)
    found = path.find(Image.new("RGB", (40, 100), (90, 90, 90)), person)
    assert found is not None
    assert found.box.tolist() == pytest.approx(face)
    assert found.score == pytest.approx(sigmoid(3.0))
    assert found.female == pytest.approx(sigmoid(2.0))
    assert fakes.inputs[0].shape == (1, 16, 16, 3)
    assert fakes.inputs[1].shape == (1, 8, 8, 3)
    assert path.combined(0.6, found) == pytest.approx(sigmoid(2.0))
    assert path.combined(0.3, found) is None  # face 0.88 is not sure enough to overrule the body


def test_no_face_falls_back_to_the_body(with_faces):
    def empty(_):
        return [np.zeros((1, 16, 16)), np.full((1, 16, 1), -10.0)]

    path = FacePath(with_faces, empty, Fakes().classify)
    assert path.find(Image.new("RGB", (40, 100)), [0, 0, 40, 100]) is None
    assert path.combined(0.3, None) == 0.3


def test_outputs_must_match_the_contract(with_faces):
    path = FacePath(with_faces, lambda _: [np.zeros((1, 16, 4)), np.zeros((1, 16, 1))], Fakes().classify)
    with pytest.raises(ValueError, match="outputs"):
        path.find(Image.new("RGB", (40, 100)), [0, 0, 40, 100])
