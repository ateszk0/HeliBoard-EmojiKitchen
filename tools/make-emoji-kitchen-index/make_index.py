#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Builds the compact combination index of the Emoji Kitchen sticker helper app.

Input: app/metadata.json of https://github.com/xsalazar/emoji-kitchen-backend
Output: emojikitchen/src/main/assets/combinations.bin

Format (big endian):
  4 bytes  magic "EKI1"
  u16      number of emoji, then per emoji: u8 length + ASCII codepoints ("2764-fe0f")
  u16      number of dates, then per date: u32 (20201001)
  u32      number of combinations, then per combination:
           u16 left emoji index, u16 right emoji index, u8 date index
           (sorted by left, then right)

Usage: python3 -I make_index.py path/to/metadata.json path/to/combinations.bin
"""
import json
import struct
import sys


def url_part(codepoints):
    return "-".join("u" + part for part in codepoints.split("-"))


def main(source, target):
    with open(source, encoding="utf-8") as f:
        data = json.load(f)["data"]

    combinations = {}
    for entry in data.values():
        for variants in entry["combinations"].values():
            for variant in variants:
                if not variant["isLatest"]:
                    continue
                left = variant["leftEmojiCodepoint"]
                right = variant["rightEmojiCodepoint"]
                date = variant["date"]
                # the app rebuilds the URL from these three values, so they have to be sufficient
                expected = ("https://www.gstatic.com/android/keyboard/emojikitchen/"
                            f"{date}/{url_part(left)}/{url_part(left)}_{url_part(right)}.png")
                if variant["gStaticUrl"] != expected:
                    sys.exit(f"unexpected URL format: {variant['gStaticUrl']}")
                combinations[(left, right)] = int(date)

    emoji = sorted({e for pair in combinations for e in pair})
    dates = sorted(set(combinations.values()))
    emoji_index = {e: i for i, e in enumerate(emoji)}
    date_index = {d: i for i, d in enumerate(dates)}

    with open(target, "wb") as out:
        out.write(b"EKI1")
        out.write(struct.pack(">H", len(emoji)))
        for e in emoji:
            encoded = e.encode("ascii")
            out.write(struct.pack(">B", len(encoded)) + encoded)
        out.write(struct.pack(">H", len(dates)))
        for d in dates:
            out.write(struct.pack(">I", d))
        out.write(struct.pack(">I", len(combinations)))
        for (left, right), date in sorted(combinations.items(),
                                          key=lambda c: (emoji_index[c[0][0]], emoji_index[c[0][1]])):
            out.write(struct.pack(">HHB", emoji_index[left], emoji_index[right], date_index[date]))

    print(f"{len(emoji)} emoji, {len(dates)} dates, {len(combinations)} combinations")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
