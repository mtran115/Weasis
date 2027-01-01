"""Isolated, one-shot MiniLM encoder. stdin JSON strings -> little-endian float32 rows."""
import hashlib
import json
from pathlib import Path
import sys

FILES = {
    "model.onnx": "4278337fd0ff3c68bfb6291042cad8ab363e1d9fbc43dcb499fe91c871902474",
    "tokenizer.json": "be50c3628f2bf5bb5e3a7f17b1f74611b2561a3a27eeab05e5aa30f411572037",
}


def encode(root, texts):
    import numpy as np
    import onnxruntime as ort
    from tokenizers import Tokenizer

    for name, sha in FILES.items():
        with (root / name).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != sha:
                raise ValueError("Unexpected model file")
    tokenizer = Tokenizer.from_file(str(root / "tokenizer.json"))
    tokenizer.no_truncation()
    tokenizer.enable_padding()
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    options.log_severity_level = 3
    model = ort.InferenceSession(str(root / "model.onnx"), sess_options=options,
                                 providers=["CPUExecutionProvider"])
    for start in range(0, len(texts), 16):
        batch = tokenizer.encode_batch(texts[start:start + 16])
        if any(len(item.ids) > 256 or 100 in item.ids for item in batch):
            raise ValueError("Too long or unknown tokens")
        mask = np.asarray([item.attention_mask for item in batch], dtype=np.int64)
        inputs = {
            "input_ids": np.asarray([item.ids for item in batch], dtype=np.int64),
            "attention_mask": mask,
            "token_type_ids": np.zeros_like(mask),
        }
        hidden = model.run(["last_hidden_state"], inputs)[0]
        # Padding must not contribute. L2 normalization cancels the mean divisor.
        pooled = (hidden * mask[:, :, None].astype(np.float32)).sum(axis=1)
        pooled /= np.linalg.norm(pooled, axis=1, keepdims=True)
        if pooled.shape != (len(batch), 384) or not np.isfinite(pooled).all():
            raise ValueError("Invalid vectors")
        yield pooled.astype("<f4", copy=False)


if __name__ == "__main__":
    try:
        data = json.loads(sys.stdin.buffer.read(2_000_001))
        if not isinstance(data, list) or not 0 < len(data) <= 2048 or not all(
                isinstance(s, str) and 0 < len(s) <= 512 for s in data):
            raise ValueError("Invalid input")
        for rows in encode(Path(__file__).resolve().parent, data):
            sys.stdout.buffer.write(rows.tobytes())
    except Exception:
        # No input text in tracebacks, logs or error messages.
        sys.exit(1)
