"""Record reference outputs for the ONNX analyzer tests.

For every pinned model the script records, for a set of texts, the tokenizer's model inputs and token
positions, ONNX Runtime's prediction for each token, and the entities joined from those predictions as
the transformers token-classification pipeline does with aggregation_strategy="simple". For a text
that fits in one model input, it checks those entities against the pipeline.

Requires transformers==4.57.6, tokenizers==0.22.2, onnxruntime==1.30.0, numpy==2.4.6,
optimum-onnx==0.1.0 and torch.
"""
import argparse
import hashlib
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
import optimum.version
import tokenizers
import transformers
from optimum.onnxruntime import ORTModelForTokenClassification
from transformers import AutoTokenizer, pipeline

ROOT = Path(__file__).resolve().parents[2]
MANIFESTS = Path(__file__).parent / "models"
RESOURCES = ROOT / "spring-ai-privacy-guardrails-onnx/src/test/resources/reference"

ENGLISH_PARAGRAPHS = [
    "Contact John Smith at john.smith@example.com or 212-555-0101 before Friday.",
    "The quarterly report is due next week and nobody has started the summary yet.",
    "Mary Johnson lives at 12 Main Street, Springfield, IL 62704 with her two children.",
    "His SSN is 078-05-1120 and his card number is 4111 1111 1111 1111.",
    "Please forward the signed contract to legal once the review is complete.",
    "Dr. Alice Nguyen can be reached at alice.nguyen@example.org or 415-555-0199.",
    "The server at 192.168.10.24 was restarted by Robert Brown on 3 May 2021.",
    "We agreed to meet at the usual place after lunch and walk to the station together.",
]
KOREAN_PARAGRAPHS = [
    "김민준 씨한테 010-1234-5678로 연락해줘.",
    "오늘 회의는 점심 이후에 시작하고 한 시간 정도 걸릴 예정입니다.",
    "주소는 서울시 강남구 테헤란로 152 3층이고 우편번호는 06236입니다.",
    "주민등록번호는 900101-1234567이고 계좌번호는 719-938-027247입니다.",
    "보고서 초안은 다음 주까지 검토한 뒤 다시 공유하겠습니다.",
    "담당자 이서연(seoyeon.lee@example.com)에게 메일을 보내 주세요.",
    "박지민 팀장은 02-555-0147로 전화하면 바로 받습니다.",
    "점심은 근처 식당에서 먹고 걸어서 돌아오기로 했습니다.",
]

ENGLISH_CASES = [
    ("contact", "Contact John Smith at john.smith@example.com or 212-555-0101.", 512, 128),
    ("identifiers", "His SSN is 078-05-1120 and his card number is 4111 1111 1111 1111.", 512, 128),
    ("address", "Mary Johnson lives at 12 Main Street, Springfield, IL 62704.", 512, 128),
    ("clinical", "Patient Alice Nguyen, MRN 00123456, born 1984-02-17, can be reached at alice@example.org.",
     512, 128),
    ("no-entities", "The meeting starts after lunch and should take about an hour.", 512, 128),
    ("emoji", "\U0001F600 John Smith \U0001F44D\U0001F44D moved to Paris, France \U0001F1EB\U0001F1F7 on 3 May 2021.",
     512, 128),
    ("whitespace", "  Dr. Alice Nguyen\n\tcan be reached at alice@example.org  ", 512, 128),
    ("special-token-text", "[CLS] John Smith [SEP] john@example.com [MASK]", 512, 128),
    ("korean-names", "홍길동 and 김민준 met John Smith in 서울.", 512, 128),
    ("small-windows", " ".join(ENGLISH_PARAGRAPHS * 3), 64, 16),
    ("odd-overlap", " ".join(ENGLISH_PARAGRAPHS * 2), 48, 15),
    ("default-windows", " ".join(ENGLISH_PARAGRAPHS * 10), 512, 128),
]
KOREAN_CASES = [
    ("contact", "김민준 씨한테 010-1234-5678로 연락해줘", 512, 128),
    ("address", "주소는 서울시 강남구 테헤란로 152 3층이고 우편번호는 06236입니다.", 512, 128),
    ("identifiers", "주민등록번호는 900101-1234567이고 계좌번호는 719-938-027247입니다.", 512, 128),
    ("email", "담당자 이서연(seoyeon.lee@example.com)에게 메일을 보내 주세요.", 512, 128),
    ("particles", "홍길동은 박지민에게 김영수의 전화번호를 물었다.", 512, 128),
    ("no-entities", "오늘 회의는 점심 이후에 시작합니다.", 512, 128),
    ("emoji", "\U0001F600 김민준 \U0001F44D\U0001F44D 010-1234-5678 \U0001F1F0\U0001F1F7 서울시 강남구 테헤란로 152",
     512, 128),
    ("whitespace", "  김민준\n\t연락처: 010-1234-5678  ", 512, 128),
    ("special-token-text", "[CLS] 김민준 [SEP] 010-1234-5678 [MASK]", 512, 128),
    ("english-names", "John Smith 씨와 김민준 씨가 Seoul에서 만났습니다.", 512, 128),
    ("small-windows", " ".join(KOREAN_PARAGRAPHS * 3), 64, 16),
    ("odd-overlap", " ".join(KOREAN_PARAGRAPHS * 2), 48, 15),
    ("default-windows", " ".join(KOREAN_PARAGRAPHS * 12), 512, 128),
]
MODEL_CASES = {
    "gravitee-bert-small-pii-detection": ENGLISH_CASES,
    "koelectra-ko-pii-ner": KOREAN_CASES,
    "openmed-pii-superclinical-small": ENGLISH_CASES,
}


