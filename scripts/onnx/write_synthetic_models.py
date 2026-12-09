"""Write the synthetic ONNX models and tokenizers used by the ONNX analyzer unit tests.

Each model predicts a label from the token ID alone, so a test controls the result by choosing words.
Requires onnx, numpy and tokenizers.
"""
import json
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper
from tokenizers import Tokenizer, models, normalizers, pre_tokenizers, processors

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "spring-ai-privacy-guardrails-onnx/src/test/resources/synthetic"

LABELS = ["O", "B-NAME", "I-NAME", "B-CITY", "I-CITY", "B-CODE", "I-CODE"]
# Word, predicted label and the logit of that label. Every other logit is zero.
WORDS = [
    ("[UNK]", "O", 4.0),
    ("[CLS]", "O", 4.0),
    ("[SEP]", "O", 4.0),
    ("alice", "B-NAME", 4.0),
    ("smith", "I-NAME", 2.0),
    ("bob", "B-NAME", 4.0),
    ("seoul", "B-CITY", 4.0),
    ("city", "I-CITY", 4.0),
    ("홍길동", "B-NAME", 4.0),
    ("서울", "B-CITY", 4.0),
    ("code", "B-CODE", 4.0),
    ("tail", "I-CODE", 4.0),
    ("orphan", "I-NAME", 4.0),
    ("broken", "O", float("nan")),
]
OPSET = 17


def logit_table():
    table = np.zeros((len(WORDS), len(LABELS)), dtype=np.float32)
    for token_id, (_, label, logit) in enumerate(WORDS):
        table[token_id, LABELS.index(label)] = logit
    return table


def token_inputs(names, element_type, batch, sequence):
    return [helper.make_tensor_value_info(name, element_type, [batch, sequence]) for name in names]


def table_nodes(ids_name="input_ids", int32=False):
    """Returns nodes that look up each token's logits and prepare the attention mask for multiplying them."""
    nodes = []
    mask_name = "attention_mask"
    if int32:
        nodes.append(helper.make_node("Cast", [ids_name], ["ids64"], to=TensorProto.INT64))
        ids_name = "ids64"
    nodes += [
        helper.make_node("Gather", ["table", ids_name], ["token_logits"], axis=0),
        helper.make_node("Cast", [mask_name], ["mask_float"], to=TensorProto.FLOAT),
        helper.make_node("Unsqueeze", ["mask_float", "last_axis"], ["mask_3d"]),
    ]
    return nodes


def initializers():
    return [
        numpy_helper.from_array(logit_table(), "table"),
        numpy_helper.from_array(np.asarray([2], dtype=np.int64), "last_axis"),
    ]


def save(name, nodes, inputs, outputs, extra_initializers=()):
    graph = helper.make_graph(nodes, name, inputs, outputs, initializers() + list(extra_initializers))
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", OPSET)])
    # onnx 1.23 writes IR version 14 by default, which ONNX Runtime 1.30 cannot load.
    # IR version 8 is the lowest that supports opset 17.
    model.ir_version = 8
    onnx.checker.check_model(model)
    onnx.save(model, OUTPUT / f"{name}.onnx")


def logits_output(batch="batch", sequence="sequence", name="logits"):
    return helper.make_tensor_value_info(name, TensorProto.FLOAT, [batch, sequence, len(LABELS)])


