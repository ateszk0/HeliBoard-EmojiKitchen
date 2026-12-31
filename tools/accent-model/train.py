# SPDX-License-Identifier: GPL-3.0-only
import sys, time, math
import numpy as np
import torch
from common import *

data, out, minutes = sys.argv[1], sys.argv[2], float(sys.argv[3])
torch.set_num_threads(4)
torch.manual_seed(1)
rng = np.random.default_rng(1)
SOURCES = {"web": 0.4, "subtitles": 0.35, "wiki": 0.25}
train = {n: np.load(f"{data}/{n}.train.npy", mmap_mode="r") for n in SOURCES}
test = {n: np.load(f"{data}/{n}.test.npy") for n in SOURCES}
names, weights = list(SOURCES), np.array(list(SOURCES.values()))
BATCH, LENGTH = 64, 192

def split(codes):
    codes = torch.from_numpy(codes.astype(np.int64))
    return codes & 63, (codes >> 6) & 1, codes >> 7

def batch():
    rows = []
    for source in rng.choice(len(names), BATCH, p=weights):
        a = train[names[source]]
        start = rng.integers(0, len(a) - LENGTH)
        row = np.array(a[start:start + LENGTH])
        if rng.random() < 0.15:   # short messages: keep only a piece, the rest is padding
            keep = rng.integers(5, 80)
            row[keep:] = 0
        if rng.random() < 0.15:   # typed all in lower case
            row &= ~np.uint16(64)
        rows.append(row)
    ids, case, target = split(np.stack(rows))
    # sometimes some accents are already typed
    reveal = (torch.rand(BATCH, 1) < 0.2).float() * torch.rand(BATCH, 1)
    hint = torch.where(torch.rand(BATCH, LENGTH) < reveal, target, 0)
    return ids, case, hint, target

@torch.no_grad()
def evaluate(model, chunk=4096, limit=400_000):
    model.eval()
    results = {}
    for name, codes in test.items():
        codes = codes[:limit]
        ids, case, target = split(codes)
        prediction = torch.zeros_like(target)
        for s in range(0, len(ids), chunk):
            i, c = ids[s:s + chunk][None], case[s:s + chunk][None]
            logits = model(i, c, torch.zeros_like(i))[0]
            prediction[s:s + chunk] = logits.masked_fill(~ALLOWED[i[0]], -1e9).argmax(-1)
        # words are runs of letters
        letter = (ids >= 6) & (ids < 32) | (ids == OTHER_LETTER)
        start = letter & ~torch.cat([torch.tensor([False]), letter[:-1]])
        word = torch.cumsum(start.long(), 0)[letter]
        words = int(word.max()) + 1
        wrong = torch.zeros(words, dtype=torch.long).index_add_(0, word, (prediction != target)[letter].long())
        accented = torch.zeros(words, dtype=torch.long).index_add_(0, word, IS_VOWEL[ids][letter].long())
        has = accented > 0
        baseline = torch.zeros(words, dtype=torch.long).index_add_(0, word, (target != 0)[letter].long())
        results[name] = (float((wrong[1:] == 0).float().mean()), float((baseline[1:] == 0).float().mean()))
    model.train()
    return results

model = Model()
print("parameters", sum(p.numel() for p in model.parameters()), flush=True)
optimizer = torch.optim.AdamW(model.parameters(), lr=1e-2, weight_decay=0.01, betas=(0.9, 0.98))
start, step, losses = time.time(), 0, []
while True:
    progress = (time.time() - start) / (minutes * 60)
    if progress >= 1:
        break
    lr = 8e-3 * min(1, (step + 1) / 300) * (0.5 * (1 + math.cos(math.pi * progress)) * 0.98 + 0.02)
    for group in optimizer.param_groups:
        group["lr"] = lr
    ids, case, hint, target = batch()
    logits = model(ids, case, hint).masked_fill(~ALLOWED[ids], -1e9)
    mask = IS_VOWEL[ids] & (hint == 0)
    loss = torch.nn.functional.cross_entropy(logits[mask], target[mask])
    optimizer.zero_grad(set_to_none=True)
    loss.backward()
    torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
    optimizer.step()
    losses.append(loss.item())
    step += 1
    if step % 500 == 0:
        print(f"step {step} {progress:.0%} loss {np.mean(losses[-500:]):.4f} lr {lr:.5f}", flush=True)
    if step % 3000 == 0:
        torch.save(model.state_dict(), out)
        print("word accuracy (model, no change):", evaluate(model, limit=200_000), flush=True)
torch.save(model.state_dict(), out)
print("steps", step, "final word accuracy (model, no change):", evaluate(model, limit=2_000_000), flush=True)
