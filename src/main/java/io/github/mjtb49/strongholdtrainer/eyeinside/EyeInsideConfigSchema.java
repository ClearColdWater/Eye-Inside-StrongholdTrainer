package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class EyeInsideConfigSchema {
    public enum FieldType {
        BOOLEAN,
        ENUM,
        INT,
        FLOAT
    }

    public static final class EnumOption {
        public final String id;
        public final String label;

        public EnumOption(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    public static final class Field {
        public final String id;
        public final FieldType type;
        public final String label;
        public final JsonElement defaultValue;
        public final String tooltip;
        public final boolean advanced;
        public final Double min;
        public final Double max;
        public final List<EnumOption> options;

        private Field(String id, FieldType type, String label, JsonElement defaultValue,
                      String tooltip, boolean advanced, Double min, Double max, List<EnumOption> options) {
            this.id = id;
            this.type = type;
            this.label = label;
            this.defaultValue = defaultValue;
            this.tooltip = tooltip;
            this.advanced = advanced;
            this.min = min;
            this.max = max;
            this.options = Collections.unmodifiableList(options);
        }
    }

    public static final class Section {
        public final String id;
        public final String title;
        public final List<Field> fields;

        private Section(String id, String title, List<Field> fields) {
            this.id = id;
            this.title = title;
            this.fields = Collections.unmodifiableList(fields);
        }
    }

    public final int schemaVersion;
    public final String title;
    public final List<Section> sections;

    private EyeInsideConfigSchema(int schemaVersion, String title, List<Section> sections) {
        this.schemaVersion = schemaVersion;
        this.title = title;
        this.sections = Collections.unmodifiableList(sections);
    }

    public static EyeInsideConfigSchema empty(String title) {
        return new EyeInsideConfigSchema(1, title, Collections.<Section>emptyList());
    }

    public boolean hasFields() {
        for (Section section : sections) {
            if (!section.fields.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public List<Field> allFields() {
        List<Field> result = new ArrayList<>();
        for (Section section : sections) {
            result.addAll(section.fields);
        }
        return result;
    }

    public static EyeInsideConfigSchema parse(JsonElement element, String fallbackTitle)
            throws BackendException {
        if (element == null) {
            return empty(fallbackTitle);
        }
        if (!element.isJsonObject()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "config schema must be an object");
        }
        JsonObject object = element.getAsJsonObject();
        int version = object.has("schemaVersion")
                ? object.get("schemaVersion").getAsInt() : 1;
        String title = optionalString(object, "title", fallbackTitle);

        List<Section> sections = new ArrayList<>();
        JsonElement sectionsElement = object.get("sections");
        if (sectionsElement != null) {
            if (!sectionsElement.isJsonArray()) {
                throw new BackendException(BackendError.CAPABILITIES_INVALID,
                        "config sections must be an array");
            }
            for (JsonElement sectionElement : sectionsElement.getAsJsonArray()) {
                if (!sectionElement.isJsonObject()) {
                    throw new BackendException(BackendError.CAPABILITIES_INVALID,
                            "config section must be an object");
                }
                JsonObject sectionObj = sectionElement.getAsJsonObject();
                String sectionId = requiredString(sectionObj, "id");
                String sectionTitle = optionalString(sectionObj, "title", sectionId);
                JsonElement fieldsElement = sectionObj.get("fields");
                if (fieldsElement == null || !fieldsElement.isJsonArray()) {
                    throw new BackendException(BackendError.CAPABILITIES_INVALID,
                            "missing fields in section " + sectionId);
                }
                List<Field> fields = new ArrayList<>();
                for (JsonElement fieldElement : fieldsElement.getAsJsonArray()) {
                    fields.add(parseField(fieldElement));
                }
                sections.add(new Section(sectionId, sectionTitle, fields));
            }
        }
        return new EyeInsideConfigSchema(version, title, sections);
    }

    private static Field parseField(JsonElement element) throws BackendException {
        if (element == null || !element.isJsonObject()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "config field must be an object");
        }
        JsonObject fieldObj = element.getAsJsonObject();
        String id = requiredString(fieldObj, "id");
        String rawType = requiredString(fieldObj, "type");
        FieldType type = parseType(rawType);
        String label = optionalString(fieldObj, "label", id);
        JsonElement defaultValue = fieldObj.get("default");
        if (defaultValue == null || !defaultValue.isJsonPrimitive()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "missing default for field " + id);
        }
        String tooltip = optionalString(fieldObj, "tooltip", "");
        Double min = optionalDouble(fieldObj, "min");
        Double max = optionalDouble(fieldObj, "max");
        List<EnumOption> options = new ArrayList<>();
        if (type == FieldType.ENUM) {
            JsonElement optionsElement = fieldObj.get("options");
            if (optionsElement == null || !optionsElement.isJsonArray()) {
                throw new BackendException(BackendError.CAPABILITIES_INVALID,
                        "missing enum options for field " + id);
            }
            JsonArray optionsArray = optionsElement.getAsJsonArray();
            for (JsonElement optElement : optionsArray) {
                if (!optElement.isJsonObject()) {
                    throw new BackendException(BackendError.CAPABILITIES_INVALID,
                            "enum option must be an object");
                }
                JsonObject optObj = optElement.getAsJsonObject();
                String optId = requiredString(optObj, "id");
                String optLabel = optionalString(optObj, "label", optId);
                options.add(new EnumOption(optId, optLabel));
            }
        }
        JsonElement advanced = fieldObj.get("advanced");
        if (advanced != null && (!advanced.isJsonPrimitive() || !advanced.getAsJsonPrimitive().isBoolean()))
            throw new BackendException(BackendError.CAPABILITIES_INVALID, "Invalid advanced setting flag");
        return new Field(id, type, label, defaultValue, tooltip, advanced != null && advanced.getAsBoolean(),
                min, max, options);
    }

    private static FieldType parseType(String rawType) throws BackendException {
        if ("boolean".equals(rawType)) {
            return FieldType.BOOLEAN;
        }
        if ("enum".equals(rawType)) {
            return FieldType.ENUM;
        }
        if ("int".equals(rawType)) {
            return FieldType.INT;
        }
        if ("float".equals(rawType)) {
            return FieldType.FLOAT;
        }
        throw new BackendException(BackendError.CAPABILITIES_INVALID,
                "unsupported field type: " + rawType);
    }

    private static Double optionalDouble(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        return element.getAsDouble();
    }

    private static String requiredString(JsonObject object, String name)
            throws BackendException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isEmpty()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "missing " + name);
        }
        return element.getAsString();
    }

    private static String optionalString(JsonObject object, String name, String fallback) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) {
            return fallback;
        }
        return element.getAsString();
    }
}
