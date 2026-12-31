# SPDX-License-Identifier: GPL-3.0-only
import sys, unicodedata, re
import numpy as np
import pyarrow.parquet as pq
from common import *

data = sys.argv[1]
accented = re.compile("[áéíóöőúüűÁÉÍÓÖŐÚÜŰ]")
vowels = re.compile("[aeiouáéíóöőúüűAEIOUÁÉÍÓÖŐÚÜŰ]")

def clean(paragraphs):
    kept, dropped = [], 0
    for p in paragraphs:
        p = unicodedata.normalize("NFC", p).translate(MOJIBAKE).strip()
        if not p:
            continue
        v = len(vowels.findall(p))
        if v >= 30 and len(accented.findall(p)) < 0.15 * v:   # written without accents, or not Hungarian
            dropped += 1
            continue
        kept.append(p)
    return kept, dropped

def save(name, paragraphs):
    kept, dropped = clean(paragraphs)
    text = "\n".join(kept)
    codes = encode(text)
    cut = int(len(codes) * 0.99)
    np.save(f"{data}/{name}.train.npy", codes[:cut])
    np.save(f"{data}/{name}.test.npy", codes[cut:])
    print(name, len(codes) // 1_000_000, "M chars, dropped paragraphs", dropped, flush=True)

def wiki():
    for name in ("wiki1", "wiki3"):
        for text in pq.read_table(f"{data}/{name}.parquet", columns=["text"]).column("text").to_pylist():
            yield from text.split("\n")

def web():
    with open(f"{data}/fineweb.txt") as f:
        yield from f

def subtitles():
    for pair in pq.read_table(f"{data}/opus.parquet", columns=["translation"]).column("translation").to_pylist():
        yield pair["hu"]

save("wiki", wiki())
save("web", web())
save("subtitles", subtitles())
