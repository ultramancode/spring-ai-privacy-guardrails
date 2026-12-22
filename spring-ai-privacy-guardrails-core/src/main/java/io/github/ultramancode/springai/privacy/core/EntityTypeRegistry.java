package io.github.ultramancode.springai.privacy.core;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Owns the entity-type format and the configured aliases. */
public final class EntityTypeRegistry {

    static final int MAX_ENTITY_TYPE_LENGTH = 128;
    static final String ENTITY_TYPE_REGEX = "[A-Z0-9]+(?:_[A-Z0-9]+)*";

    private static final Pattern ENTITY_TYPE_PATTERN = Pattern.compile(ENTITY_TYPE_REGEX);
    private static final Pattern UNSUPPORTED_CHARACTERS = Pattern.compile("[^A-Z0-9]+");
    private static final Pattern OUTER_UNDERSCORES = Pattern.compile("^_|_$");
    private static final Set<String> DEFAULT_ENTITY_TYPES = Set.of(
        PiiEntityTypes.PII,
        PiiEntityTypes.PERSON,
        PiiEntityTypes.ORGANIZATION,
        PiiEntityTypes.LOCATION,
        PiiEntityTypes.EMAIL_ADDRESS,
        PiiEntityTypes.PHONE_NUMBER,
        PiiEntityTypes.NATIONAL_ID,
        PiiEntityTypes.CREDIT_CARD,
        PiiEntityTypes.DATE_TIME,
        PiiEntityTypes.IP_ADDRESS,
        PiiEntityTypes.URL,
        PiiEntityTypes.IBAN_CODE,
        PiiEntityTypes.CRYPTO,
        PiiEntityTypes.NRP,
        PiiEntityTypes.MEDICAL_LICENSE
    );
    /**
     * Country-specific types. Unlike the default types, the allowlist accepts them only when an
     * analyzer can report them.
     */
    private static final Set<String> COUNTRY_ENTITY_TYPES = Set.of(
        PiiEntityTypes.KR_RRN,
        PiiEntityTypes.KR_FRN,
        PiiEntityTypes.KR_BRN,
        PiiEntityTypes.KR_DRIVER_LICENSE,
        PiiEntityTypes.US_SSN,
        PiiEntityTypes.US_ITIN,
        PiiEntityTypes.US_MBI
    );

    private final Map<String, String> aliases;

    /**
     * Creates a registry with explicit aliases.
     *
     * @param aliases analyzer label to entity-type mappings. Keys and values must use only
     * uppercase letters, digits, and underscores, such as {@code FIRST_NAME}. An alias may
     * point to another alias
     */
    public EntityTypeRegistry(Map<String, String> aliases) {
        Map<String, String> configuredMappings = new LinkedHashMap<>();
        Objects.requireNonNull(aliases, "aliases must not be null").forEach((sourceType, targetType) -> {
            if (sourceType == null || targetType == null) {
                throw new IllegalArgumentException("entity aliases must not contain null keys or values");
            }
            configuredMappings.put(
                    requireValidEntityType(sourceType),
                    requireValidEntityType(targetType)
            );
        });
        Map<String, String> resolvedAliases = new LinkedHashMap<>();
        configuredMappings.keySet().forEach(sourceType -> resolvedAliases.put(
                sourceType,
                resolveAlias(sourceType, configuredMappings)
        ));
        this.aliases = Map.copyOf(resolvedAliases);
    }

    private static String resolveAlias(String alias, Map<String, String> aliases) {
        Set<String> visited = new LinkedHashSet<>();
        String current = alias;
        while (aliases.containsKey(current)) {
            if (!visited.add(current)) {
                throw new IllegalArgumentException("entity aliases must not contain cycles");
            }
            current = aliases.get(current);
        }
        return current;
    }

    /**
     * Returns a registry without aliases.
     *
     * @return the default entity-type registry
     */
    public static EntityTypeRegistry defaults() {
        return new EntityTypeRegistry(Map.of());
    }

    /**
     * Requires the exact uppercase entity-type grammar shared by analyzer
     * evidence, policy, tool disclosure, and opaque tokens.
     *
     * @param entityType entity type to validate
     * @return the unchanged validated entity type
     */
    public static String requireValidEntityType(String entityType) {
        if (entityType == null || entityType.isBlank()) {
            throw new IllegalArgumentException("entityType must not be blank");
        }
        if (entityType.length() > MAX_ENTITY_TYPE_LENGTH) {
            throw new IllegalArgumentException("entityType is too long");
        }
        if (!ENTITY_TYPE_PATTERN.matcher(entityType).matches()) {
            throw new IllegalArgumentException(
                    "entityType must use uppercase ASCII letters and digits "
                            + "separated by single underscores"
            );
        }
        return entityType;
    }

    /**
     * Converts a label reported by an analyzer or a model to the entity-type format.
     * English letters become uppercase, digits are kept, and anything between them becomes
     * one underscore, so {@code first-name} becomes {@code FIRST_NAME}. A label becomes
     * {@code PII} if it has no English letter or digit, or if the converted name is too long.
     *
     * @param label label as the analyzer or model spells it
     * @return an entity type that {@link #requireValidEntityType(String)} accepts
     */
    public static String toEntityType(String label) {
        if (label == null) {
            throw new IllegalArgumentException("label must not be null");
        }
        // The length is checked first because this pattern can overflow the stack on a very long label.
        if (label.length() <= MAX_ENTITY_TYPE_LENGTH && ENTITY_TYPE_PATTERN.matcher(label).matches()) {
            return label;
        }
        String uppercase = label.toUpperCase(Locale.ROOT);
        String withUnderscores = UNSUPPORTED_CHARACTERS.matcher(uppercase).replaceAll("_");
        String entityType = OUTER_UNDERSCORES.matcher(withUnderscores).replaceAll("");
        if (entityType.isEmpty() || entityType.length() > MAX_ENTITY_TYPE_LENGTH) {
            return PiiEntityTypes.PII;
        }
        return entityType;
    }

    /**
     * Applies the configured aliases to an entity type. A type without an alias is returned
     * unchanged.
     *
     * @param entityType entity type reported by an analyzer
     * @return the entity type that its alias points to, or the same entity type
     */
    public String resolveAnalyzerType(String entityType) {
        String reportedType = requireValidEntityType(entityType);
        return this.aliases.getOrDefault(reportedType, reportedType);
    }

    boolean isDefaultTypeOrAliasTarget(String entityType) {
        return DEFAULT_ENTITY_TYPES.contains(entityType) || this.aliases.containsValue(entityType);
    }

    static boolean isCountryType(String entityType) {
        return COUNTRY_ENTITY_TYPES.contains(entityType);
    }
}
