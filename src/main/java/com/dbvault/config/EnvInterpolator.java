package com.dbvault.config;

import com.dbvault.core.exception.ConfigurationException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.Iterator;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves {@code ${VAR}} and {@code ${VAR:default}} placeholders in parsed YAML nodes
 * without risking YAML syntax breakage from special characters inside secret values.
 */
public final class EnvInterpolator {

    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)(?::([^}]*))?}");

    private final Function<String, String> envLookup;

    public EnvInterpolator() {
        this(System::getenv);
    }

    public EnvInterpolator(Function<String, String> envLookup) {
        this.envLookup = envLookup;
    }

    public JsonNode interpolate(JsonNode root) {
        if (root == null) {
            return null;
        }
        if (root.isTextual()) {
            return TextNode.valueOf(resolveString(root.asText()));
        }
        if (root.isObject()) {
            ObjectNode obj = (ObjectNode) root;
            Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                entry.setValue(interpolate(entry.getValue()));
            }
            return obj;
        }
        if (root.isArray()) {
            ArrayNode arr = (ArrayNode) root;
            for (int i = 0; i < arr.size(); i++) {
                arr.set(i, interpolate(arr.get(i)));
            }
            return arr;
        }
        return root;
    }

    public String resolveString(String input) {
        if (input == null || !input.contains("${")) {
            return input;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(input);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String varName = matcher.group(1);
            String defaultValue = matcher.group(2);
            String resolved = envLookup.apply(varName);
            if (resolved == null) {
                if (defaultValue != null) {
                    resolved = defaultValue;
                } else {
                    throw new ConfigurationException(
                            "Missing required environment variable '" + varName + "' in configuration"
                    );
                }
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(resolved));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
