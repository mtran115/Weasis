"""Reproducible synthetic batch, including worker startup and model verification."""
import json
import os
from pathlib import Path
import resource
import statistics
import subprocess
import sys
import time

root = Path(os.environ.get("WEASIS_ASTRA_SEMANTIC_ROOT", Path.home() / ".weasis/ai/astra-semantic"))
texts = [
    "mild degenerative changes involving the acromioclavicular joint.",
    "mild hypertrophic degenerative changes of the acromioclavicular joint.",
    "small joint effusion.",
    "there is a small effusion in the joint.",
    "a 4 mm cyst in the left recess.",
    "left-sided recess cyst measuring 4 mm.",
    "mild edema in the distal clavicle.",
    "mild distal clavicular edema.",
    "moderate subacromial bursitis.",
    "moderate bursitis of the subacromial bursa.",
]
samples = []
for _ in range(9):
    start = time.perf_counter()
    response = subprocess.run(
        [root / "venv/bin/python", "-I", "-B", root / "worker.py"],
        input=json.dumps(texts).encode(), stdout=subprocess.PIPE, check=True, timeout=6,
        env={"PATH": "/usr/bin:/bin", "TOKENIZERS_PARALLELISM": "false",
             "HF_HUB_OFFLINE": "1", "OPENBLAS_NUM_THREADS": "1"},
    )
    samples.append(round((time.perf_counter() - start) * 1000))
    assert len(response.stdout) == 384 * 4 * len(texts)
peak = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss
print(f"{len(texts)} synthetic texts, {len(samples)} worker launches")
print(f"Median {statistics.median(samples)} ms, range {min(samples)}–{max(samples)} ms")
print(f"Peak worker RSS {peak / (2**20 if sys.platform == 'darwin' else 1024):.1f} MiB")
