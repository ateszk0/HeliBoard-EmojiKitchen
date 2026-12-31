# The model of the accent key

`app/src/main/assets/accents_hu.bin` is a small convolutional network which decides for every a, e, i, o and u of a
Hungarian text which accent it has (about 390,000 weights, stored as half precision numbers). It runs in the keyboard
with the code in `latin/accents`, without any library.

To train it again, with Python, `torch`, `numpy` and `pyarrow`, and the data in an empty directory:

| file | source | licence |
|---|---|---|
| `wiki1.parquet`, `wiki3.parquet` | `20231101.hu/train-00001-of-00004` and `00003` of [wikimedia/wikipedia](https://huggingface.co/datasets/wikimedia/wikipedia) | CC BY-SA 4.0 |
| `fineweb.txt` | `python3 fineweb.py data/fineweb.txt`, parts of the Hungarian [FineWeb-2](https://huggingface.co/datasets/HuggingFaceFW/fineweb-2) | ODC-By 1.0 |
| `opus.parquet` | `en-hu/train` of [opus-100](https://huggingface.co/datasets/Helsinki-NLP/opus-100) (subtitles and other texts collected by OPUS) | see OPUS |

```
python3 prepare.py data
python3 train.py data model.pt 95     # minutes on 4 cores
python3 try.py model.pt "udv, a hetfoi megbeszeles elmarad"
python3 export.py model.pt ../../app/src/main/assets/accents_hu.bin
```

`common.py` and `latin/accents/Accents.kt` number the characters the same way, `AccentNet.kt` computes the network of
`common.py`. `AccentNetTest` compares both with results of the Python code, update those after training.
