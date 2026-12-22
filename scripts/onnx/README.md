# ONNX analyzer test models

The tests of `spring-ai-privacy-guardrails-onnx` use synthetic models and pinned public models.
The tests of its Spring Boot starter use the synthetic models.

## Synthetic models

`write_synthetic_models.py` writes small ONNX models and tokenizers to
`spring-ai-privacy-guardrails-onnx/src/test/resources/synthetic`. Each model predicts a
label from the word alone, so a test chooses the result by choosing words. The files are
checked in. To regenerate them from the repository root, use a Python environment:

```shell
python -m pip install onnx==1.23.2 numpy==2.4.6 tokenizers==0.22.2
python scripts/onnx/write_synthetic_models.py
```

## Pinned public models

Each file in `models/` pins one Hugging Face repository revision and the SHA-256 of every
file that the tests use.

| Manifest | Model | License | ONNX file | Gradle task |
| --- | --- | --- | --- | --- |
| `gravitee-bert-small-pii-detection` | [`gravitee-io/bert-small-pii-detection`](https://huggingface.co/gravitee-io/bert-small-pii-detection) | Apache-2.0 | `model.onnx`, 109 MB | `test` |
| `koelectra-ko-pii-ner` | [`atonlee/koelectra-ko-pii-ner`](https://huggingface.co/atonlee/koelectra-ko-pii-ner) | Apache-2.0 | `onnx/model.onnx`, 54 MB | `test` |
| `openmed-pii-superclinical-small` | [`OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1), from OpenMed's ONNX distribution [`OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android`](https://huggingface.co/OpenMed/OpenMed-PII-SuperClinical-Small-44M-v1-onnx-android) | Apache-2.0 | `model.onnx`, 540 MB | `largeModelTest` |

The first `test` run downloads about 165 MB into `.gradle/onnx-pii-models/<manifest>/<revision>`.
Later runs verify and reuse those files. `./gradlew prepareOnnxPiiTestModels` can populate
the cache before an offline build. A missing or invalid file fails an offline build.
These artifacts are used only by tests and stay out of the published JARs.

`largeModelTest` downloads about 550 MB more and is not part of `check`:

```shell
./gradlew :spring-ai-privacy-guardrails-onnx:largeModelTest
```

The tests use full-precision ONNX files because the output of a quantized model can vary with the CPU.

## Reference outputs

`spring-ai-privacy-guardrails-onnx/src/test/resources/reference/<manifest>.json` records, for
each test text:

- token positions and model inputs from `AutoTokenizer`
- the most probable class and its probability for each token from ONNX Runtime for Python
- the entities that the analyzer should return, joined from those predictions as the
  `transformers` token classification pipeline does with `aggregation_strategy="simple"`

Java tests compare all three with the analyzer. The reference is checked in so ordinary
tests need no Python setup.

Each reference names the model revision it was recorded with. After changing a revision in
`models/`, regenerate the references. The tests fail while a reference and its manifest
name different revisions.

The analyzer removes whitespace at either end of an entity, and it returns an entity once
when the pipeline reports the same label and range twice. For a text that fits in one
model input, the script also runs the pipeline on the same ONNX file through Optimum and
stops unless the recorded entities equal the pipeline's entities after these adjustments.

For a text that needs several model inputs, the analyzer decodes each input in the same way
and returns the entities of all inputs. An entity that several inputs report is returned once,
with its highest score. Entities that overlap but differ in label or range are all returned,
and `PrivacyService` resolves them. The pipeline's `stride` option instead keeps the longest of
overlapping entities and drops the others, so the entities of such a text are not compared with
the pipeline.

To regenerate the references from the repository root, use a Python environment:

```shell
python -m pip install transformers==4.57.6 tokenizers==0.22.2 onnxruntime==1.30.0 numpy==2.4.6 optimum-onnx==0.1.0 torch
./gradlew prepareOnnxPiiTestModels prepareOnnxPiiLargeTestModels
python scripts/onnx/write_onnx_pii_reference.py --models-directory .gradle/onnx-pii-models
```

Without `prepareOnnxPiiLargeTestModels`, the script skips the models whose files are not present.
