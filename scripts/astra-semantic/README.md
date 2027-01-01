# Local semantic matching for AI Review

Run `scripts/setup-astra-semantic.sh` from the repository root on Apple Silicon with
Homebrew Python 3.13. The installer creates a separate environment under
`~/.weasis/ai/astra-semantic` and downloads the dependencies, tokenizer and model.
The setup script verifies the pinned digests before loading the model. Use
`scripts/setup-astra-semantic.sh --refresh` to replace damaged model files.
Rerun setup after changing the worker. The development launcher passes the runtime
location through `WEASIS_ASTRA_SEMANTIC_ROOT` even when the viewer has a separate home.
Set that variable for both setup and launch to choose another directory.

The [MiniLM model card](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2)
describes the general English sentence encoder and its Apache 2.0 license. The installer
uses the ARM64 int8 ONNX and tokenizer from revision
`1110a243fdf4706b3f48f1d95db1a4f5529b4d41`. The project does not bundle weights.
This is a research feature for wording comparison. It has no image input.

## Runtime

- The Java matcher compares only explicit local mappings. It shortlists by normalized
  site, exam, confidence, supported finding family and selected protected terms.
  Different laterality, severity, measurements or levels detected in either observation
  or the proposed replacement exclude the candidate. These are conservative text rules
  and cannot verify clinical equivalence.
- A background task passes normalized observation strings over stdin to an isolated,
  short-lived local Python process. It uses two CPU inference threads. There is no
  listener, network inference, external API key, or embedding file. Saved example
  vectors are cached lazily in memory, up to 4,096 per panel. The persistent text
  library is separate. Treat both observations and vectors as sensitive.
- The worker returns normalized 384-dimensional vectors after attention-masked pooling.
  It refuses truncation. A missing worker, damaged model, invalid result, timeout of six
  seconds, or more than 2,048 uncached texts skips semantic lookup. The standard review
  remains available. Changing studies cancels pending work.
- The initial cosine cutoff is 0.84 with at least 0.05 separation from other wording.
  These pilot thresholds need reader evaluation. Similar observations may still describe
  different findings. Copying and approving a suggestion are separate actions.

## Synthetic checks

Run `/opt/homebrew/bin/python3.13 scripts/astra-semantic/benchmark.py` to time nine
fresh processes with ten synthetic texts per process. Times include startup, integrity
checks, tokenization and inference. They exclude Weasis and Astra analysis.

After setup, run the Java matcher tests and opt-in real-model Swing integration test
from the repository root with the normal Weasis build dependencies available.

```bash
cd weasis-dicom/weasis-dicom-report-composer
mvn '-Dtest=AstraSemanticTest,AstraSemanticIT' test
```
