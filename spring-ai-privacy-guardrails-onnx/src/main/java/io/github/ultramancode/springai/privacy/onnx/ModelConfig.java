package io.github.ultramancode.springai.privacy.onnx;

import ai.djl.util.JsonUtils;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ultramancode.springai.privacy.core.EntityTypeRegistry;
import io.github.ultramancode.springai.privacy.core.PiiEntityTypes;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;

/**
 * Values read from a token classification model's config.json.
 * The {@code id2label} map names the output classes. Labels follow the BIO scheme:
 * {@code O}, {@code B-NAME} and {@code I-NAME}.
 * A label without a prefix continues a region of the same label, as an {@code I-} label does.
 * A label is reported under its mapped entity type, or under its own name when it is not mapped.
 * An ignored label and {@code O} are not reported.
 * {@code max_position_embeddings}, when present, limits the size of one model input.
 */
final class ModelConfig {

    private static final String OUTSIDE = "O";
    private static final Set<String> UNSUPPORTED_PREFIXES = Set.of("E-", "S-", "L-", "U-");

    /** Label without its B- or I- prefix, by class index. */
    private final String[] tags;
    /** Whether the class starts a new region, by class index. */
    private final boolean[] begins;
    /** Entity type reported for the class, or null when the class is not reported, by class index. */
    private final String[] entityTypes;
    private final Set<String> reportedEntityTypes;
    private final OptionalInt maxPositions;

    private ModelConfig(String[] tags, boolean[] begins, String[] entityTypes, OptionalInt maxPositions) {
        this.tags = tags;
        this.begins = begins;
        this.entityTypes = entityTypes;
        Set<String> reported = new LinkedHashSet<>();
        for (String entityType : entityTypes) {
            if (entityType != null) {
                reported.add(entityType);
            }
        }
        this.reportedEntityTypes = Set.copyOf(reported);
        this.maxPositions = maxPositions;
    }

    static ModelConfig load(Path modelConfig, Map<String, String> labelMapping, Set<String> labelsToIgnore) {
        JsonObject config = readConfig(modelConfig);
        JsonElement id2labelElement = config.get("id2label");
        if (id2labelElement == null || !id2labelElement.isJsonObject()) {
            throw new IllegalArgumentException("ONNX model config.json must contain an id2label map");
        }
        JsonObject id2label = id2labelElement.getAsJsonObject();
        int labelCount = id2label.size();
        if (labelCount == 0) {
            throw new IllegalArgumentException("ONNX model config.json has an empty id2label map");
        }
        String[] tags = new String[labelCount];
        boolean[] begins = new boolean[labelCount];
        String[] entityTypes = new String[labelCount];
        Set<String> modelTags = new HashSet<>();
        for (int index = 0; index < labelCount; index++) {
            JsonElement label = id2label.get(Integer.toString(index));
            if (label == null || !label.isJsonPrimitive() || !label.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(
                        "ONNX model config.json id2label must name every class index from 0 to " + (labelCount - 1));
            }
            String name = label.getAsString();
            if (UNSUPPORTED_PREFIXES.stream().anyMatch(name::startsWith)) {
                throw new IllegalArgumentException(
                        "ONNX model labels must use the BIO scheme. '" + name + "' has an unsupported prefix");
            }
            begins[index] = name.startsWith("B-");
            tags[index] = begins[index] || name.startsWith("I-") ? name.substring(2) : name;
            if (tags[index].isEmpty()) {
                throw new IllegalArgumentException("ONNX model config.json id2label contains an empty label");
            }
            if (OUTSIDE.equals(tags[index])) {
                continue;
            }
            modelTags.add(tags[index]);
            if (!labelsToIgnore.contains(tags[index])) {
                String mappedEntityType = labelMapping.get(tags[index]);
                entityTypes[index] = mappedEntityType != null ? mappedEntityType : ownEntityType(tags[index]);
            }
        }
        requireModelLabels("labelMapping", labelMapping.keySet(), modelTags);
        requireModelLabels("labelsToIgnore", labelsToIgnore, modelTags);
        return new ModelConfig(tags, begins, entityTypes, readMaxPositions(config));
    }

    /**
     * Returns the entity type that a label without a mapping is reported as.
     * Entity types hold only uppercase English letters, digits and single underscores, so
     * {@code first-name} becomes {@code FIRST_NAME}. A label without an English letter or
     * digit is reported as the generic type.
     */
    private static String ownEntityType(String tag) {
        String name = tag.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
        try {
            return EntityTypeRegistry.requireValidEntityType(name);
        } catch (IllegalArgumentException invalidName) {
            return PiiEntityTypes.PII;
        }
    }

    private static void requireModelLabels(String setting, Collection<String> labels, Set<String> modelTags) {
        for (String label : labels) {
            if (!modelTags.contains(label)) {
                // A label is written as the model spells it, which can differ from the reported entity type.
                throw new IllegalArgumentException(setting + " contains '" + label
                        + "', which is not a label of the ONNX model. The model's labels are "
                        + String.join(", ", new TreeSet<>(modelTags)));
            }
        }
    }

    private static JsonObject readConfig(Path modelConfig) {
        if (!Files.isRegularFile(modelConfig)) {
            throw new IllegalArgumentException("ONNX model config.json was not found");
        }
        JsonObject config;
        try (Reader reader = Files.newBufferedReader(modelConfig)) {
            config = JsonUtils.GSON.fromJson(reader, JsonObject.class);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("ONNX model config.json could not be read");
        }
        if (config == null) {
            throw new IllegalArgumentException("ONNX model config.json could not be read");
        }
        return config;
    }

    private static OptionalInt readMaxPositions(JsonObject config) {
        JsonElement maxPositions = config.get("max_position_embeddings");
        if (maxPositions == null || !maxPositions.isJsonPrimitive() || !maxPositions.getAsJsonPrimitive().isNumber()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(maxPositions.getAsInt());
    }

    int size() {
        return this.tags.length;
    }

    String tag(int labelIndex) {
        return this.tags[labelIndex];
    }

    boolean begins(int labelIndex) {
        return this.begins[labelIndex];
    }

    /** Returns the entity type reported for a class, or null when the class is not reported. */
    String entityType(int labelIndex) {
        return this.entityTypes[labelIndex];
    }

    /** Returns every entity type that detections of this model are reported as. */
    Set<String> reportedEntityTypes() {
        return this.reportedEntityTypes;
    }

    /** Returns {@code max_position_embeddings} from config.json when the model declares it. */
    OptionalInt maxPositions() {
        return this.maxPositions;
    }
}
