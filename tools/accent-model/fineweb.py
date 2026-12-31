# SPDX-License-Identifier: GPL-3.0-only
# reads a few row groups of the large FineWeb-2 files with HTTP range requests
# usage: fineweb.py data/fineweb.txt
import io, sys, urllib.request
import pyarrow.parquet as pq

class HttpFile(io.RawIOBase):
    def __init__(self, url):
        self.url, self.pos = url, 0
        with urllib.request.urlopen(urllib.request.Request(url, headers={"Range": "bytes=0-0"})) as r:
            self.size = int(r.headers["Content-Range"].split("/")[1])
    def seekable(self): return True
    def readable(self): return True
    def tell(self): return self.pos
    def seek(self, offset, whence=0):
        self.pos = offset if whence == 0 else self.pos + offset if whence == 1 else self.size + offset
        return self.pos
    def read(self, n=-1):
        if n < 0: n = self.size - self.pos
        if n == 0: return b""
        end = min(self.size, self.pos + n) - 1
        with urllib.request.urlopen(urllib.request.Request(self.url, headers={"Range": f"bytes={self.pos}-{end}"})) as r:
            data = r.read()
        self.pos += len(data)
        return data

base = "https://huggingface.co/datasets/HuggingFaceFW/fineweb-2/resolve/main/data/hun_Latn/train/"
out = sys.argv[1]
texts = []
for name, groups in (("000_00000.parquet", 12), ("000_00001.parquet", 12), ("000_00002.parquet", 12)):
    try:
        parquet = pq.ParquetFile(pq.core.pa.PythonFile(HttpFile(base + name), mode="r"))
    except Exception as e:
        print(name, "failed", e); continue
    total = parquet.metadata.num_row_groups
    print(name, total, "row groups", parquet.metadata.num_rows, "rows")
    for g in range(min(groups, total)):
        column = parquet.read_row_group(g * (total // groups), columns=["text"]).column("text")
        texts.extend(column.to_pylist())
        print(name, g, len(texts), sum(map(len, texts)) // 1_000_000, "M chars", flush=True)
        if sum(map(len, texts)) > 250_000_000: break
with open(out, "w") as f:
    for t in texts:
        f.write(t.replace("\r", "") + "\n")
