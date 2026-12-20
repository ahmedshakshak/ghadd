"""TinyCLIP's image encoder, rebuilt from its Hugging Face weights for the speed variants (benchmark, not shipped).

The rebuilt graph gives the same embedding as `backbones._ClipVision`, with these changes:

- The position table is a constant, resampled for other input sizes. No embedding lookup, no broadcast.
- Attention is written out with 4-D tensors only.
- `plain=True` also writes out LayerNorm and uses the tanh form of GELU. Every op is then a basic one that GPU
  delegates take. LayerNorm scales before squaring, so float16 math does not overflow.

Needs the `export` extra.
"""

from __future__ import annotations

import copy
import math

import numpy as np
import torch
import torch.nn.functional as F

GELU_TANH = math.sqrt(2.0 / math.pi)


class PlainLayerNorm(torch.nn.Module):
    """LayerNorm from mean, sum, rsqrt and multiply. Scaling by 1/sqrt(width) first keeps squares small."""

    def __init__(self, norm: torch.nn.LayerNorm):
        super().__init__()
        self.weight, self.bias, self.eps = norm.weight, norm.bias, float(norm.eps)
        self.scale = 1.0 / math.sqrt(norm.weight.shape[-1])

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        centered = x - x.mean(dim=-1, keepdim=True)
        scaled = centered * self.scale
        variance = (scaled * scaled).sum(dim=-1, keepdim=True)
        return centered * torch.rsqrt(variance + self.eps) * self.weight + self.bias


def plain_activation(name: str):
    """The model's activation from LOGISTIC and MUL only. Exact GELU becomes its tanh form (error below 1e-3)."""
    if name == "quick_gelu":
        return lambda x: x * torch.sigmoid(1.702 * x)
    if name in ("gelu", "gelu_new", "gelu_pytorch_tanh", "gelu_fast"):
        # 0.5 x (1 + tanh(z)) == x sigmoid(2 z), z = sqrt(2 / pi) (x + 0.044715 x^3).
        return lambda x: x * torch.sigmoid((2.0 * GELU_TANH) * x * (1.0 + 0.044715 * (x * x)))
    raise ValueError(f"no plain form for activation {name!r}")


class Block(torch.nn.Module):
    def __init__(self, layer: torch.nn.Module, heads: int, activation, plain: bool):
        super().__init__()
        norm = PlainLayerNorm if plain else (lambda n: n)
        self.norm1, self.norm2 = norm(layer.layer_norm1), norm(layer.layer_norm2)
        attention = layer.self_attn
        self.q, self.k, self.v, self.out = attention.q_proj, attention.k_proj, attention.v_proj, attention.out_proj
        self.fc1, self.fc2 = layer.mlp.fc1, layer.mlp.fc2
        self.heads = heads
        self.dim = self.q.out_features // heads
        self.scale = self.dim**-0.5
        self.activation = activation

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        b, t, c = x.shape
        h = self.norm1(x)
        q = (self.q(h) * self.scale).reshape(b, t, self.heads, self.dim).transpose(1, 2)
        k = self.k(h).reshape(b, t, self.heads, self.dim).permute(0, 2, 3, 1)
        v = self.v(h).reshape(b, t, self.heads, self.dim).transpose(1, 2)
        attended = torch.softmax(q @ k, dim=-1) @ v
        x = x + self.out(attended.transpose(1, 2).reshape(b, t, c))
        return x + self.fc2(self.activation(self.fc1(self.norm2(x))))


def resample_positions(table: torch.Tensor, grid: int) -> torch.Tensor:
    """Patch position embeddings [g*g, C] resampled to [grid*grid, C], bicubic, as timm does for ViTs."""
    count, width = table.shape
    side = math.isqrt(count)
    if side * side != count:
        raise ValueError(f"{count} positions are not a square grid")
    if side == grid:
        return table
    image = table.reshape(1, side, side, width).permute(0, 3, 1, 2)
    resized = F.interpolate(image, size=(grid, grid), mode="bicubic", align_corners=False, antialias=grid < side)
    return resized.permute(0, 2, 3, 1).reshape(grid * grid, width)


class Encoder(torch.nn.Module):
    """Normalized NCHW pixels -> projected embedding (not L2-normalized; readers normalize, model-format.md)."""

    def __init__(self, image: torch.nn.Module, input_size: int, plain: bool):
        super().__init__()
        vision, projection = image.vision, image.projection
        embeddings = vision.embeddings
        self.patch = embeddings.patch_embedding
        patch = self.patch.kernel_size[0]
        if input_size % patch:
            raise ValueError(f"input {input_size} is not a multiple of the {patch} px patch")
        grid = input_size // patch
        table = embeddings.position_embedding.weight.detach()
        self.width = int(table.shape[1])
        self.tokens = grid * grid
        self.register_buffer("cls", (embeddings.class_embedding.detach() + table[0]).reshape(1, 1, self.width))
        positions = resample_positions(table[1:], grid).reshape(1, self.tokens, self.width)
        self.register_buffer("positions", positions.clone().contiguous())
        config = vision.config
        self.activation_name = config.hidden_act
        norm = PlainLayerNorm if plain else (lambda n: n)
        self.pre, self.post = norm(vision.pre_layrnorm), norm(vision.post_layernorm)
        heads = int(config.num_attention_heads)
        self.layers = torch.nn.ModuleList(
            Block(layer, heads, plain_activation(config.hidden_act) if plain else _native_activation(layer), plain)
            for layer in vision.encoder.layers
        )
        self.projection = projection
        self.input_size = input_size
        self.plain = plain

    def embed(self, pixels: torch.Tensor) -> torch.Tensor:
        """Patch and position embeddings, with the class token first: [B, 1 + tokens, C]."""
        b = pixels.shape[0]
        x = self.patch(pixels).reshape(b, self.width, self.tokens).transpose(1, 2) + self.positions
        cls = self.cls if b == 1 else self.cls.expand(b, -1, -1)
        return torch.cat([cls, x], dim=1)

    def encode(self, x: torch.Tensor) -> torch.Tensor:
        x = self.pre(x)
        for layer in self.layers:
            x = layer(x)
        first = x[:, :1, :].reshape(x.shape[0], self.width)
        return self.projection(self.post(first))

    def forward(self, pixels: torch.Tensor) -> torch.Tensor:
        return self.encode(self.embed(pixels))


def _native_activation(layer: torch.nn.Module):
    activation = getattr(layer.mlp, "activation_fn", None)
    if activation is None:
        raise ValueError("CLIP MLP has no activation_fn")
    return activation


def build(image: torch.nn.Module, input_size: int, plain: bool) -> Encoder:
    """The encoder of a `backbones._ClipVision` (Hugging Face CLIPModel) at `input_size`."""
    if not hasattr(image, "vision"):
        raise ValueError("speed variants need a Hugging Face CLIP vision model")
    return Encoder(image, input_size, plain).eval()


@torch.no_grad()
def half_outputs(module: Encoder, batches: list[np.ndarray]) -> tuple[np.ndarray, np.ndarray]:
    """Embeddings in float32 and with the transformer in float16 math, as a GPU runs it by default.

    The patch embedding stays float32: a strided conv in float16 is not available on every CPU.
    """
    half = copy.deepcopy(module).half()
    full, reduced = [], []
    for batch in batches:
        pixels = torch.from_numpy(batch)
        tokens = module.embed(pixels)
        full.append(module.encode(tokens).numpy())
        reduced.append(half.encode(tokens.half()).float().numpy())
    return np.concatenate(full), np.concatenate(reduced)
