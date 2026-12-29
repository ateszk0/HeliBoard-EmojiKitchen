# Emoji Kitchen stickers

After two emoji, HeliBoard Kitchen shows their Emoji Kitchen mashup at the start of the suggestion strip.
Tapping it inserts a transparent 512x512 WebP of at most 100 kB, as `image/webp.wasticker` if the text field
lists that type, otherwise as `image/webp`. The typed emoji stay in the text field.

## Two apps

| app | application id | internet |
|---|---|---|
| keyboard (`:app`) | `helium314.keyboard.emojikitchen` | no |
| helper (`:emojikitchen`) | `helium314.keyboard.emojikitchen.helper` | yes |

The keyboard asks the helper's content provider for `content://…/<emoji>/<emoji>`. The helper only builds requests
from emoji contained in its index, downloads from `www.gstatic.com` and returns the sticker.
Both sides check that the other one is signed with the same key.

The keyboard's application id differs from upstream HeliBoard, so both can be installed. Use
_Settings → Advanced → Backup and restore_ to move settings over.

## Building

Create `keystore.properties` in the repository root (ignored by git):

```
storeFile=/path/to/key.jks
storePassword=…
keyAlias=…
keyPassword=…
```

```
./gradlew :app:assembleRelease :emojikitchen:assembleRelease
```

Both APKs must be signed with the same key, and updates need the same key as the installed version.

## New combinations

The list of combinations is part of the helper app. To update it, get `app/metadata.json` of
[emoji-kitchen-backend](https://github.com/xsalazar/emoji-kitchen-backend) and run

```
python3 tools/make-emoji-kitchen-index/make_index.py metadata.json emojikitchen/src/main/assets/combinations.bin
```

Emoji Kitchen artwork belongs to Google. It is downloaded on demand and not part of this repository.
