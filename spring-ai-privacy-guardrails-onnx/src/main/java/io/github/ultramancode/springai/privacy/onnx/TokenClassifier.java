package io.github.ultramancode.springai.privacy.onnx;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;
import io.github.ultramancode.springai.privacy.onnx.TextTokenizer.TokenizedText;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Runs a token classification model on one window of text tokens with ONNX Runtime.
 * Each model input holds the window's tokens between the special tokens, with no padding.
 * Its length changes with the window, so the model must accept any sequence length.
 * The owning analyzer serializes access.
 */
final class TokenClassifier implements AutoCloseable {

    private static final String INPUT_IDS = "input_ids";
    private static final String ATTENTION_MASK = "attention_mask";
    private static final String TOKEN_TYPE_IDS = "token_type_ids";
    private static final Set<String> SUPPORTED_INPUTS = Set.of(INPUT_IDS, ATTENTION_MASK, TOKEN_TYPE_IDS);
    private static final String DEFAULT_OUTPUT = "logits";

    private final OrtEnvironment environment;
    private final OrtSession session;
    /** Element type of each model input, INT64 or INT32, by input name. */
    private final Map<String, OnnxJavaType> inputTypes;
    private final String outputName;
    private final int labelCount;

    TokenClassifier(Path model, int intraOpThreads, int labelCount) {
        if (!Files.isRegularFile(model)) {
            throw new IllegalArgumentException("ONNX model file was not found");
        }
        this.labelCount = labelCount;
        OrtSession loadedSession;
        try {
            this.environment = OrtEnvironment.getEnvironment();
            try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                options.setIntraOpNumThreads(intraOpThreads);
                loadedSession = this.environment.createSession(model.toString(), options);
            }
        } catch (OrtException | RuntimeException failure) {
            throw new IllegalArgumentException("ONNX model file could not be loaded");
        }
        Map<String, NodeInfo> inputs;
        Map<String, NodeInfo> outputs;
        try {
            inputs = loadedSession.getInputInfo();
            outputs = loadedSession.getOutputInfo();
        } catch (OrtException | RuntimeException failure) {
            closeAfterFailure(loadedSession);
            throw new IllegalArgumentException("ONNX model inputs and outputs could not be read");
        }
        try {
            this.inputTypes = validateInputs(inputs);
            this.outputName = validateOutput(outputs, labelCount);
        } catch (RuntimeException failure) {
            closeAfterFailure(loadedSession);
            throw failure;
        }
        this.session = loadedSession;
    }

    private static void closeAfterFailure(OrtSession session) {
        try {
            session.close();
        } catch (OrtException ignored) {
            // Keep the configuration failure if cleanup also fails.
        }
    }

    private static Map<String, OnnxJavaType> validateInputs(Map<String, NodeInfo> inputs) {
        if (!inputs.containsKey(INPUT_IDS)) {
            throw new IllegalArgumentException("ONNX model must have an input named input_ids");
        }
        Map<String, OnnxJavaType> inputTypes = new HashMap<>();
        for (Map.Entry<String, NodeInfo> input : inputs.entrySet()) {
            String name = input.getKey();
            if (!SUPPORTED_INPUTS.contains(name)) {
                throw new IllegalArgumentException("ONNX model input '" + name
                        + "' is not supported. Supported inputs are input_ids, attention_mask and token_type_ids");
            }
            if (!(input.getValue().getInfo() instanceof TensorInfo tensorInfo)
                    || (tensorInfo.type != OnnxJavaType.INT64 && tensorInfo.type != OnnxJavaType.INT32)) {
                throw new IllegalArgumentException(
                        "ONNX model input '" + name + "' must be an INT64 or INT32 tensor");
            }
            long[] shape = tensorInfo.getShape();
            if (shape.length != 2) {
                throw new IllegalArgumentException(
                        "ONNX model input '" + name + "' must have the shape [batch, sequence]");
            }
            requireSingleBatch(shape[0], "input '" + name + "'");
            requireDynamicSequence(shape[1], "input '" + name + "'");
            inputTypes.put(name, tensorInfo.type);
        }
        return Map.copyOf(inputTypes);
    }

    private static String validateOutput(Map<String, NodeInfo> outputs, int labelCount) {
        String outputName;
        if (outputs.containsKey(DEFAULT_OUTPUT)) {
            outputName = DEFAULT_OUTPUT;
        } else if (outputs.size() == 1) {
            outputName = outputs.keySet().iterator().next();
        } else {
            throw new IllegalArgumentException(
                    "ONNX model must have an output named logits or exactly one output");
        }
        if (!(outputs.get(outputName).getInfo() instanceof TensorInfo tensorInfo)
                || tensorInfo.type != OnnxJavaType.FLOAT) {
            throw new IllegalArgumentException("ONNX model output '" + outputName + "' must be a FLOAT tensor");
        }
        long[] shape = tensorInfo.getShape();
        if (shape.length != 3) {
            throw new IllegalArgumentException(
                    "ONNX model output '" + outputName + "' must have the shape [batch, sequence, labels]");
        }
        requireSingleBatch(shape[0], "output '" + outputName + "'");
        requireDynamicSequence(shape[1], "output '" + outputName + "'");
        if (shape[2] >= 0 && shape[2] != labelCount) {
            throw new IllegalArgumentException("ONNX model output '" + outputName + "' has " + shape[2]
                    + " classes but config.json id2label names " + labelCount);
        }
        return outputName;
    }

    /** ONNX Runtime reports a dynamic dimension as a negative size. */
    private static void requireSingleBatch(long batchSize, String tensor) {
        if (batchSize >= 0 && batchSize != 1) {
            throw new IllegalArgumentException("ONNX model " + tensor + " has a fixed batch size of " + batchSize
                    + ". The batch size must be 1 or dynamic");
        }
    }

    private static void requireDynamicSequence(long sequenceLength, String tensor) {
        if (sequenceLength >= 0) {
            throw new IllegalArgumentException("ONNX model " + tensor + " has a fixed sequence length of "
                    + sequenceLength + ". Export the model with a dynamic sequence axis");
        }
    }

    /**
     * Returns the logits of text tokens {@code start} to {@code end - 1}.
     * Each token has {@code labelCount} consecutive values.
     */
    float[] classify(TokenizedText tokens, int start, int end) {
        int prefixLength = tokens.prefixIds().length;
        int windowLength = end - start;
        int inputLength = prefixLength + windowLength + tokens.suffixIds().length;
        long[] ids = new long[inputLength];
        long[] typeIds = new long[inputLength];
        System.arraycopy(tokens.prefixIds(), 0, ids, 0, prefixLength);
        System.arraycopy(tokens.prefixTypeIds(), 0, typeIds, 0, prefixLength);
        System.arraycopy(tokens.ids(), start, ids, prefixLength, windowLength);
        System.arraycopy(tokens.typeIds(), start, typeIds, prefixLength, windowLength);
        System.arraycopy(tokens.suffixIds(), 0, ids, prefixLength + windowLength, tokens.suffixIds().length);
        System.arraycopy(tokens.suffixTypeIds(), 0, typeIds, prefixLength + windowLength, tokens.suffixIds().length);
        long[] attentionMask = new long[inputLength];
        Arrays.fill(attentionMask, 1);

        Map<String, OnnxTensor> inputTensors = new HashMap<>();
        try {
            for (Map.Entry<String, OnnxJavaType> input : this.inputTypes.entrySet()) {
                long[] values = switch (input.getKey()) {
                    case INPUT_IDS -> ids;
                    case ATTENTION_MASK -> attentionMask;
                    case TOKEN_TYPE_IDS -> typeIds;
                    default -> throw new IllegalStateException("unsupported model input " + input.getKey());
                };
                inputTensors.put(input.getKey(), createInputTensor(values, input.getValue()));
            }
            try (OrtSession.Result result = this.session.run(inputTensors, Set.of(this.outputName))) {
                OnnxValue output = result.get(this.outputName).orElseThrow();
                long[] expectedShape = {1, inputLength, this.labelCount};
                if (!(output instanceof OnnxTensor outputTensor)
                        || outputTensor.getInfo().type != OnnxJavaType.FLOAT
                        || !Arrays.equals(outputTensor.getInfo().getShape(), expectedShape)) {
                    throw new PrivacyGuardrailException(
                            PrivacyFailureCode.ANALYZER_RESPONSE_INVALID,
                            PrivacyPhase.ANALYSIS,
                            "ONNX model returned an unexpected output type or shape"
                    );
                }
                float[] logits = new float[windowLength * this.labelCount];
                outputTensor.getFloatBuffer().position(prefixLength * this.labelCount).get(logits);
                return logits;
            }
        } catch (OrtException failure) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.ANALYZER_EXECUTION_FAILED,
                    PrivacyPhase.ANALYSIS,
                    "ONNX model execution failed"
            );
        } finally {
            inputTensors.values().forEach(OnnxTensor::close);
        }
    }

    private OnnxTensor createInputTensor(long[] values, OnnxJavaType type) throws OrtException {
        long[] shape = {1, values.length};
        if (type == OnnxJavaType.INT32) {
            int[] intValues = new int[values.length];
            for (int index = 0; index < values.length; index++) {
                intValues[index] = Math.toIntExact(values[index]);
            }
            return OnnxTensor.createTensor(this.environment, IntBuffer.wrap(intValues), shape);
        }
        return OnnxTensor.createTensor(this.environment, LongBuffer.wrap(values), shape);
    }

    @Override
    public void close() {
        try {
            this.session.close();
        } catch (OrtException failure) {
            throw new IllegalStateException("ONNX session could not be closed");
        }
    }
}
