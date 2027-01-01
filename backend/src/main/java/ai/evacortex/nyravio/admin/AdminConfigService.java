/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.admin;

import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tenant-scoped administrative configuration with deep-merge write semantics.
 *
 * <p>Values are stored as JSON text. Writes recursively merge the incoming
 * document on top of the existing one — fields not mentioned in the update
 * are preserved. Arrays are replaced wholesale (they are atomic).
 */
@Service
public class AdminConfigService {

    private static final Logger log = LoggerFactory.getLogger(AdminConfigService.class);

    /**
     * Sentinel JSON field name used to represent secret operations in API
     * responses and requests. Secret fields are returned as
     * {@code {"$secret":"redacted"}} in GET responses. On PUT:
     * <ul>
     *   <li>{@code {"$secret":"redacted"}} or {@code {"$secret":"keep"}} — preserve existing</li>
     *   <li>{@code {"$secret":"clear"}} — remove the secret</li>
     *   <li>Plain string — new secret value to encrypt</li>
     * </ul>
     */
    static final String SENTINEL_FIELD = "$secret";
    static final String SENTINEL_REDACTED = "redacted";
    static final String SENTINEL_KEEP = "keep";
    static final String SENTINEL_CLEAR = "clear";

    private static final Set<String> VALID_SENTINEL_OPS = Set.of(
            SENTINEL_REDACTED, SENTINEL_KEEP, SENTINEL_CLEAR);

    /** Fields used as stable identity for array element matching. */
    private static final List<String> IDENTITY_FIELDS = List.of(
            "connectionIndex", "id", "providerId", "serverId");

    private final AdminConfigRepository repository;
    private final ObjectMapper objectMapper;
    private final AdminConfigDefaultsRegistry defaultsRegistry;
    private final AdminConfigValidationRegistry validationRegistry;
    private final ApplicationEventPublisher eventPublisher;
    private final AdminConfigEncryption encryption;

