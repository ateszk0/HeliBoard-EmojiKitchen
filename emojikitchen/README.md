# Emoji Kitchen stickers

HeliBoard Kitchen offers Emoji Kitchen mashups in two places:

- after two typed emoji, at the start of the suggestion strip (the typed emoji stay in the text field)
- in the last tab of the emoji keyboard: choose an emoji, then one of its mixes. Tapping the tab again or the
  arrow goes back to the first step.

In the tab

- choosing the first emoji loads the pictures of all its mixes ahead, the visible ones first. This downloads
  about 9 MB for an emoji chosen for the first time.
- 😀 next to the title shows the second emoji as characters instead, to pick a known one quickly
- 🎲 shows a random mix, of the chosen emoji or of any
- holding a mix makes it a favorite. Favorites and recently sent mixes are offered above the first emoji and can
  be sent without internet. Nothing is remembered in incognito mode.

Tapping a mashup inserts a transparent 512x512 WebP of at most 100 kB, as `image/webp.wasticker` if the text field
lists that type, otherwise as `image/webp`. Nothing is loaded if the field does not accept images.

## Two apps

| app | application id | internet |
|---|---|---|
| keyboard (`:app`) | `helium314.keyboard.emojikitchen` | no |
| helper (`:emojikitchen`) | `helium314.keyboard.emojikitchen.helper` | yes |

The keyboard asks the helper's content provider for `content://…/<emoji>/<emoji>`. The helper only builds requests
from emoji contained in its index, downloads from `www.gstatic.com` and returns the sticker.
For the tab, the keyboard queries `content://…/partners` and `content://…/partners/<emoji>`, which only read the
index, and gets small pictures from `content://…/thumbnail/<emoji>/<emoji>`. The helper keeps the downloaded
images, so a sticker of a mix which was shown needs no second download. Both sides check that the other one is
signed with the same key.

The tab needs version 1.2 or later of the helper app.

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

## Automated builds and updates

The workflow _Emoji Kitchen APKs_ tests and builds both apps with the newest list of combinations and publishes them
as a release. It runs on every push, on demand, and weekly if it is on the default branch. To set it up:

1. Add these secrets in _Settings → Secrets and variables → Actions_ of the repository. Keep the key itself private,
   whoever has it can make updates which your phone accepts.

   | secret | value |
   |---|---|
   | `EMOJI_KITCHEN_KEYSTORE_BASE64` | the key file in base64, e.g. from `base64 -w0 heliboard-emojikitchen.jks` |
   | `EMOJI_KITCHEN_STORE_PASSWORD` | `storePassword` of `keystore.properties` |
   | `EMOJI_KITCHEN_KEY_ALIAS` | `keyAlias` |
   | `EMOJI_KITCHEN_KEY_PASSWORD` | `keyPassword` |

2. Enable workflows in the _Actions_ tab (they are off in forks), then run it or push something.
3. In [Obtainium](https://github.com/ImranR98/Obtainium) add the repository twice, once with the APK filter
   `HeliBoard-EmojiKitchen` and once with `EmojiKitchen-helper`.

The workflow does not bring in changes of upstream HeliBoard, those need to be merged.

## New combinations

The list of combinations is part of the helper app. To update it, get `app/metadata.json` of
[emoji-kitchen-backend](https://github.com/xsalazar/emoji-kitchen-backend) and run

```
python3 tools/make-emoji-kitchen-index/make_index.py metadata.json emojikitchen/src/main/assets/combinations.bin
```

Emoji Kitchen artwork belongs to Google. It is downloaded on demand and not part of this repository.