def read_manifest(path):
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines() if "=" in line)


def verify_files(manifest, model_directory):
    for key, expected in manifest.items():
        if key.endswith(".sha256"):
            digest = hashlib.sha256()
            with (model_directory / key.removesuffix(".sha256")).open("rb") as artifact:
                for block in iter(lambda: artifact.read(1 << 20), b""):
                    digest.update(block)
            if digest.hexdigest() != expected:
                raise ValueError(f"Unexpected artifact: {key.removesuffix('.sha256')}")


class Model:
    def __init__(self, model_directory):
        self.tokenizer = AutoTokenizer.from_pretrained(
            model_directory, local_files_only=True, trust_remote_code=False)
        options = ort.SessionOptions()
        options.intra_op_num_threads = 2
        options.inter_op_num_threads = 1
        self.session = ort.InferenceSession(
            str(model_directory / "model.onnx"), options, providers=["CPUExecutionProvider"])
        self.input_names = [value.name for value in self.session.get_inputs()]
        config = json.loads((model_directory / "config.json").read_text(encoding="utf-8"))
        self.labels = [config["id2label"][str(index)] for index in range(len(config["id2label"]))]
        pipeline_model = ORTModelForTokenClassification.from_pretrained(
            model_directory, file_name="model.onnx", local_files_only=True, provider="CPUExecutionProvider")
        self.pipeline = pipeline(
            "token-classification", model=pipeline_model, tokenizer=self.tokenizer, aggregation_strategy="simple")

    def model_inputs(self, text, window_size, overlap_size):
        """Returns the tokenizer's own windows for a window size and overlap."""
        encoded = self.tokenizer(
            text, max_length=window_size, stride=overlap_size, truncation=True, padding=False,
            return_overflowing_tokens=True, return_special_tokens_mask=True, return_token_type_ids=True)
        return [{key: encoded[key][index] for key in ("input_ids", "token_type_ids", "special_tokens_mask")}
                for index in range(len(encoded["input_ids"]))]

    def predict(self, window):
        """Returns the most probable class and its probability for each text token of a window."""
        length = len(window["input_ids"])
        tensors = {"input_ids": window["input_ids"], "attention_mask": [1] * length,
                   "token_type_ids": window["token_type_ids"]}
        feeds = {name: np.asarray([tensors[name]], dtype=np.int64) for name in self.input_names}
        logits = self.session.run(["logits"], feeds)[0][0].astype(np.float64)
        exponentials = np.exp(logits - logits.max(axis=-1, keepdims=True))
        probabilities = exponentials / exponentials.sum(axis=-1, keepdims=True)
        text_tokens = [index for index, special in enumerate(window["special_tokens_mask"]) if special == 0]
        return ([int(probabilities[index].argmax()) for index in text_tokens],
                [float(probabilities[index].max()) for index in text_tokens])

    def pipeline_entities(self, text):
        return [{"label": entity["entity_group"], "start": int(entity["start"]), "end": int(entity["end"]),
                 "score": float(entity["score"])} for entity in self.pipeline(text)]


def split_windows(token_count, window_token_count, overlap_size):
    """Mirrors TokenWindow.split: the (start, end) token range of each window."""
    step = window_token_count - overlap_size
    windows = []
    start = 0
    while True:
        end = min(start + window_token_count, token_count)
        windows.append((start, end))
        if end == token_count:
            return windows
        start += step


def join_tokens(labels, offsets, label_indexes, scores):
    """Joins the token predictions of one window into entities as the pipeline's simple aggregation does."""
    def tag(index):
        label = labels[label_indexes[index]]
        return label[2:] if label.startswith(("B-", "I-")) else label

    entities = []
    span_first_token = 0
    for token in range(1, len(label_indexes) + 1):
        continues_span = (token < len(label_indexes) and not labels[label_indexes[token]].startswith("B-")
                          and tag(token) == tag(span_first_token))
        if continues_span:
            continue
        if tag(span_first_token) != "O":
            entities.append({"label": tag(span_first_token), "start": offsets[span_first_token][0],
                             "end": offsets[token - 1][1],
                             "score": float(np.mean(scores[span_first_token:token]))})
        span_first_token = token
    return entities


