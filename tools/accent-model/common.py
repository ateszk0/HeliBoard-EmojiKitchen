# SPDX-License-Identifier: GPL-3.0-only
# character encoding and model of the accent restorer; the Kotlin code must do the same
import unicodedata
import numpy as np
import torch
from torch import nn

PAD, OTHER_LETTER, OTHER, SPACE, DIGIT, NEWLINE = range(6)
LETTERS = "abcdefghijklmnopqrstuvwxyz"   # ids 6..31
PUNCT = ".,!?:;-\"'()/@#"                # ids 32..45
VOCAB = 48
ALIASES = {"…": ".", "–": "-", "—": "-", "„": "\"", "“": "\"", "”": "\"", "’": "'", "‘": "'", "«": "\"", "»": "\""}
ACCENTS = {"á": ("a", 1), "é": ("e", 1), "í": ("i", 1), "ó": ("o", 1), "ö": ("o", 2), "ő": ("o", 3),
           "ú": ("u", 1), "ü": ("u", 2), "ű": ("u", 3)}
MOJIBAKE = str.maketrans({"õ": "ő", "Õ": "Ő", "û": "ű", "Û": "Ű"})   # wrong code page in old subtitle files
VOWELS = "aeiou"

def encode_char(c):
    """(id, uppercase, accent class)"""
    upper = c.isupper()
    low = c.lower()
    if len(low) != 1:
        return OTHER, False, 0
    low = ALIASES.get(low, low)
    accent = 0
    if low in ACCENTS:
        low, accent = ACCENTS[low]
    if "a" <= low <= "z":
        return 6 + ord(low) - ord("a"), upper, accent
    if low == "\n":
        return NEWLINE, False, 0
    if low.isspace():
        return SPACE, False, 0
    if low.isdigit():
        return DIGIT, False, 0
    if low in PUNCT:
        return 32 + PUNCT.index(low), False, 0
    return (OTHER_LETTER if low.isalpha() else OTHER), upper, 0

class _Table(dict):
    def __missing__(self, key):
        i, u, a = encode_char(chr(key))
        value = chr(1 + (i | (int(u) << 6) | (a << 7)))   # +1: chr(0) is fine but keep it clear of removal
        self[key] = value
        return value

_table = _Table()

def encode(text):
    codes = np.frombuffer(text.translate(_table).encode("utf-32-le", "surrogatepass"), dtype=np.uint32) - 1
    return codes.astype(np.uint16)

CHANNELS = 96
DILATIONS = [1, 2, 4, 8, 1, 2, 4, 8, 1, 1]
KERNEL = 7
EXPANSION = 2

class Block(nn.Module):
    def __init__(self, c, dilation):
        super().__init__()
        self.depth = nn.Conv1d(c, c, KERNEL, padding=dilation * (KERNEL // 2), dilation=dilation, groups=c)
        self.norm = nn.LayerNorm(c)
        self.up = nn.Linear(c, c * EXPANSION)
        self.down = nn.Linear(c * EXPANSION, c)

    def forward(self, x):  # batch, length, channels
        y = self.depth(x.transpose(1, 2)).transpose(1, 2)
        return x + self.down(torch.relu(self.up(self.norm(y))))

class Model(nn.Module):
    def __init__(self):
        super().__init__()
        self.chars = nn.Embedding(VOCAB, CHANNELS)
        self.case = nn.Embedding(2, CHANNELS)
        self.hint = nn.Embedding(4, CHANNELS)
        self.blocks = nn.ModuleList(Block(CHANNELS, d) for d in DILATIONS)
        self.norm = nn.LayerNorm(CHANNELS)
        self.out = nn.Linear(CHANNELS, 4)

    def forward(self, ids, case, hint):
        x = self.chars(ids) + self.case(case) + self.hint(hint)
        for block in self.blocks:
            x = block(x)
        return self.out(self.norm(x))

# which accent classes a letter can have
ALLOWED = torch.zeros(VOCAB, 4, dtype=torch.bool)
ALLOWED[:, 0] = True
for letter, classes in {"a": (1,), "e": (1,), "i": (1,), "o": (1, 2, 3), "u": (1, 2, 3)}.items():
    for c in classes:
        ALLOWED[6 + LETTERS.index(letter), c] = True
IS_VOWEL = ALLOWED[:, 1].clone()
