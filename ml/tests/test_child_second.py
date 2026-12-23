import io

import numpy as np
import pytest
from PIL import Image

from export import child_embed, child_train
from export.child_train import Faces

DIM = 16


def _faces(rng, per_age=60, views=3, ages=range(9)) -> Faces:
    """Age sits along the first embedding axis, so a head can learn it."""
    age = np.repeat(np.array(list(ages), dtype=np.int8), per_age)
    x = rng.normal(0, 0.3, (len(age), views, DIM)).astype(np.float32)
    x[:, :, 0] += age[:, None]
    return Faces(x, age, np.arange(len(age)) % 2 == 0, np.arange(len(age)) // 2)


@pytest.mark.parametrize("hidden", [0, 32])
def test_a_head_learns_ages_and_unknown_adults_are_never_young(hidden):
    faces = _faces(np.random.default_rng(0))
    adults = _faces(np.random.default_rng(1), ages=range(4, 7))
    adults = Faces(adults.embeddings, np.full(len(adults.age), -1, dtype=np.int8), adults.female, adults.image + 9999)
    head = child_train.train(child_train.join([faces, adults]), hidden, epochs=4000)
    p = head.probability(faces.embeddings[:, 0])
    young = p[:, :2].sum(axis=1)
    assert young[faces.age == 0].min() > 0.5
    assert young[faces.age >= 4].max() < 0.2
    assert np.allclose(p.sum(axis=1), 1)


def test_unknown_ages_may_be_any_adult_group():
    allowed = child_train.allowed_groups(np.array([0, -1], dtype=np.int8))
    assert allowed[0].tolist() == [1, 0, 0, 0, 0, 0, 0, 0, 0]
    assert allowed[1].tolist() == [0, 0, 0, 1, 1, 1, 1, 1, 1]


def test_out_of_fold_keeps_versions_of_one_image_together(monkeypatch):
    faces = _faces(np.random.default_rng(0), per_age=20)
    seen = []

    class Head:
        def probability(self, x):
            return np.zeros((len(x), 9))

    monkeypatch.setattr(child_train, "train", lambda f, hidden, epochs: seen.append(set(f.image.tolist())) or Head())
    child_train.out_of_fold(faces, 0)
    everyone = set(faces.image.tolist())
    held = [everyone - s for s in seen]
    assert set().union(*held) == everyone
    assert sum(map(len, held)) == len(everyone)


def test_threshold_respects_the_limit_in_every_group():
    scores = np.arange(200.0)
    first, second = np.arange(200) < 100, np.arange(200) >= 100
    cut = child_train.threshold_for(scores, [first, second], 0.05)
    assert np.sum(scores[second] > cut) == 5
    assert np.sum(scores[first] > cut) == 0
    assert np.sum(scores > child_train.threshold_for(scores, [first, second], 0.001)) == 0


def test_a_lost_face_is_never_called_a_child():
    scores = {"validation": np.array([[5.0, 5.0, -np.inf], [5.0, 5.0, 5.0]])}
    groups = {"validation": {"0-2": np.array([True, True])}}
    assert child_train.measure(scores, groups, 1.0, 2)["validation"]["0-2"] == {"called": 2, "people": 2}
    assert child_train.measure(scores, groups, 1.0, 3)["validation"]["0-2"] == {"called": 1, "people": 2}


def test_run_and_report(tmp_path):
    tests = {"validation": _faces(np.random.default_rng(2), 20), "oi-adults": _faces(np.random.default_rng(3), 5)}
    adults = tests["oi-adults"]
    tests["oi-adults"] = Faces(adults.embeddings, np.full(len(adults.age), -1), adults.female, adults.image)
    results, heads = child_train.run(_faces(np.random.default_rng(0)), tests, epochs=5)
    assert len(results) == 2 * 2 * 4 * 3 and set(heads) == {"linear", "hidden-256"}
    text = child_train.report(results, {"faces": 1, "groups": {}})
    tables = [line for line in text.splitlines() if line.startswith("| linear")]
    assert len(tables) == 2 * 2 * 4 * 3


def _row(age, gender=1):
    data = io.BytesIO()
    Image.new("RGB", (40, 40), (age, 0, 0)).save(data, "PNG")
    return {"image": {"bytes": data.getvalue()}, "age": age, "gender": gender, "race": 0}


def test_train_rows_keep_all_young_faces_and_skip_missed_ones(tmp_path):
    def embed(image):
        return None if image.width < 40 else np.ones(4)

    rows = [_row(a) for a in (0, 1, 2)] + [_row(5)] * 200
    done = child_embed.train_rows(rows, embed, 4, 2, np.random.default_rng(0))
    assert [r[1] for r in done[:3]] == [0, 1, 2]
    assert 30 < len(done) - 3 < 80  # about 27% of the older faces, one version each: the shrunk one had no face
    assert done[0][3] == 2_000_000 and done[0][2]
    child_embed.save(tmp_path, "train-2", done)
    faces = Faces.load(tmp_path / "train-2.npz")
    assert faces.embeddings.shape == (len(done), 1, 4)


def test_test_rows_have_one_answer_per_view_and_keep_missed_faces():
    done = child_embed.test_rows([_row(1, gender=0)], lambda i: np.ones(4) if i.width == 40 else None, 4, None)
    answer, age, female, _ = done[0]
    assert answer.shape == (3, 4) and age == 1 and not female
    assert not np.isnan(answer[0]).any() and np.isnan(answer[1:]).all()


@pytest.mark.parametrize(("size", "found"), [(30, True), (20, False)])
def test_face_embedder_cuts_like_the_face_path_and_skips_tiny_faces(size, found):
    spec = {
        "inputSize": 8,
        "layout": "NHWC",
        "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
        "normalize": {"mean": [0.5] * 3, "std": [0.5] * 3},
        "crop": {"expand": 0.25},
        "fusion": {"minFaceScore": 0.5, "minFaceSize": 24.0},
    }

    class Detector:
        def best(self, image, region):
            return np.array([5.0, 5.0, 5.0 + size, 5.0 + size]), 0.9

    embed = child_embed.face_embedder(Detector(), lambda t: np.full((1, 4), t.shape[1], dtype=np.float32), spec)
    answer = embed(Image.new("RGB", (60, 60)))
    assert (answer is not None) == found
    if found:
        assert np.allclose(answer, 0.5)


def test_openimages_uses_the_child_labels_only_for_children(tmp_path, monkeypatch):
    built = {}

    def build(split, name, per_class, out, raw, rng):
        built[name] = dict(child_embed.datasets.OI_GENDERS)
        folder = out / "openimages" / name
        folder.mkdir(parents=True)
        Image.new("RGB", (40, 40)).save(folder / "a.jpg")
        (folder / "crops.json").write_text('[{"file": "a.jpg", "gender": "female"}]')

    monkeypatch.setattr(child_embed.datasets, "build_openimages", build)
    adults = dict(child_embed.datasets.OI_GENDERS)
    child_embed.openimages(tmp_path / "out", tmp_path / "raw", lambda i: np.ones(4), 4, np.random.default_rng(0))
    assert built == {"oi-train": adults, "oi-adults": adults, "oi-children": child_embed.OI_CHILDREN}
    assert adults == child_embed.datasets.OI_GENDERS
    assert Faces.load(tmp_path / "out" / "oi-adults.npz").embeddings.shape == (1, 3, 4)
    assert Faces.load(tmp_path / "out" / "oi-train.npz").embeddings.shape == (1, 1, 4)


def test_the_gpu_parts_split_the_faces_and_keep_every_child():
    kept = [(i, age) for part in range(4) for age in (0, 1, 2, 5) for i in range(120) if child_embed.in_gpu_part(i, age, part)]
    assert len(kept) == len(set(kept)) == 2 * 120 + 2 * 40
