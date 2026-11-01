package io.github.mjtb49.strongholdtrainer.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideConfigSchema;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSettings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class EyeInsideConfigScreen extends Screen {
    private static final HashMap<Boolean, Text> ON_OFF_MAP = new HashMap<>();

    private static final class SectionHeader {
        final String title;
        final int y;

        SectionHeader(String title, int y) {
            this.title = title;
            this.y = y;
        }
    }

    private static final class NumericRow {
        final EyeInsideConfigSchema.Field field;
        final int y;
        final TextFieldWidget textField;
        boolean valid = true;

        NumericRow(EyeInsideConfigSchema.Field field, int y, TextFieldWidget textField) {
            this.field = field;
            this.y = y;
            this.textField = textField;
        }
    }

    private final Screen parent;
    private final String scopeKey;
    private final EyeInsideConfigSchema schema;
    private final Map<String, JsonElement> workingValues;
    private final List<SectionHeader> sectionHeaders = new ArrayList<>();
    private final List<NumericRow> numericRows = new ArrayList<>();
    private ButtonWidget doneButton;

    public EyeInsideConfigScreen(Screen parent, String scopeKey, EyeInsideConfigSchema schema) {
        super(new LiteralText(schema.title + " Settings"));
        this.parent = parent;
        this.scopeKey = scopeKey;
        this.schema = schema;
        this.workingValues = new LinkedHashMap<>(
                EyeInsideSettings.loadValues(scopeKey, schema));
    }

    @Override
    protected void init() {
        sectionHeaders.clear();
        numericRows.clear();

        int y = Math.max(32, this.height / 6 - 12);
        for (EyeInsideConfigSchema.Section section : schema.sections) {
            if (section.fields.isEmpty()) {
                continue;
            }
            if (section.title != null && !section.title.isEmpty()) {
                sectionHeaders.add(new SectionHeader(section.title, y + 4));
                y += 18;
            }
            for (EyeInsideConfigSchema.Field field : section.fields) {
                addFieldWidget(field, y);
                y += 22;
            }
        }

        int footerY = Math.max(y + 8, this.height - 32);
        doneButton = new ButtonWidget(this.width / 2 - 155, footerY, 100, 20,
                ScreenTexts.DONE,
                button -> saveAndClose());
        ButtonWidget resetButton = new ButtonWidget(this.width / 2 - 50, footerY, 100, 20,
                new LiteralText("Reset Defaults"),
                button -> resetDefaults());
        ButtonWidget cancelButton = new ButtonWidget(this.width / 2 + 55, footerY, 100, 20,
                ScreenTexts.CANCEL,
                button -> MinecraftClient.getInstance().openScreen(this.parent));
        this.addButton(doneButton);
        this.addButton(resetButton);
        this.addButton(cancelButton);
        updateDoneState();
    }

    private void addFieldWidget(EyeInsideConfigSchema.Field field, int y) {
        switch (field.type) {
            case BOOLEAN:
                this.addButton(new ButtonWidget(this.width / 2 - 155, y, 310, 20,
                        booleanButtonText(field),
                        button -> {
                            boolean next = !currentBoolean(field);
                            workingValues.put(field.id, new JsonPrimitive(next));
                            button.setMessage(booleanButtonText(field));
                        },
                        (button, matrices, mouseX, mouseY) ->
                                renderFieldTooltip(matrices, field, mouseX, mouseY)));
                break;
            case ENUM:
                this.addButton(new ButtonWidget(this.width / 2 - 155, y, 310, 20,
                        enumButtonText(field),
                        button -> {
                            String nextId = nextEnumOptionId(field);
                            workingValues.put(field.id, new JsonPrimitive(nextId));
                            button.setMessage(enumButtonText(field));
                        },
                        (button, matrices, mouseX, mouseY) ->
                                renderFieldTooltip(matrices, field, mouseX, mouseY)));
                break;
            case INT:
            case FLOAT:
                TextFieldWidget input = new TextFieldWidget(
                        this.textRenderer, this.width / 2 + 15, y, 140, 20,
                        new LiteralText(field.label));
                input.setMaxLength(32);
                input.setText(formatValue(field, workingValues.get(field.id)));
                final NumericRow row = new NumericRow(field, y, input);
                input.setChangedListener(text -> {
                    validateNumericRow(row, text);
                    updateDoneState();
                });
                numericRows.add(row);
                this.children.add(input);
                break;
            default:
                break;
        }
    }

    private void validateNumericRow(NumericRow row, String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            row.valid = false;
            row.textField.setEditableColor(0xFF5555);
            return;
        }
        try {
            if (row.field.type == EyeInsideConfigSchema.FieldType.INT) {
                long value = Long.parseLong(trimmed);
                if (row.field.min != null && value < row.field.min.longValue()) {
                    row.valid = false;
                    row.textField.setEditableColor(0xFF5555);
                    return;
                }
                if (row.field.max != null && value > row.field.max.longValue()) {
                    row.valid = false;
                    row.textField.setEditableColor(0xFF5555);
                    return;
                }
                row.valid = true;
                row.textField.setEditableColor(0xE0E0E0);
                workingValues.put(row.field.id, new JsonPrimitive(value));
            } else {
                double value = Double.parseDouble(trimmed);
                if (Double.isNaN(value) || Double.isInfinite(value)) {
                    row.valid = false;
                    row.textField.setEditableColor(0xFF5555);
                    return;
                }
                if (row.field.min != null && value < row.field.min) {
                    row.valid = false;
                    row.textField.setEditableColor(0xFF5555);
                    return;
                }
                if (row.field.max != null && value > row.field.max) {
                    row.valid = false;
                    row.textField.setEditableColor(0xFF5555);
                    return;
                }
                row.valid = true;
                row.textField.setEditableColor(0xE0E0E0);
                workingValues.put(row.field.id, new JsonPrimitive(value));
            }
        } catch (NumberFormatException e) {
            row.valid = false;
            row.textField.setEditableColor(0xFF5555);
        }
    }

    private void updateDoneState() {
        if (doneButton == null) {
            return;
        }
        for (NumericRow row : numericRows) {
            if (!row.valid) {
                doneButton.active = false;
                return;
            }
        }
        doneButton.active = true;
    }

    private void resetDefaults() {
        for (EyeInsideConfigSchema.Field field : schema.allFields()) {
            workingValues.put(field.id, field.defaultValue);
        }
        this.init(MinecraftClient.getInstance(), this.width, this.height);
    }

    private void saveAndClose() {
        for (NumericRow row : numericRows) {
            if (!row.valid) {
                return;
            }
        }
        EyeInsideSettings.saveValues(scopeKey, schema, workingValues);
        EyeInsideRuntime.get().configure();
        MinecraftClient.getInstance().openScreen(this.parent);
    }

    private boolean currentBoolean(EyeInsideConfigSchema.Field field) {
        JsonElement element = workingValues.get(field.id);
        return element != null && element.isJsonPrimitive()
                ? element.getAsBoolean()
                : field.defaultValue.getAsBoolean();
    }

    private Text booleanButtonText(EyeInsideConfigSchema.Field field) {
        return new LiteralText(field.label + ": ")
                .append(ON_OFF_MAP.get(currentBoolean(field)));
    }

    private String currentEnumId(EyeInsideConfigSchema.Field field) {
        JsonElement element = workingValues.get(field.id);
        return element != null && element.isJsonPrimitive()
                ? element.getAsString()
                : field.defaultValue.getAsString();
    }

    private Text enumButtonText(EyeInsideConfigSchema.Field field) {
        String currentId = currentEnumId(field);
        String optionLabel = currentId;
        for (EyeInsideConfigSchema.EnumOption option : field.options) {
            if (option.id.equals(currentId)) {
                optionLabel = option.label;
                break;
            }
        }
        return new LiteralText(field.label + ": ")
                .append(new LiteralText(optionLabel).formatted(Formatting.GRAY));
    }

    private String nextEnumOptionId(EyeInsideConfigSchema.Field field) {
        if (field.options.isEmpty()) {
            return currentEnumId(field);
        }
        String current = currentEnumId(field);
        int index = 0;
        for (int i = 0; i < field.options.size(); i++) {
            if (field.options.get(i).id.equals(current)) {
                index = i;
                break;
            }
        }
        return field.options.get((index + 1) % field.options.size()).id;
    }

    private static String formatValue(EyeInsideConfigSchema.Field field, JsonElement element) {
        JsonElement target = element == null ? field.defaultValue : element;
        if (field.type == EyeInsideConfigSchema.FieldType.INT) {
            return Long.toString(target.getAsLong());
        }
        return Double.toString(target.getAsDouble());
    }

    private void renderFieldTooltip(MatrixStack matrices,
                                    EyeInsideConfigSchema.Field field,
                                    int mouseX, int mouseY) {
        if (field.tooltip == null || field.tooltip.isEmpty()) {
            return;
        }
        this.renderTooltip(matrices,
                textRenderer.wrapLines(new LiteralText(field.tooltip), 220),
                mouseX, mouseY);
    }

    @Override
    public void tick() {
        for (NumericRow row : numericRows) {
            row.textField.tick();
        }
    }

    @Override
    public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
        this.renderBackground(matrices);
        this.drawCenteredText(matrices, this.textRenderer, this.title, this.width / 2, 12, -1);
        for (SectionHeader header : sectionHeaders) {
            this.drawCenteredText(matrices, this.textRenderer,
                    new LiteralText(header.title).formatted(Formatting.GOLD),
                    this.width / 2, header.y, -1);
        }
        NumericRow hoveredRow = null;
        for (NumericRow row : numericRows) {
            this.drawStringWithShadow(matrices, this.textRenderer,
                    fieldLabelWithBounds(row.field),
                    this.width / 2 - 155, row.y + 6, 0xFFFFFF);
            row.textField.render(matrices, mouseX, mouseY, delta);
            if (mouseX >= this.width / 2 - 155 && mouseX <= this.width / 2 + 155
                    && mouseY >= row.y && mouseY <= row.y + 20) {
                hoveredRow = row;
            }
        }
        super.render(matrices, mouseX, mouseY, delta);
        if (hoveredRow != null) {
            renderFieldTooltip(matrices, hoveredRow.field, mouseX, mouseY);
        }
    }

    private static String fieldLabelWithBounds(EyeInsideConfigSchema.Field field) {
        return field.label;
    }

    @Override
    public void onClose() {
        this.client.openScreen(this.parent);
    }

    static {
        ON_OFF_MAP.put(false, new LiteralText("OFF").formatted(Formatting.RED));
        ON_OFF_MAP.put(true, new LiteralText("ON").formatted(Formatting.GREEN));
    }
}