def write_models():
    two_inputs = ["input_ids", "attention_mask"]
    multiply = helper.make_node("Mul", ["token_logits", "mask_3d"], ["logits"])

    # The model used by most tests. Any batch size and sequence length.
    save("token-table", table_nodes() + [multiply],
         token_inputs(two_inputs, TensorProto.INT64, "batch", "sequence"), [logits_output()])

    save("fixed-sequence", table_nodes() + [multiply],
         token_inputs(two_inputs, TensorProto.INT64, 1, 8), [logits_output(1, 8)])

    save("fixed-batch", table_nodes() + [multiply],
         token_inputs(two_inputs, TensorProto.INT64, 2, "sequence"), [logits_output(2)])

    save("int32-inputs", table_nodes(int32=True) + [multiply],
         token_inputs(two_inputs, TensorProto.INT32, "batch", "sequence"), [logits_output()])

    # token_type_ids is added to the logits as zeros so that the graph reads it.
    save("token-type-ids",
         table_nodes() + [
             helper.make_node("Mul", ["token_logits", "mask_3d"], ["masked_logits"]),
             helper.make_node("Cast", ["token_type_ids"], ["types_float"], to=TensorProto.FLOAT),
             helper.make_node("Unsqueeze", ["types_float", "last_axis"], ["types_3d"]),
             helper.make_node("Add", ["masked_logits", "types_3d"], ["logits"]),
         ],
         token_inputs(two_inputs + ["token_type_ids"], TensorProto.INT64, "batch", "sequence"),
         [logits_output()])

    save("unsupported-input",
         table_nodes() + [
             helper.make_node("Mul", ["token_logits", "mask_3d"], ["masked_logits"]),
             helper.make_node("Cast", ["position_ids"], ["positions_float"], to=TensorProto.FLOAT),
             helper.make_node("Unsqueeze", ["positions_float", "last_axis"], ["positions_3d"]),
             helper.make_node("Add", ["masked_logits", "positions_3d"], ["logits"]),
         ],
         token_inputs(two_inputs + ["position_ids"], TensorProto.INT64, "batch", "sequence"),
         [logits_output()])

    save("missing-input-ids", table_nodes(ids_name="tokens") + [multiply],
         token_inputs(["tokens", "attention_mask"], TensorProto.INT64, "batch", "sequence"), [logits_output()])

    # A text classification model returns one row of scores for the whole input.
    save("sequence-classification",
         table_nodes() + [
             helper.make_node("Mul", ["token_logits", "mask_3d"], ["masked_logits"]),
             helper.make_node("ReduceMax", ["masked_logits"], ["logits"], axes=[1], keepdims=0),
         ],
         token_inputs(two_inputs, TensorProto.INT64, "batch", "sequence"),
         [helper.make_tensor_value_info("logits", TensorProto.FLOAT, ["batch", len(LABELS)])])

    save("two-unnamed-outputs",
         table_nodes() + [
             helper.make_node("Mul", ["token_logits", "mask_3d"], ["scores"]),
             helper.make_node("Identity", ["scores"], ["scores_copy"]),
         ],
         token_inputs(two_inputs, TensorProto.INT64, "batch", "sequence"),
         [logits_output(name="scores"), logits_output(name="scores_copy")])

    save("single-renamed-output", table_nodes() + [helper.make_node("Mul", ["token_logits", "mask_3d"], ["scores"])],
         token_inputs(two_inputs, TensorProto.INT64, "batch", "sequence"), [logits_output(name="scores")])

    # Predicts O for the first and last text token of every input, whatever the word.
    # Positions 1 and sequence - 2 hold those tokens because [CLS] and [SEP] surround the text.
    outside_boost = np.zeros(len(LABELS), dtype=np.float32)
    outside_boost[LABELS.index("O")] = 100.0
    save("edge-blind",
         table_nodes() + [
             helper.make_node("Mul", ["token_logits", "mask_3d"], ["masked_logits"]),
             helper.make_node("Shape", ["input_ids"], ["shape"]),
             helper.make_node("Gather", ["shape", "one"], ["sequence_length"], axis=0),
             helper.make_node("Range", ["zero", "sequence_length", "one"], ["positions"]),
             helper.make_node("Equal", ["positions", "one"], ["is_first"]),
             helper.make_node("Sub", ["sequence_length", "two"], ["last_position"]),
             helper.make_node("Equal", ["positions", "last_position"], ["is_last"]),
             helper.make_node("Or", ["is_first", "is_last"], ["is_edge"]),
             helper.make_node("Cast", ["is_edge"], ["edge_float"], to=TensorProto.FLOAT),
             helper.make_node("Unsqueeze", ["edge_float", "edge_axes"], ["edge_3d"]),
             helper.make_node("Mul", ["edge_3d", "outside_boost"], ["edge_logits"]),
             helper.make_node("Add", ["masked_logits", "edge_logits"], ["logits"]),
         ],
         token_inputs(two_inputs, TensorProto.INT64, "batch", "sequence"), [logits_output()],
         extra_initializers=[
             numpy_helper.from_array(np.asarray(0, dtype=np.int64), "zero"),
             numpy_helper.from_array(np.asarray(1, dtype=np.int64), "one"),
             numpy_helper.from_array(np.asarray(2, dtype=np.int64), "two"),
             numpy_helper.from_array(np.asarray([0, 2], dtype=np.int64), "edge_axes"),
             numpy_helper.from_array(outside_boost, "outside_boost"),
         ])


def write_tokenizers():
    vocabulary = {word: token_id for token_id, (word, _, _) in enumerate(WORDS)}
    special_tokens = [("[CLS]", vocabulary["[CLS]"]), ("[SEP]", vocabulary["[SEP]"])]

    # Splits on whitespace and punctuation. Token positions cover only the word.
    words = Tokenizer(models.WordLevel(vocabulary, unk_token="[UNK]"))
    words.normalizer = normalizers.Lowercase()
    words.pre_tokenizer = pre_tokenizers.Whitespace()
    words.post_processor = processors.TemplateProcessing(single="[CLS] $A [SEP]", special_tokens=special_tokens)
    words.save(str(OUTPUT / "tokenizer.json"))

    # Replaces each space with a marker that stays in the token, as SentencePiece tokenizers do.
    # The position of such a token includes the space before the word.
    marker_vocabulary = {
        word if word.startswith("[") else "▁" + word: token_id for word, token_id in vocabulary.items()}
    markers = Tokenizer(models.WordLevel(marker_vocabulary, unk_token="[UNK]"))
    markers.normalizer = normalizers.Lowercase()
    markers.pre_tokenizer = pre_tokenizers.Metaspace(replacement="▁", prepend_scheme="always")
    markers.post_processor = processors.TemplateProcessing(single="[CLS] $A [SEP]", special_tokens=special_tokens)
    markers.save(str(OUTPUT / "tokenizer-space-marker.json"))

    # Adds no special tokens.
    plain = Tokenizer(models.WordLevel(vocabulary, unk_token="[UNK]"))
    plain.normalizer = normalizers.Lowercase()
    plain.pre_tokenizer = pre_tokenizers.Whitespace()
    plain.save(str(OUTPUT / "tokenizer-no-special-tokens.json"))


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    write_models()
    write_tokenizers()
    config = {"id2label": {str(index): label for index, label in enumerate(LABELS)}, "max_position_embeddings": 64}
    (OUTPUT / "config.json").write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"Wrote synthetic test files to {OUTPUT}")


if __name__ == "__main__":
    main()