def trimmed(text, entities):
    """Removes whitespace at either end of each entity and drops entities that become empty."""
    result = []
    for entity in entities:
        start, end = entity["start"], entity["end"]
        while start < end and text[start].isspace():
            start += 1
        while end > start and text[end - 1].isspace():
            end -= 1
        if end > start:
            result.append({"label": entity["label"], "start": start, "end": end, "score": entity["score"]})
    return result


def unique_spans(entities):
    """Mirrors WindowSpans: an entity that several windows report is kept once, with its highest score.
    Entities that overlap but differ in label or range are all kept. The result is ordered by start and then end."""
    kept = {}
    for entity in entities:
        key = (entity["label"], entity["start"], entity["end"])
        if key not in kept or entity["score"] > kept[key]["score"]:
            kept[key] = entity
    return sorted(kept.values(), key=lambda entity: (entity["start"], entity["end"]))


def same_entities(first, second):
    """Compares labels and positions exactly and scores within the tolerance of the Java tests."""
    return len(first) == len(second) and all(
        (a["label"], a["start"], a["end"]) == (b["label"], b["start"], b["end"])
        and abs(a["score"] - b["score"]) <= 1e-4 for a, b in zip(first, second))


def record_case(model, name, text, window_size, overlap_size):
    full = model.tokenizer(text, truncation=False, padding=False, return_special_tokens_mask=True,
                           return_offsets_mapping=True)
    text_tokens = [index for index, special in enumerate(full["special_tokens_mask"]) if special == 0]
    offsets = [list(full["offset_mapping"][index]) for index in text_tokens]
    special_token_count = len(full["input_ids"]) - len(text_tokens)

    windows = []
    for window in model.model_inputs(text, window_size, overlap_size):
        label_indexes, scores = model.predict(window)
        windows.append({"inputIds": window["input_ids"], "labelIndexes": label_indexes, "scores": scores})

    # Decode each window on its own and collect the entities of all windows.
    window_ranges = split_windows(len(text_tokens), window_size - special_token_count, overlap_size)
    if len(window_ranges) != len(windows):
        raise ValueError(
            f"{name}: split_windows returned {len(window_ranges)} windows but the tokenizer returned {len(windows)}")
    window_entities = []
    for (start, end), window in zip(window_ranges, windows):
        if len(window["labelIndexes"]) != end - start:
            raise ValueError(f"{name}: window sizes differ from the tokenizer's")
        window_entities += trimmed(text, join_tokens(
            model.labels, offsets[start:end], window["labelIndexes"], window["scores"]))
    entities = unique_spans(window_entities)

    single_window = len(windows) == 1
    if single_window:
        # The analyzer returns the pipeline's entities without whitespace at either end.
        official = model.pipeline_entities(text)
        if not same_entities(entities, unique_spans(trimmed(text, official))):
            raise ValueError(f"{name}: joined tokens differ from the pipeline\n{entities}\n{official}")
    print(f"  {name}: {len(text_tokens)} tokens, {len(windows)} windows, {len(entities)} entities"
          + ("" if single_window else f" from {len(window_entities)} window entities"))
    for window in windows:
        window["scores"] = [round(score, 6) for score in window["scores"]]
    for entity in entities:
        entity["score"] = round(entity["score"], 6)
    return {"name": name, "text": text, "windowSize": window_size, "overlapSize": overlap_size,
            "offsets": offsets, "windows": windows, "entities": entities}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--models-directory", type=Path, required=True,
                        help="directory that prepareOnnxPiiTestModels fills, such as .gradle/onnx-pii-models")
    parser.add_argument("--model", action="append",
                        help="model manifest name. Defaults to every model whose files are present")
    args = parser.parse_args()
    RESOURCES.mkdir(parents=True, exist_ok=True)
    for manifest_path in sorted(MANIFESTS.glob("*.properties")):
        name = manifest_path.stem
        if args.model and name not in args.model:
            continue
        manifest = read_manifest(manifest_path)
        model_directory = args.models_directory / name / manifest["revision"]
        if not model_directory.is_dir():
            if args.model:
                raise FileNotFoundError(f"Model files for {name} are missing")
            print(f"Skipped {name}: its files are not present")
            continue
        verify_files(manifest, model_directory)
        print(f"Recording {name}")
        model = Model(model_directory)
        header = {
            "repository": manifest["repository"], "revision": manifest["revision"],
            "versions": {"transformers": transformers.__version__, "tokenizers": tokenizers.__version__,
                         "onnxruntime": ort.__version__, "numpy": np.__version__,
                         "optimum": optimum.version.__version__},
            "labels": model.labels}
        cases = [record_case(model, *case) for case in MODEL_CASES[name]]
        # One case per line keeps the file small and limits a diff to the cases that changed.
        lines = [json.dumps(header, ensure_ascii=False)[:-1] + ', "cases": [']
        lines += [json.dumps(case, ensure_ascii=False, separators=(",", ":")) + ("," if index < len(cases) - 1 else "")
                  for index, case in enumerate(cases)]
        lines.append("]}")
        output = RESOURCES / f"{name}.json"
        output.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
        print(f"Wrote {len(cases)} reference cases to {output.name}")


if __name__ == "__main__":
    main()
