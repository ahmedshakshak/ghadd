"""Loads CLIP-style candidates behind one small interface. Needs the `export` extra."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass

import numpy as np
import torch

from export.config import Candidate


@dataclass
class Backbone:
    image: torch.nn.Module  # normalized NCHW float32 -> embedding (not normalized)
    input_size: int
    mean: tuple[float, float, float]
    std: tuple[float, float, float]
    logit_scale: float
    encode_text: Callable[[list[str]], np.ndarray]

    def parameters(self) -> int:
        return sum(p.numel() for p in self.image.parameters())


class _ClipVision(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.vision = model.vision_model
        self.projection = model.visual_projection

    def forward(self, pixels: torch.Tensor) -> torch.Tensor:
        return self.projection(self.vision(pixel_values=pixels).pooler_output)


class _OpenClipVision(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.visual = model.visual

    def forward(self, pixels: torch.Tensor) -> torch.Tensor:
        return self.visual(pixels)


def _transformers(candidate: Candidate) -> Backbone:
    from transformers import AutoTokenizer, CLIPImageProcessor, CLIPModel

    model = CLIPModel.from_pretrained(candidate.model, attn_implementation="eager").eval()
    processor = CLIPImageProcessor.from_pretrained(candidate.model)
    tokenizer = AutoTokenizer.from_pretrained(candidate.model)
    size = processor.crop_size["height"] if isinstance(processor.crop_size, dict) else int(processor.crop_size)

    @torch.no_grad()
    def encode_text(texts: list[str]) -> np.ndarray:
        tokens = tokenizer(texts, padding=True, return_tensors="pt")
        pooled = model.text_model(input_ids=tokens["input_ids"], attention_mask=tokens["attention_mask"]).pooler_output
        return model.text_projection(pooled).numpy()

    return Backbone(
        image=_ClipVision(model).eval(),
        input_size=int(size),
        mean=tuple(processor.image_mean),
        std=tuple(processor.image_std),
        logit_scale=float(model.logit_scale.exp()),
        encode_text=encode_text,
    )


def _open_clip(candidate: Candidate) -> Backbone:
    import open_clip

    model, _, _ = open_clip.create_model_and_transforms(candidate.model, pretrained=candidate.pretrained)
    tokenizer = open_clip.get_tokenizer(candidate.model)
    model = model.eval()
    visual = model.visual
    size = visual.image_size if isinstance(visual.image_size, int) else visual.image_size[0]
    cfg = getattr(visual, "preprocess_cfg", {}) or {}
    mean = tuple(cfg.get("mean", getattr(visual, "image_mean", None) or open_clip.OPENAI_DATASET_MEAN))
    std = tuple(cfg.get("std", getattr(visual, "image_std", None) or open_clip.OPENAI_DATASET_STD))

    @torch.no_grad()
    def encode_text(texts: list[str]) -> np.ndarray:
        return model.encode_text(tokenizer(texts)).numpy()

    return Backbone(
        image=_OpenClipVision(model).eval(),
        input_size=int(size),
        mean=mean,
        std=std,
        logit_scale=float(model.logit_scale.exp()),
        encode_text=encode_text,
    )


def load(candidate: Candidate) -> Backbone:
    if candidate.loader == "transformers":
        return _transformers(candidate)
    if candidate.loader == "open_clip":
        return _open_clip(candidate)
    raise ValueError(f"unknown loader {candidate.loader!r}")
