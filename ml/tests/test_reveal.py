import json

import numpy as np
import pytest

from eval import reveal

# P(female) per crop: view 0 (crop), view 1 (inset).
CROPS = [
    ("female", [0.95, 0.9]),  # sure woman
    ("female", [0.12, 0.3]),  # woman read as a man at 0.88: the Marie Curie case
    ("female", [0.05, 0.04]),  # woman read as a sure man twice
    ("female", [0.06, 0.55]),  # sure man once, then a vote for woman
    ("male", [0.02, 0.03]),  # sure man
    ("male", [0.1, 0.05]),  # man at 0.9, then sure
    ("male", [0.3, 0.2]),  # unsure man
    ("male", [0.6, 0.01]),  # man read as a woman once
]


def _answers() -> reveal.Answers:
    genders = [g for g, _ in CROPS]
    views = [np.array([p[i] for _, p in CROPS]) for i in range(2)]
    return reveal.parse(json.loads(json.dumps(reveal.document(genders, views, ["crop", "inset"]))))


def test_old_rule_reveals_one_answer_at_085():
    answers = _answers()
    r = reveal.rates(answers, "women", reveal.shown_old(reveal.target_probability(answers, "women")))
    # Women with view 0 at P(male) >= 0.85: the 0.88, 0.95 and 0.94 cases.
    assert (r.wrong_reveals, r.target_people) == (3, 4)
    # Men with view 0 at P(male) < 0.85: 0.7 and 0.4.
    assert (r.over_hides, r.other_people) == (2, 4)


def test_votes_need_two_sure_answers_and_no_target_vote():
    answers = _answers()
    p = reveal.target_probability(answers, "women")
    both = reveal.rates(answers, "women", reveal.shown_votes(p, 0.92))
    # Only the woman read as a sure man in both views is revealed.
    assert (both.wrong_reveals, both.over_hides) == (1, 3)
    worst = reveal.rates(answers, "women", reveal.shown_votes(p, 0.92, same_answer_twice=True))
    # View 0 twice: the 0.95 and 0.94 women are revealed; the 0.88 one is not. Men at 0.9, 0.7 and 0.4 stay hidden.
    assert (worst.wrong_reveals, worst.over_hides) == (2, 3)


def test_men_as_target_mirror_the_labels():
    answers = _answers()
    p = reveal.target_probability(answers, "men")
    r = reveal.rates(answers, "men", reveal.shown_votes(p, 0.88))
    # Women at P(female) >= 0.88 in both views, with no view at P(male) >= 0.5: only the first.
    assert (r.wrong_reveals, r.target_people, r.over_hides, r.other_people) == (0, 4, 3, 4)


def test_a_threshold_tie_counts_as_a_vote():
    answers = reveal.parse({"version": 1, "views": ["crop"], "crops": [{"gender": "male", "female": [0.08]}]})
    shown = reveal.shown_votes(reveal.target_probability(answers, "women"), 0.92, same_answer_twice=True)
    assert shown.tolist() == [True]


def test_table_lists_every_rule_per_target():
    text = reveal.format_table(reveal.rows(_answers(), 0.85, (0.92, 0.95)))
    assert text.count("| women |") == 5
    assert text.count("| men |") == 5
    assert "votes >= 0.92, views crop + inset" in text
    assert "| women | old: one answer >= 0.85 | 75.0% (3/4) | 50.0% (2/4) |" in text


def test_one_view_has_no_views_row(tmp_path, capsys):
    path = tmp_path / "answers.json"
    path.write_text(json.dumps({"version": 1, "views": ["crop"], "crops": [{"gender": "female", "female": [0.5]}]}))
    reveal.main(["--answers", str(path)])
    out = capsys.readouterr().out
    assert "same answer twice" in out
    assert "views crop" not in out


@pytest.mark.parametrize(
    "doc",
    [
        {"version": 2, "views": ["crop"], "crops": []},
        {"version": 1, "views": ["crop"], "crops": [{"gender": "unknown", "female": [0.5]}]},
        {"version": 1, "views": ["crop"], "crops": [{"gender": "female", "female": [1.5]}]},
    ],
)
def test_parse_rejects_bad_documents(doc):
    with pytest.raises(ValueError):
        reveal.parse(doc)


def test_sensitivity_moves_the_sticky_hide_threshold():
    # Three captures of one man, target women: two sure "man" answers and one "woman" answer at 0.6.
    p_target = np.array([[0.02, 0.03, 0.6]])
    assert not reveal.shown_votes(p_target, 0.92, target_vote=0.5)[0]
    assert reveal.shown_votes(p_target, 0.92, target_vote=0.7)[0]
    # With two views, two sure votes leave no room for a target vote: the sensitivity cannot matter.
    two = np.array([[0.02, 0.6]])
    assert not reveal.shown_votes(two, 0.92, target_vote=0.5)[0]
    assert not reveal.shown_votes(two, 0.92, target_vote=0.7)[0]
