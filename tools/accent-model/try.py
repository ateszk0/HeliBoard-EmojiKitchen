# SPDX-License-Identifier: GPL-3.0-only
# restores accents on sentences: try.py model.pt [sentence ...]
import sys
import torch
from common import *

FORMS = {"a": "aá", "e": "eé", "i": "ií", "o": "oóöő", "u": "uúüű"}
model = Model()
model.load_state_dict(torch.load(sys.argv[1]))
model.eval()

@torch.no_grad()
def restore(text):
    # like the keyboard: a newline on each side, as the model was not trained on the edges of a text
    codes = torch.from_numpy(encode("\n" + text + "\n").astype("int64"))
    ids, case, hint = codes & 63, (codes >> 6) & 1, codes >> 7
    best = model(ids[None], case[None], hint[None])[0].masked_fill(~ALLOWED[ids], -1e9).argmax(-1).tolist()
    out = []
    for c, k in zip(text, best[1:-1]):
        forms = FORMS.get(c.lower())
        if forms is None: out.append(c)
        else: out.append(forms[k].upper() if c.isupper() else forms[k])
    return "".join(out)

SENTENCES = [
    "udv, a hetfoi megbeszeles elmarad mert a fonok beteg lett",
    "Szia! Mikor erkezel? Mar nagyon varlak, siess kerlek.",
    "nem tudom meg hogy megyek e holnap, majd kiderul",
    "Koszonom szepen a segitseget, igazan kedves toled!",
    "el kell mennem a boltba tejert es kenyerert, kersz valamit?",
    "A gyerekek mar alszanak, en meg dolgozom egy kicsit.",
    "Ot perc mulva ott leszek a kapu elott.",
    "Kivanok nektek boldog uj evet es sok sikert!",
    "Megbeszeltuk a fonokkel, hogy pentekig elkuldom a jelentest.",
    "hogy vagy? regen lattalak, mi ujsag veletek",
    "Sajnos keson ertem haza, mert dugo volt az autopalyan.",
    "Az iPhone 15 es a Samsung Galaxy kozul melyik a jobb?",
    "The meeting is at five, see you there.",
]
for sentence in sys.argv[2:] or SENTENCES:
    print(restore(sentence))
