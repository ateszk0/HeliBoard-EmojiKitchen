# SPDX-License-Identifier: GPL-3.0-only
# writes the trained network in the format of AccentNet.kt
# usage: export.py model.pt accents_hu.bin
import struct, sys
import numpy as np
import torch
from common import *

model = Model()
model.load_state_dict(torch.load(sys.argv[1]))
model.eval()

def tensors():
    yield model.chars.weight
    yield model.case.weight
    yield model.hint.weight
    for block in model.blocks:
        yield block.depth.weight[:, 0]
        yield block.depth.bias
        yield block.norm.weight
        yield block.norm.bias
        yield block.up.weight
        yield block.up.bias
        yield block.down.weight.T
        yield block.down.bias
    yield model.norm.weight
    yield model.norm.bias
    yield model.out.weight
    yield model.out.bias

with open(sys.argv[2], "wb") as f:
    f.write(struct.pack("<6i", 0x31434341, CHANNELS, KERNEL, EXPANSION, VOCAB, len(DILATIONS)))
    f.write(struct.pack(f"<{len(DILATIONS)}i", *DILATIONS))
    with torch.no_grad():
        for tensor in tensors():
            f.write(tensor.contiguous().numpy().astype("<f2").tobytes())
