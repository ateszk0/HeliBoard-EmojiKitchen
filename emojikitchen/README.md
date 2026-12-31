# Emoji Kitchen stickers and GIF search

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

## Look

The windows of the features below are panels at the bottom of the screen, in the colors of the keyboard theme. The
screens of the helper app look the same: in the theme's colors when the keyboard opens a model download, else in
those of the system.

## GIF search

The GIF key of the toolbar opens a search above the keyboard. It shows what is popular on
[KLIPY](https://klipy.com), searches when typing pauses, and a tap sends the GIF as `image/gif` to the text field
the search was opened from. It is only offered if that field accepts GIFs. Updating from a version without GIF
search adds the key to the toolbar, next to the emoji key.

It needs a free API key of KLIPY, entered in the helper app (get one at
[partner.klipy.com](https://partner.klipy.com/api-keys)). A test key allows 100 requests per hour, a production key
can be requested there. The key is not part of this repository or of the APKs.

The words typed into the search, the country of the phone's language setting and a random id are sent to KLIPY,
which also sees the IP address. Nothing else of what is typed leaves the keyboard.

The request format follows [KLIPY's Android demo app](https://github.com/KLIPY-com/klipy-android-demo-app).

## Writing assistant

The AI key of the toolbar rewrites the selected text, or else the whole text of the field: correct mistakes, make it
formal, casual or shorter, translate it to English or Hungarian. Or type your own instruction below those buttons:
it is carried out with the text, or without one in an empty field, where _Insert_ puts the answer. The last six
instructions are one tap away, a long press removes one. Nothing changes until you decide: _Replace_ puts the answer
into the field, the copy button into the clipboard. The language model runs on the phone, the text does not leave it.

- Needs Android 6 or later on a 64 bit ARM processor. The default model takes about 3 GB of memory while it is
  loaded, so phones with 6 GB or more are advisable, 12 GB for the two bigger ones. An answer takes several seconds,
  longer on older phones and with a bigger model.
- The settings button of the window opens the list of models, where one is chosen, downloaded or deleted. The
  helper app downloads each once, it can be interrupted and continued, and writes it into the keyboard's private
  storage, which checks size and SHA-256. Alternatively pick your own GGUF file (ChatML models like Qwen, and
  Gemma).

  | model (Q4_K_M) | size | license | score |
  |---|---|---|---|
  | [Qwen3.5 4B](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF), the default | 2.7 GB | Apache 2.0 | 40 |
  | [Qwen3.5 9B](https://huggingface.co/unsloth/Qwen3.5-9B-GGUF) | 5.7 GB | Apache 2.0 | 41.5 |
  | [Nemotron 3.5 Bolt E4B](https://huggingface.co/bartowski/NVIDIA-Nemotron-3.5-Bolt-E4B-GGUF) | 5.2 GB | OpenMDW 1.1 | 35 |
  | [Qwen3.5 4B uncensored](https://huggingface.co/mradermacher/Qwen3.5-4B-heretic-i1-GGUF) | 2.7 GB | Apache 2.0 | not scored |
  | [Qwen3.5 9B uncensored](https://huggingface.co/llmfan46/Qwen3.5-9B-Ultra-Uncensored-Heretic-GGUF) | 5.5 GB | Apache 2.0 | not scored |

  The score is of 60 points on 30 Hungarian messages (December 2026, on a computer). 9B translated better than 4B,
  but did not correct or rephrase better; Nemotron failed at making a text formal. Gemma 4 E2B and E4B scored lower
  and are not offered.
- The uncensored ones are Qwen3.5 with its refusals removed by [Heretic](https://github.com/p-e-w/heretic): they
  do what is asked without objecting, and so can also write offensive or false things. In a few Hungarian messages
  they did about as well as the originals.
- It makes mistakes, in particular when translating into Hungarian. Check the result before sending it. There is a
  warning if a number or a day of the week differs from the original, which does not find other changes.
- It runs in a separate process (`:ai`), which is freed two minutes after the window was closed, so the keyboard
  itself stays small. The engine is [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT), built from the pinned
  release named in `llm/src/main/cpp/CMakeLists.txt`.

## Accent key

Puts the missing accents on Hungarian text: `udv, a hetfoi megbeszeles` becomes `üdv, a hétfői megbeszélés`. It works
on the selected text, or else on the text around the cursor, and pressing it again takes the accents away. Only a, e,
i, o and u without accent are changed; addresses, tags, short words in capitals and `ok` at the end of a sentence stay. A small network in the
keyboard does it, trained on Wikipedia, web texts and subtitles, see `tools/accent-model`. It is right for most words,
check the result before sending.

## Offline dictation

The dictation key opens a panel which records until a pause, or until _Done_, and writes down what was said, in Hungarian. The
recording stays on the phone, and nothing is inserted into password fields.

- The model is [whisper base fine-tuned for Hungarian](https://huggingface.co/sarpba/whisper-base-hungarian-soup)
  (MIT, 82 MB), run by [whisper.cpp](https://github.com/ggml-org/whisper.cpp). The helper app downloads it once.
- It needs the permission to record audio, asked for at the first use, and Android 6 on a 64 bit ARM processor.
- Clear speech is mostly right, names and numbers less so. Its author measured 17 % word errors on Common Voice.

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

For the GIF search, the keyboard calls the provider with `gifs`, the words and a page number, and gets the pictures
from `content://…/gif?url=…`. The helper only contacts `klipy.com` servers, and the API key stays in it.

For the models of the writing assistant and of dictation, the helper contacts `huggingface.co` and the file servers it redirects to.

The tab needs version 1.2 or later of the helper app, the GIF search version 1.3 or later, the model download
version 1.4 or later (1.5 for dictation, 1.6 for the bigger models of the writing assistant, 1.8 for the
uncensored ones).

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

Building the keyboard needs CMake (installed by the Android Gradle plugin) and downloads the llama.cpp and
whisper.cpp sources. Set `LLAMA_CPP_DIR` and `WHISPER_CPP_DIR` to use unpacked copies instead.

## Automated builds and updates

The workflow _Emoji Kitchen APKs_ tests and builds both apps with the newest list of combinations and publishes them
as a release. It runs on every push, on demand, and weekly if it is on the default branch. The weekly run builds
nothing while that branch lacks code of the last release, so a release never goes back to older code. To set it up:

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

Emoji Kitchen artwork belongs to Google, GIFs belong to their authors. It is downloaded on demand and not part of this repository.
