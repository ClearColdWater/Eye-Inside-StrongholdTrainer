package io.github.mjtb49.strongholdtrainer.gui;

import static io.github.mjtb49.strongholdtrainer.gui.SettingsText.tr;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideConfigSchema;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSettings;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.gui.widget.AbstractButtonWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableText;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class EyeInsideConfigScreen extends Screen {
    private static final HashMap<Boolean, Text> ON_OFF_MAP = new HashMap<>();

    private static final int TOP = 32, HEIGHT = 20, STRIDE = HEIGHT + 3;
    private record Row(String heading, EyeInsideConfigSchema.Field field, AbstractButtonWidget widget) {}

    private final Screen parent;
    private final String scopeKey;
    private final EyeInsideConfigSchema schema;
    private final Map<String, JsonElement> workingValues;
    private final List<Row> rows = new ArrayList<>();
    private final Map<String, String> edits = new HashMap<>();
    private ButtonWidget doneButton;
    private int offset, capacity;
    private String error = "";

    public EyeInsideConfigScreen(Screen parent, String scopeKey, EyeInsideConfigSchema schema) {
        super(new LiteralText(tr("title", scopeKey.startsWith("environment:")
                ? SettingsText.translated("env." + scopeKey.substring("environment:".length()), schema.title)
                : schema.title)));
        this.parent = parent;
        this.scopeKey = scopeKey;
        this.schema = schema;
        this.workingValues = new LinkedHashMap<>(
                EyeInsideSettings.loadValues(scopeKey, schema));
    }

    @Override
    protected void init() {
        rows.clear();
        setFocused(null);
        capacity = Math.max(1, (height - 44 - TOP + STRIDE - HEIGHT) / STRIDE);
        for (var section : schema.sections) {
            if (!section.fields.isEmpty() && !section.title.isEmpty()) {
                rows.add(new Row(local("section." + section.id, section.title), null, null));
            }
            for (var field : section.fields) rows.add(new Row(null, field, widget(field)));
        }
        int left = width / 2 - 155, footer = height - 29;
        doneButton = addButton(new ButtonWidget(left, footer, 85, HEIGHT, ScreenTexts.DONE, b -> saveAndClose()));
        addButton(new ButtonWidget(left + 90, footer, 130, HEIGHT,
                new LiteralText(tr("defaults")), b -> resetDefaults()));
        addButton(new ButtonWidget(left + 225, footer, 85, HEIGHT, ScreenTexts.CANCEL, b -> onClose()));
        scroll(0);
        updateDoneState();
    }

    private String local(String id, String fallback) {
        return scopeKey.startsWith("environment:") ? SettingsText.translated("env." + id, fallback) : fallback;
    }

    private String label(EyeInsideConfigSchema.Field field) {
        return local(field.id, field.label);
    }

    private AbstractButtonWidget widget(EyeInsideConfigSchema.Field field) {
        int left = width / 2 - 155;
        return switch (field.type) {
            case BOOLEAN -> addButton(new ButtonWidget(left, TOP, 310, HEIGHT, booleanButtonText(field), b -> {
                workingValues.put(field.id, new JsonPrimitive(!currentBoolean(field)));
                b.setMessage(booleanButtonText(field));
            }));
            case ENUM -> addButton(new ButtonWidget(left, TOP, 310, HEIGHT, enumButtonText(field), b -> {
                workingValues.put(field.id, new JsonPrimitive(nextEnumOptionId(field)));
                b.setMessage(enumButtonText(field));
            }));
            case INT, FLOAT -> {
                var input = addButton(new TextFieldWidget(textRenderer, left + 170, TOP, 140, HEIGHT,
                        new LiteralText(label(field))));
                input.setMaxLength(32);
                input.setText(edits.getOrDefault(field.id, formatValue(field, workingValues.get(field.id))));
                input.setChangedListener(text -> {
                    edits.put(field.id, text);
                    updateDoneState();
                });
                yield input;
            }
        };
    }

    private void scroll(int amount) {
        offset = Math.max(0, Math.min(offset + amount, rows.size() - capacity));
        for (int i = 0; i < rows.size(); i++) {
            var widget = rows.get(i).widget;
            if (widget == null) continue;
            widget.y = TOP + (i - offset) * STRIDE;
            widget.visible = i >= offset && i < offset + capacity;
            if (widget instanceof TextFieldWidget input) {
                input.setVisible(widget.visible);
                if (!widget.visible) input.setSelected(false);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (rows.size() <= capacity || amount == 0) return false;
        scroll(amount > 0 ? -1 : 1);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            scroll((key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * Math.max(1, capacity - 1));
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        for (Row row : rows) {
            if (row.widget instanceof TextFieldWidget input && !input.isMouseOver(x, y)) input.setSelected(false);
        }
        return super.mouseClicked(x, y, button);
    }

    private JsonPrimitive number(EyeInsideConfigSchema.Field field, String text) {
        try {
            if (field.type == EyeInsideConfigSchema.FieldType.INT) {
                long v = Long.parseLong(text.trim());
                if ((field.min != null && v < field.min.longValue())
                        || (field.max != null && v > field.max.longValue())) return null;
                return new JsonPrimitive(v);
            }
            double v = Double.parseDouble(text.trim());
            if (!Double.isFinite(v) || ("WIDTH".equals(field.id) && v > 0 && v < 1)
                    || (field.min != null && v < field.min) || (field.max != null && v > field.max)) return null;
            return new JsonPrimitive(v);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private void updateDoneState() {
        error = "";
        for (Row row : rows) {
            if (!(row.widget instanceof TextFieldWidget input)) continue;
            var value = number(row.field, input.getText());
            input.setEditableColor(value == null ? 0xFF5555 : 0xE0E0E0);
            if (value != null) workingValues.put(row.field.id, value);
            else if (error.isEmpty()) error = tr("check", label(row.field));
        }
        doneButton.active = error.isEmpty();
    }

    private void resetDefaults() {
        edits.clear();
        for (var field : schema.allFields()) workingValues.put(field.id, field.defaultValue);
        init(client, width, height);
    }

    private void saveAndClose() {
        if (!doneButton.active) return;
        EyeInsideSettings.saveValues(scopeKey, schema, workingValues);
        if (scopeKey.startsWith("environment:")) EyeInsideRuntime.get().applyEnvironment();
        else EyeInsideRuntime.get().configure();
        onClose();
    }

    private boolean currentBoolean(EyeInsideConfigSchema.Field field) {
        JsonElement element = workingValues.get(field.id);
        return element != null && element.isJsonPrimitive()
                ? element.getAsBoolean()
                : field.defaultValue.getAsBoolean();
    }

    private Text booleanButtonText(EyeInsideConfigSchema.Field field) {
        return new LiteralText(label(field) + ": ")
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
        return new LiteralText(label(field) + ": ")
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

    @Override
    public void tick() {
        for (Row row : rows) {
            if (row.widget instanceof TextFieldWidget input && input.visible) input.tick();
        }
    }

    @Override
    public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
        renderBackground(matrices);
        drawCenteredText(matrices, textRenderer, title, width / 2, 12, -1);
        int left = width / 2 - 155;
        MutableText hint = null;
        for (int i = offset; i < Math.min(rows.size(), offset + capacity); i++) {
            Row row = rows.get(i);
            int y = TOP + (i - offset) * STRIDE;
            if (row.heading != null) {
                drawCenteredText(matrices, textRenderer, new LiteralText(row.heading), width / 2, y + 6, 0xFFAA00);
                continue;
            }
            if (row.widget instanceof TextFieldWidget) {
                String label = label(row.field);
                int indent = row.field.advanced ? textRenderer.getWidth("* ") : 0;
                if (indent > 0) drawStringWithShadow(matrices, textRenderer, "*", left, y + 6, 0xFFAA00);
                if (textRenderer.getWidth(label) > 165 - indent)
                    label = textRenderer.trimToWidth(label, 155 - indent) + "...";
                drawStringWithShadow(matrices, textRenderer, label, left + indent, y + 6, 0xFFFFFF);
            }
            if (mouseX >= left && mouseX < left + 310 && mouseY >= y && mouseY < y + HEIGHT) {
                hint = new LiteralText("");
                if (row.field.advanced) SettingsText.advanced(hint);
                hint.append(label(row.field)).append("\n").append(local(row.field.id + ".tip", row.field.tooltip));
            }
        }
        if (rows.size() > capacity) {
            int track = height - 44 - TOP;
            int thumb = Math.max(8, track * capacity / rows.size());
            int y = TOP + offset * (track - thumb) / (rows.size() - capacity);
            fill(matrices, left + 312, TOP, left + 315, TOP + track, 0xAA000000);
            fill(matrices, left + 312, y, left + 315, y + thumb, 0xFFBBBBBB);
        }
        if (!error.isEmpty()) drawCenteredText(matrices, textRenderer,
                new LiteralText(error), width / 2, height - 41, 0xFF7777);
        super.render(matrices, mouseX, mouseY, delta);
        if (hint != null) {
            int room = Math.max(width - mouseX - 18, mouseX - 22);
            renderTooltip(matrices, textRenderer.wrapLines(hint, Math.min(220, room)), mouseX, mouseY);
        }
    }

    @Override
    public void onClose() {
        this.client.openScreen(this.parent);
    }

    static {
        ON_OFF_MAP.put(false, new TranslatableText("options.off").formatted(Formatting.RED));
        ON_OFF_MAP.put(true, new TranslatableText("options.on").formatted(Formatting.GREEN));
    }
}