    public AdminConfigService(AdminConfigRepository repository,
                              ObjectMapper objectMapper,
                              AdminConfigDefaultsRegistry defaultsRegistry,
                              AdminConfigValidationRegistry validationRegistry,
                              ApplicationEventPublisher eventPublisher,
                              AdminConfigEncryption encryption) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.defaultsRegistry = defaultsRegistry;
        this.validationRegistry = validationRegistry;
        this.eventPublisher = eventPublisher;
        this.encryption = encryption;
    }

    /**
     * Returns the parsed JSON value for a config key in the current tenant,
     * or empty if the key does not exist. Throws on infrastructure failure —
     * callers that need to distinguish Absent from Unavailable should use
     * {@link #readSafe} instead.
     */
    @Transactional(readOnly = true)
    public Optional<JsonNode> read(String configKey) {
        return switch (readSafe(configKey)) {
            case ConfigResult.Loaded<JsonNode> loaded -> Optional.of(loaded.value());
            case ConfigResult.Absent<JsonNode> a -> Optional.empty();
            case ConfigResult.Unavailable<JsonNode> u ->
                    throw new IllegalStateException(
                            "Configuration unavailable: " + u.reason());
        };
    }

    /**
     * Tri-state read: distinguishes a present value ({@link ConfigResult.Loaded}),
     * a genuinely absent key ({@link ConfigResult.Absent}), and an infrastructure
     * failure ({@link ConfigResult.Unavailable}) including malformed stored JSON.
     *
     * <p>This is the single internal read mechanism — all other read methods
     * delegate through it.
     */
    @Transactional(readOnly = true)
    public ConfigResult<JsonNode> readSafe(String configKey) {
        Optional<AdminConfigEntry> entry;
        try {
            String tenantId = TenantContext.require();
            entry = repository.findByTenantIdAndConfigKey(tenantId, configKey);
        } catch (Exception e) {
            log.warn("Config store unavailable for key '{}': [{}]",
                    configKey, e.getClass().getSimpleName());
            return new ConfigResult.Unavailable<>("configuration store unavailable");
        }
        if (entry.isEmpty()) {
            return new ConfigResult.Absent<>();
        }
        return parseJsonSafe(entry.get().getConfigValue());
    }

    /**
     * Tri-state read with defaults merged. On {@link ConfigResult.Loaded}, the
     * stored value is merged on top of registered defaults. On
     * {@link ConfigResult.Absent}, registered defaults are returned as Loaded.
     * {@link ConfigResult.Unavailable} is passed through without conversion —
     * the caller must handle it explicitly.
     */
    @Transactional(readOnly = true)
    public ConfigResult<JsonNode> readWithDefaultsSafe(String configKey) {
        ConfigResult<JsonNode> stored = readSafe(configKey);
        Optional<JsonNode> defaults = defaultsRegistry.getDefault(configKey);

        return switch (stored) {
            case ConfigResult.Loaded<JsonNode> loaded -> {
                JsonNode base = defaults.orElseGet(objectMapper::createObjectNode);
                yield new ConfigResult.Loaded<>(deepMerge(base, loaded.value()));
            }
            case ConfigResult.Absent<JsonNode> absent -> {
                if (defaults.isPresent()) {
                    yield new ConfigResult.Loaded<>(defaults.get());
                }
                yield absent;
            }
            case ConfigResult.Unavailable<JsonNode> unavailable -> unavailable;
        };
    }

    /**
     * Returns the raw {@link AdminConfigEntry} for a config key in the
     * current tenant, or empty if the key does not exist.
     */
    @Transactional(readOnly = true)
    public Optional<AdminConfigEntry> readEntry(String configKey) {
        String tenantId = TenantContext.require();
        return repository.findByTenantIdAndConfigKey(tenantId, configKey);
    }

    /**
     * Returns all configuration entries for the current tenant.
     */
    @Transactional(readOnly = true)
    public List<AdminConfigEntry> readAll() {
        String tenantId = TenantContext.require();
        return repository.findByTenantId(tenantId);
    }

    /**
     * Returns the parsed JSON value for a config key, merged with registered
     * defaults. Delegates to {@link #readWithDefaultsSafe} and throws on
     * infrastructure failure.
     */
    @Transactional(readOnly = true)
    public Optional<JsonNode> readWithDefaults(String configKey) {
        return switch (readWithDefaultsSafe(configKey)) {
            case ConfigResult.Loaded<JsonNode> loaded -> Optional.of(loaded.value());
            case ConfigResult.Absent<JsonNode> a -> Optional.empty();
            case ConfigResult.Unavailable<JsonNode> u ->
                    throw new IllegalStateException(
                            "Configuration unavailable: " + u.reason());
        };
    }

    /**
     * Returns a layered configuration value for a specific model, merged as:
     * defaults → global stored value → per-model stored value.
     *
     * <p>Uses tri-state reads internally — throws on infrastructure failure
     * rather than silently returning empty for an unavailable layer.
     *
     * @param configKey the base configuration key (e.g., "llm.parameters")
     * @param modelId   the model identifier to resolve per-model overrides for
     * @return merged configuration, or empty if neither defaults nor stored values exist
     */
    @Transactional(readOnly = true)
    public Optional<JsonNode> readLayered(String configKey, String modelId) {
        String normalizedModelId = normalizeModelId(modelId);
        String perModelKey = configKey + ".model." + normalizedModelId;

        ConfigResult<JsonNode> globalResult = readSafe(configKey);
        ConfigResult<JsonNode> modelResult = readSafe(perModelKey);

        if (globalResult instanceof ConfigResult.Unavailable<JsonNode> u) {
            throw new IllegalStateException(
                    "Configuration unavailable: " + u.reason());
        }
        if (modelResult instanceof ConfigResult.Unavailable<JsonNode> u) {
            throw new IllegalStateException(
                    "Configuration unavailable: " + u.reason());
        }

        Optional<JsonNode> defaults = defaultsRegistry.getDefault(configKey);
        Optional<JsonNode> globalStored =
                globalResult instanceof ConfigResult.Loaded<JsonNode> l
                        ? Optional.of(l.value()) : Optional.empty();
        Optional<JsonNode> modelStored =
                modelResult instanceof ConfigResult.Loaded<JsonNode> l
                        ? Optional.of(l.value()) : Optional.empty();

        if (defaults.isEmpty() && globalStored.isEmpty()
                && modelStored.isEmpty()) {
            return Optional.empty();
        }

        JsonNode base = defaults.orElseGet(objectMapper::createObjectNode);
        JsonNode global = globalStored.orElseGet(objectMapper::createObjectNode);
        JsonNode model = modelStored.orElseGet(objectMapper::createObjectNode);

        JsonNode merged = deepMerge(base, global);
        merged = deepMerge(merged, model);
        return Optional.of(merged);
    }

    /**
     * Returns the defaults registry for external access (e.g., reset-to-defaults).
     */
    public AdminConfigDefaultsRegistry getDefaultsRegistry() {
        return defaultsRegistry;
    }

    /**
     * Normalizes a model ID to a canonical form for per-model config key derivation.
     */
    static String normalizeModelId(String modelId) {
        if (modelId == null) {
            return "";
        }
        return modelId.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Deep-merges the incoming JSON value into the existing entry (or creates
     * a new one). Fields present only in the existing value are preserved;
     * nested objects are merged recursively; arrays are replaced wholesale.
     */
    @Transactional
    public AdminConfigEntry write(String configKey, JsonNode incomingValue, String updatedBy) {
        return write(configKey, incomingValue, null, updatedBy);
    }

    /**
     * Deep-merges the incoming JSON value into the existing entry (or creates
     * a new one), optionally updating the description. A {@code null}
     * description leaves the existing description unchanged.
     */
    @Transactional
    public AdminConfigEntry write(String configKey, JsonNode incomingValue,
                                  String description, String updatedBy) {
        String tenantId = TenantContext.require();

        validationRegistry.validate(configKey, incomingValue).ifPresent(error -> {
            throw new ConfigValidationException(error);
        });

        AdminConfigEntry entry = repository.findByTenantIdAndConfigKey(tenantId, configKey)
                .orElseGet(() -> new AdminConfigEntry(tenantId, configKey));

        JsonNode existingValue = parseJson(entry.getConfigValue());
        // Resolve sentinel objects: {"$secret":"keep"} preserves existing,
        // {"$secret":"clear"} removes secret, plain string is new value.
        // The configKey is passed so sentinels are only processed in
        // registered secret fields — not in arbitrary JSON fields.
        JsonNode sanitizedIncoming = resolveSecretSentinels(configKey, incomingValue, existingValue);
        JsonNode merged = deepMerge(existingValue, sanitizedIncoming);

        if ("image_generation".equals(configKey)
                && !ai.evacortex.nyravio.imagegen.ImageGenerationConfig.validSettings(merged)) {
            throw new ConfigValidationException("Review the image connection, model and output options.");
        }

        if ("web_search".equals(configKey) && merged instanceof ObjectNode search) {
            String previous = existingValue == null ? "tavily" : existingValue.path("provider").asString("tavily");
            String provider = search.path("provider").asString("tavily");
            boolean changed = !previous.equalsIgnoreCase(provider);
            var supplied = incomingValue.get("credential");
            // Never interpret omission or a keep/redacted sentinel as cross-provider consent.
            if ("searxng".equalsIgnoreCase(provider) || changed && (supplied == null || !supplied.isString()
                    || encryption.isEncrypted(supplied.asString()))) {
                search.remove("credential");
            }
            search.remove("pipelineModeEnabled");
            if (search.path("enabled").asBoolean(false)) {
                if ("searxng".equalsIgnoreCase(provider)) {
                    if (search.path("selfHostedUrl").asString("").isBlank())
                        throw new ConfigValidationException("Enter a SearXNG base URL");
                } else if (search.path("credential").asString("").isBlank()) {
                    throw new ConfigValidationException("A new credential reference is required for this search provider");
                }
            }
        }
        JsonNode encrypted = encryptSecretFields(configKey, merged);
        entry.setConfigValue(objectMapper.writeValueAsString(encrypted));
        if (description != null) {
            entry.setDescription(description);
        }
        entry.setUpdatedBy(updatedBy);
        entry.setUpdatedAt(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        AdminConfigEntry saved = repository.save(entry);
        eventPublisher.publishEvent(new ConfigUpdatedEvent(
                this, tenantId, configKey, ConfigUpdatedEvent.Action.UPDATED));
        return saved;
    }

    /**
     * Deletes a config key for the current tenant.
     */
    @Transactional
    public void delete(String configKey) {
        String tenantId = TenantContext.require();
        repository.deleteByTenantIdAndConfigKey(tenantId, configKey);
        eventPublisher.publishEvent(new ConfigUpdatedEvent(
                this, tenantId, configKey, ConfigUpdatedEvent.Action.DELETED));
    }

    /**
     * Recursively merges {@code incoming} on top of {@code existing}.
     * <ul>
     *   <li>Both objects: merge field-by-field recursively</li>
     *   <li>Incoming present, existing absent: incoming wins</li>
     *   <li>Both present but different node types: incoming wins</li>
     *   <li>Arrays: incoming replaces existing wholesale</li>
     * </ul>
     */
    JsonNode deepMerge(JsonNode existing, JsonNode incoming) {
        if (existing == null || existing.isNull() || existing.isMissingNode()) {
            return incoming;
        }
        if (incoming == null || incoming.isNull() || incoming.isMissingNode()) {
            return existing;
        }
        if (!existing.isObject() || !incoming.isObject()) {
            return incoming;
        }

        ObjectNode merged = (ObjectNode) existing.deepCopy();
        for (Map.Entry<String, JsonNode> field : incoming.properties()) {
            String fieldName = field.getKey();
            JsonNode incomingChild = field.getValue();
            JsonNode existingChild = merged.get(fieldName);

            if (existingChild != null && existingChild.isObject() && incomingChild.isObject()) {
                merged.set(fieldName, deepMerge(existingChild, incomingChild));
            } else {
                merged.set(fieldName, incomingChild.deepCopy());
            }
        }
        return merged;
    }

    JsonNode encryptSecretFields(String configKey, JsonNode node) {
        Set<String> secretPaths = encryption.getSecretFieldPaths();
        if (secretPaths.isEmpty()) {
            return node;
        }
        if (node.isObject()) {
            return encryptObjectFields(configKey, (ObjectNode) node, secretPaths);
        }
        if (node.isArray()) {
            return encryptArrayElements(configKey, node, secretPaths);
        }
        return node;
    }

    private ObjectNode encryptObjectFields(String configKey, ObjectNode node,
                                           Set<String> secretPaths) {
        ObjectNode result = (ObjectNode) node.deepCopy();
        for (Map.Entry<String, JsonNode> field : result.properties()) {
            String fieldName = field.getKey();
            JsonNode fieldNode = field.getValue();
            String fullPath = configKey + "." + fieldName;

            if (fieldNode.isString()) {
                if (secretPaths.contains(fullPath)) {
                    String value = fieldNode.asString();
                    if (value != null && !value.isBlank()
                            && !encryption.isEncrypted(value)) {
                        result.put(fieldName, encryption.encrypt(value));
                    }
                }
            } else if (fieldNode.isObject()) {
                result.set(fieldName,
                        encryptObjectFields(fullPath, (ObjectNode) fieldNode, secretPaths));
            } else if (fieldNode.isArray()) {
                result.set(fieldName,
                        encryptArrayElements(fullPath, fieldNode, secretPaths));
            }
        }
        return result;
    }

    private JsonNode encryptArrayElements(String configKey, JsonNode arrayNode,
                                          Set<String> secretPaths) {
        var resultArray = objectMapper.createArrayNode();
        for (JsonNode element : arrayNode) {
            if (element.isObject()) {
                resultArray.add(
                        encryptObjectFields(configKey, (ObjectNode) element, secretPaths));
            } else {
                resultArray.add(element.deepCopy());
            }
        }
        return resultArray;
    }

    public JsonNode maskSecretFields(String configKey, JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        // Defence in depth: mask registered secret fields AND any encrypted values
        // that might be exposed through the generic admin config API.
        if (node.isObject()) {
            return maskObjectFields(configKey, (ObjectNode) node);
        }
        if (node.isArray()) {
            return maskArrayElements(configKey, node);
        }
        return node;
    }

    private ObjectNode maskObjectFields(String configKey, ObjectNode node) {
        Set<String> secretPaths = encryption.getSecretFieldPaths();
        ObjectNode result = (ObjectNode) node.deepCopy();
        for (Map.Entry<String, JsonNode> field : result.properties()) {
            String fieldName = field.getKey();
            JsonNode fieldNode = field.getValue();
            String fullPath = configKey + "." + fieldName;

            if (fieldNode.isString()) {
                String value = fieldNode.asString();
                if (value != null && !value.isBlank()) {
                    if (secretPaths.contains(fullPath)
                            || encryption.isEncrypted(value)) {
                        ObjectNode sentinel = objectMapper.createObjectNode();
                        sentinel.put(SENTINEL_FIELD, SENTINEL_REDACTED);
                        result.set(fieldName, sentinel);
                    }
                }
            } else if (fieldNode.isObject()) {
                result.set(fieldName, maskObjectFields(fullPath, (ObjectNode) fieldNode));
            } else if (fieldNode.isArray()) {
                result.set(fieldName, maskArrayElements(fullPath, fieldNode));
            }
        }
        return result;
    }

    private JsonNode maskArrayElements(String configKey, JsonNode arrayNode) {
        var resultArray = objectMapper.createArrayNode();
        for (JsonNode element : arrayNode) {
            if (element.isObject()) {
                resultArray.add(maskObjectFields(configKey, (ObjectNode) element));
            } else {
                resultArray.add(element.deepCopy());
            }
        }
        return resultArray;
    }

    /**
     * Resolves secret sentinel objects in incoming JSON. A sentinel is a JSON
     * object with a single {@code "$secret"} field:
     * <ul>
     *   <li>{@code {"$secret":"redacted"}} or {@code {"$secret":"keep"}} —
     *       field is dropped so deep merge preserves the existing encrypted value</li>
     *   <li>{@code {"$secret":"clear"}} — field is set to empty string to
     *       clear the secret</li>
     * </ul>
     * Plain string values pass through unchanged (they will be encrypted
     * by {@link #encryptSecretFields}).
     *
     * <p>Handles root-level arrays, nested arrays, and nested objects.
     */
    JsonNode resolveSecretSentinels(JsonNode incoming, JsonNode existing) {
        return resolveSecretSentinels(null, incoming, existing);
    }

    private JsonNode resolveSecretSentinels(String configKey,
                                            JsonNode incoming,
                                            JsonNode existing) {
        if (incoming == null) {
            return incoming;
        }
        if (incoming.isArray()) {
            return resolveSecretSentinelsInArray(configKey, incoming, existing);
        }
        if (!incoming.isObject()) {
            return incoming;
        }
        Set<String> secretPaths = encryption.getSecretFieldPaths();
        ObjectNode result = objectMapper.createObjectNode();
        for (var field : ((ObjectNode) incoming).properties()) {
            String name = field.getKey();
            JsonNode child = field.getValue();
            String fullPath = configKey != null ? configKey + "." + name : name;

            if (isSecretSentinel(child)) {
                // Only process sentinels in registered secret fields.
                // In non-secret fields treat the object as a plain value.
                if (!secretPaths.contains(fullPath)) {
                    result.set(name, child);
                    continue;
                }
                String op = child.get(SENTINEL_FIELD).asString();
                if (!VALID_SENTINEL_OPS.contains(op)) {
                    throw new ConfigValidationException(
                            "Unknown secret operation: " + op);
                }
                if (SENTINEL_CLEAR.equals(op)) {
                    result.put(name, "");
                } else {
                    // "redacted" / "keep" → copy existing value directly
                    // (cannot rely on deepMerge for array elements)
                    JsonNode existingChild = existing != null ? existing.get(name) : null;
                    if (existingChild != null) {
                        result.set(name, existingChild.deepCopy());
                    }
                }
                continue;
            }
            if (child.isObject()) {
                JsonNode existingChild = existing != null ? existing.get(name) : null;
                result.set(name, resolveSecretSentinels(fullPath, child, existingChild));
            } else if (child.isArray()) {
                JsonNode existingChild = existing != null ? existing.get(name) : null;
                result.set(name, resolveSecretSentinelsInArray(fullPath, child, existingChild));
            } else {
                result.set(name, child);
            }
        }
        return result;
    }

    private JsonNode resolveSecretSentinelsInArray(String configKey,
                                                    JsonNode incomingArray,
                                                    JsonNode existingArray) {
        var resultArray = objectMapper.createArrayNode();

        // Build identity index from existing array for safe element matching
        Map<String, JsonNode> existingById = buildIdentityIndex(existingArray);
        boolean identityAvailable = !existingById.isEmpty();

        // Validate incoming array for duplicate identities when identity-based
        // matching is active. Two incoming elements with the same id would
        // ambiguously match the same existing element, risking secret
        // cross-contamination. Skip when no existing data (first write).
        if (identityAvailable) {
            validateNoDuplicateIdentities(incomingArray);
        }

        for (int i = 0; i < incomingArray.size(); i++) {
            JsonNode element = incomingArray.get(i);
            if (!element.isObject()) {
                resultArray.add(element);
                continue;
            }

            JsonNode existingElement = null;
            if (identityAvailable) {
                String identity = extractIdentity(element);
                if (identity != null) {
                    existingElement = existingById.get(identity);
                }
                // If element contains sentinels but identity doesn't match any
                // existing element, existingElement stays null — sentinels that
                // reference an existing value will be safely dropped rather than
                // pulling secrets from a wrong element.
            } else {
                // No identity fields — fall back to positional matching.
                if (existingArray != null && existingArray.isArray()
                        && i < existingArray.size()) {
                    existingElement = existingArray.get(i);
                }
            }

            resultArray.add(resolveSecretSentinels(configKey, element, existingElement));
        }
        return resultArray;
    }

    /**
     * Validates that no two elements in the incoming array share the same
     * identity. Duplicate identities would cause ambiguous matching against
     * existing elements, potentially transferring secrets to the wrong entry.
     */
    private void validateNoDuplicateIdentities(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray() || arrayNode.size() < 2) {
            return;
        }
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (JsonNode element : arrayNode) {
            if (!element.isObject()) continue;
            String identity = extractIdentity(element);
            if (identity != null && !seen.add(identity)) {
                throw new ConfigValidationException(
                        "Duplicate identity in incoming array: " + identity);
            }
        }
    }

    /**
     * Builds a map from identity string to element for all objects in the array
     * that have a recognized identity field. Returns empty map if the array has
     * no objects with identity fields or if duplicate identities are detected.
     */
    private Map<String, JsonNode> buildIdentityIndex(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray() || arrayNode.isEmpty()) {
            return Map.of();
        }
        Map<String, JsonNode> index = new HashMap<>();
        boolean anyIdentity = false;
        for (JsonNode element : arrayNode) {
            if (!element.isObject()) continue;
            String identity = extractIdentity(element);
            if (identity == null) continue;
            anyIdentity = true;
            if (index.containsKey(identity)) {
                throw new ConfigValidationException(
                        "Duplicate identity in array: " + identity);
            }
            index.put(identity, element);
        }
        return anyIdentity ? index : Map.of();
    }

    /**
     * Extracts a stable identity string from an array element using known
     * identity fields. Returns the first found identity or {@code null}.
     */
    private static String extractIdentity(JsonNode element) {
        for (String field : IDENTITY_FIELDS) {
            JsonNode idNode = element.get(field);
            if (idNode != null && (idNode.isString() || idNode.isNumber())) {
                return field + "=" + idNode.asString();
            }
        }
        return null;
    }

    private static boolean isSecretSentinel(JsonNode node) {
        if (!node.isObject()) return false;
        ObjectNode obj = (ObjectNode) node;
        if (obj.size() != 1) return false;
        JsonNode sentinel = obj.get(SENTINEL_FIELD);
        return sentinel != null && sentinel.isString();
    }

    /**
     * Parses stored JSON for read operations, returning a tri-state result.
     * Malformed JSON yields {@link ConfigResult.Unavailable} rather than
     * silently producing an empty object.
     */
    private ConfigResult<JsonNode> parseJsonSafe(String json) {
        if (json == null || json.isBlank()) {
            log.warn("Empty or blank config value in store");
            return new ConfigResult.Unavailable<>(
                    "empty stored configuration");
        }
        try {
            return new ConfigResult.Loaded<>(objectMapper.readTree(json));
        } catch (Exception e) {
            log.warn("Malformed config JSON detected: [{}]",
                    e.getClass().getSimpleName());
            return new ConfigResult.Unavailable<>(
                    "malformed stored configuration");
        }
    }

    /**
     * Parses JSON for write/merge operations. Returns an empty object on
     * null, blank, or malformed input so the merge base is always valid.
     */
    JsonNode parseJson(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("Malformed config JSON during write merge: [{}]",
                    e.getClass().getSimpleName());
            return objectMapper.createObjectNode();
        }
    }
}
