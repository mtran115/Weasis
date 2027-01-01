#!/usr/bin/env bash
set -euo pipefail
umask 077
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/astra-semantic"
root="${WEASIS_ASTRA_SEMANTIC_ROOT:-$HOME/.weasis/ai/astra-semantic}"
revision=1110a243fdf4706b3f48f1d95db1a4f5529b4d41
url="https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/$revision"
mkdir -p "$root"
if [[ ! -x "$root/venv/bin/python" ]]; then
  "${WEASIS_ASTRA_PYTHON:-/opt/homebrew/bin/python3.13}" -m venv "$root/venv"
fi
python="$root/venv/bin/python"
"$python" -I -m pip install --disable-pip-version-check --only-binary=:all: -r "$src/requirements-macos.lock.txt"
stage="$(mktemp -d "$root/setup.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
cp "$src/worker.py" "$stage/worker.py"
for name in tokenizer.json model.onnx; do
  path="$name"
  if [[ "$name" = model.onnx ]]; then path=onnx/model_qint8_arm64.onnx; fi
  if [[ -f "$root/$name" && "${1:-}" != "--refresh" ]]; then
    cp "$root/$name" "$stage/$name"
  else
    curl --fail --location --silent --show-error --retry 2 "$url/$path" -o "$stage/$name"
  fi
done
# Verify the pinned digests and exercise a CPU inference before installing.
if ! echo '["Synthetic test"]' | TOKENIZERS_PARALLELISM=false "$python" -I -B "$stage/worker.py" > "$stage/sample" || [[ "$(wc -c < "$stage/sample" | tr -d ' ')" != 1536 ]]; then
  echo "Local inference failed. Use --refresh to replace model files." >&2
  exit 1
fi
mv "$stage/model.onnx" "$stage/tokenizer.json" "$stage/worker.py" "$root/"
echo "Local Astra semantic matching ready at $root"
