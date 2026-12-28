package io.github.mjtb49.strongholdtrainer.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendCapabilities;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendCapabilities.FilterCore;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSettings;
import io.github.mjtb49.strongholdtrainer.eyeinside.ParticleSettings;
import io.github.mjtb49.strongholdtrainer.eyeinside.ParticleSettings.Field;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.gui.widget.AbstractButtonWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static io.github.mjtb49.strongholdtrainer.eyeinside.ParticleSettings.*;

/** Model and subpages share a draft. Only Done on the model page commits it. */
final class ParticleSettingsScreen extends Screen {
    private enum Page { MODEL, SHARED, CORE }
    private static final int TOP = 32, STEP = 23;

    private static final class Row {
        String heading;
        String lastText;
        boolean subgroup;
        Field field;
        TextFieldWidget input;
        ButtonWidget toggle;
        final List<AbstractButtonWidget> controls = new ArrayList<>();
        Supplier<String> tooltip;
        int y;
        boolean visible, invalid;
    }

    private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private ParticleSettings draft, backup;
    private Page page = Page.MODEL;
    private ButtonWidget done, reset;
    private JsonObject preview;
    private TextFieldWidget selectAfterClick;
    private String message = "";
    private boolean reloading;
    private int left, offset, capacity, requestId, previewDelay;

    ParticleSettingsScreen(Screen parent, BackendCapabilities capabilities) {
        super(new LiteralText("Eye Belief Particle Filter Settings"));
        this.parent = parent;
        this.draft = EyeInsideSettings.loadParticles(capabilities);
    }

    @Override
    protected void init() {
        rows.clear();
        setFocused(null);
        left = width / 2 - 155;
        capacity = Math.max(1, (height - 44 - TOP + STEP - 20) / STEP);
        if (page == Page.MODEL) model();
        else if (page == Page.SHARED) {
            field(THREADS);
            field(SEED);
        } else {
            String group = "", subgroup = "";
            for (Field field : draft.core.fields) {
                if (!group.equals(field.group)) {
                    group = field.group;
                    subgroup = "";
                    if (!group.isEmpty()) heading(group, false);
                }
                if (!subgroup.equals(field.subgroup)) {
                    subgroup = field.subgroup;
                    if (!subgroup.isEmpty()) heading(subgroup, true);
                }
                field(field);
            }
        }
        int y = height - 29;
        done = addButton(new ButtonWidget(left, y, 85, 20, ScreenTexts.DONE,
                button -> save()));
        reset = addButton(new ButtonWidget(left + 90, y, 130, 20,
                new LiteralText("Reset to Defaults"), button -> resetPage()));
        addButton(new ButtonWidget(left + 225, y, 85, 20, ScreenTexts.CANCEL,
                button -> onClose()));
        update();
    }

    private Row row() {
        Row row = new Row();
        rows.add(row);
        return row;
    }

    private void heading(String title, boolean subgroup) {
        Row row = row();
        row.heading = title;
        row.subgroup = subgroup;
    }

    private ButtonWidget button(Row row, int x, int w, Text label, Runnable action) {
        ButtonWidget button = addButton(new ButtonWidget(x, TOP, w, 20, label, b -> action.run()));
        row.controls.add(button);
        return button;
    }

    private static String display(String mode) {
        return Character.toUpperCase(mode.charAt(0)) + mode.substring(1);
    }

    private void model() {
        Row core = row();
        String name = draft.core.name;
        boolean missing = draft.core.unavailableReason != null;
        List<FilterCore> cores = draft.capabilities.cores;
        ButtonWidget selector = button(core, left, 244, new LiteralText("Particle Filter Core: ")
                .append(new LiteralText(trim(name, 134)).formatted(missing ? Formatting.RED : Formatting.GRAY)), () -> {
                    if (!done.active) return;
                    draft.core = cores.get((cores.indexOf(draft.core) + 1) % cores.size());
                    rebuild();
                });
        selector.active = cores.size() > (missing ? 0 : 1);
        core.tooltip = () -> draft.core.versionedName()
                + (missing ? "\n" + draft.core.unavailableReason : "")
                + "\nSwitching cores keeps the budget and repetition settings."
                + "\nDefault: " + draft.capabilities.defaultCore.name;
        button(core, left + 248, 62, new LiteralText(reloading ? "..." : "Reload"),
                this::reload);
        Row settings = row();
        boolean configurable = !draft.core.fields.isEmpty();
        button(settings, left, 310, new LiteralText(missing ? "Core unavailable" : trim(name, 222) + " Settings..."),
                () -> open(Page.CORE)).active = configurable;
        settings.tooltip = () -> missing ? draft.core.unavailableReason : configurable
                ? "Edit the settings saved for " + name + "."
                : name + " has no configurable settings.";
        draft.capabilities.coreErrors.forEach((id, error) -> {
            heading("Core warning: " + id, true);
            rows.get(rows.size() - 1).tooltip = () -> id + "\n" + error;
        });
        field(BUDGET);
        Row repetition = row();
        button(repetition, left, 310, new LiteralText("Repetition Mode: ")
                .append(new LiteralText(display(draft.mode)).formatted(Formatting.GRAY)), () -> {
                    if (!done.active) return;
                    draft.mode = MODES.get((MODES.indexOf(draft.mode) + 1) % MODES.size());
                    rebuild();
                });
        repetition.tooltip = () -> modeDescription() + "\nDefault: Single";
        if ("fixed".equals(draft.mode)) field(RUNS);
        if ("single".equals(draft.mode)) field(ANCESTORS);
        Row shared = row();
        button(shared, left, 310, new LiteralText("Shared Settings..."), () -> open(Page.SHARED));
        shared.tooltip = () -> "Set the thread count and sampler seed for all cores.";
    }

    private String modeDescription() {
        switch (draft.mode) {
            case "fixed": return "Run up to the selected count for each observation. Pausing stops additional runs.";
            case "continuous": return "Keep sampling until paused. Each new observation still gets one run while paused.";
            default: return "Run once for each new observation.";
        }
    }

    private FilterCore scope() {
        return page == Page.CORE ? draft.core : null;
    }

    private Field condition(Field field) {
        if (field.condition.isEmpty()) return null;
        for (Field other : draft.core.fields) {
            if (field.condition.equals(other.key)) return other;
        }
        return null;
    }

    private boolean enabled(Field field) {
        Field dependency = condition(field);
        if (dependency == null) return true;
        JsonElement value = draft.value(scope(), dependency);
        if (value == null) value = automatic(dependency);
        return value == null || value.getAsDouble() > 0;
    }

    private JsonElement automatic(Field field) {
        if (field == THREADS) return new JsonPrimitive(draft.capabilities.threads);
        if (preview == null) return null;
        JsonElement choice = preview.getAsJsonObject("values").get(field.key);
        return field.valid(choice) ? choice : null;
    }

    private void field(Field field) {
        Row row = row();
        row.field = field;
        row.tooltip = () -> tooltip(field);
        FilterCore target = scope();
        JsonElement current = draft.value(target, field);
        if ("bool".equals(field.type) || "enum".equals(field.type)) {
            button(row, left, 310, choiceLabel(field), () -> {
                JsonElement v = draft.value(target, field);
                if ("enum".equals(field.type)) {
                    List<String> ids = new ArrayList<>(field.options.keySet());
                    int next = (ids.indexOf(v.getAsString()) + 1) % ids.size();
                    draft.set(target, field, new JsonPrimitive(ids.get(next)));
                } else if (v != null) {
                    draft.set(target, field, new JsonPrimitive(!v.getAsBoolean()));
                }
                schedulePreview();
                update();
            });
        } else {
            int x = left + 157;
            TextFieldWidget input = new TextFieldWidget(textRenderer, x, TOP,
                    field.dynamic ? 85 : 153, 20, new LiteralText(field.label));
            input.setMaxLength(32);
            if (current != null) input.setText(current.getAsString());
            row.lastText = input.getText();
            input.setChangedListener(text -> {
                // In 1.16.1 cursor movement also fires the changed listener.
                // Selecting an inherited value must not pin it to this version.
                if (row.lastText.equals(text)) return;
                row.lastText = text;
                JsonElement value = field.number(text);
                row.invalid = value == null;
                if (value != null) {
                    draft.set(target, field, value);
                    if (target != null && !field.dynamic) schedulePreview();
                }
                input.setEditableColor(row.invalid ? 0xFF5555 : 0xE0E0E0);
                update();
            });
            row.controls.add(addButton(input));
            row.input = input;
        }
        if (field.dynamic) {
            row.toggle = button(row, left + 246, 64, new LiteralText("Auto"), () -> toggle(row));
        }
    }

    private Text choiceLabel(Field field) {
        JsonElement value = draft.value(scope(), field);
        if (value == null) return new LiteralText(field.label);
        if ("enum".equals(field.type)) {
            return new LiteralText(trim(field.label, 143) + ": ").append(new LiteralText(
                    trim(field.options.get(value.getAsString()), 143)).formatted(Formatting.GRAY));
        }
        boolean on = value.getAsBoolean();
        return new LiteralText(trim(field.label, 260) + ": ")
                .append(new LiteralText(on ? "ON" : "OFF").formatted(on ? Formatting.GREEN : Formatting.RED));
    }

    private void toggle(Row row) {
        Field f = row.field;
        boolean manual = draft.inherited(scope(), f) && !row.invalid;
        JsonElement value = null;
        if (manual) {
            value = draft.lastManual(scope(), f);
            if (value == null) value = automatic(f);
        }
        if (!manual || value != null) draft.set(scope(), f, value);
        row.invalid = false;
        if (row.input != null) {
            if (manual) {
                // The preview may still be pending. An empty manual field requires user input.
                row.input.setText(value == null ? "" : value.getAsString());
                row.invalid = value == null;
                row.input.setSelected(true);
                setFocused(row.input);
                selectAfterClick = row.input;
                row.input.setCursorToEnd();
                row.input.setSelectionEnd(0);
            } else row.input.setSelected(false);
        }
        update();
    }

    private String tooltip(Field field) {
        StringBuilder tip = new StringBuilder(field.description);
        if (!enabled(field)) {
            tip.append("\nInactive while ").append(condition(field).label).append(" is 0.");
        }
        if (field.dynamic) {
            if (!field.rule.isEmpty()) tip.append("\n").append(field.rule);
            JsonElement choice = automatic(field);
            if (choice != null) {
                if (field == THREADS) {
                    tip.append("\nThis device reports ").append(choice.getAsString()).append(" logical processors.");
                } else {
                    tip.append("\nAt ").append(draft.value(null, BUDGET).getAsString())
                            .append(" s with ").append(preview.get("observed_nodes").getAsInt())
                            .append(" nodes, Auto selects ").append(formatted(choice)).append(".");
                }
            }
            tip.append("\nDefault: Auto");
        } else {
            tip.append("\nDefault: ").append("enum".equals(field.type)
                    ? field.options.get(field.initial.getAsString()) : formatted(field.initial));
            if (field == BUDGET) tip.append(" s");
            if (field == ANCESTORS) tip.append(" (off)");
            if (page == Page.CORE && draft.inherited(scope(), field)) tip.append(" (in use)");
        }
        return tip.toString();
    }

    private static String formatted(JsonElement value) {
        if (value.getAsJsonPrimitive().isBoolean()) return value.getAsBoolean() ? "ON" : "OFF";
        return value.getAsString();
    }

    private void update() {
        if (done == null) return;
        done.active = !reloading;
        reset.active = !reloading;
        offset = Math.max(0, Math.min(offset, rows.size() - capacity));
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            row.y = TOP + (i - offset) * STEP;
            row.visible = i >= offset && i < offset + capacity;
            for (AbstractButtonWidget widget : row.controls) {
                widget.visible = row.visible;
                widget.y = row.y;
                if (reloading) widget.active = false;
            }
            if (row.field == null) continue;
            Field field = row.field;
            boolean editable = !reloading && enabled(field);
            boolean auto = field.dynamic && draft.inherited(scope(), field) && !row.invalid;
            if (row.invalid && editable) done.active = false;
            AbstractButtonWidget editor = row.controls.get(0);
            editor.active = editable && !auto;
            if (row.input != null) {
                row.input.setVisible(row.visible && !auto);
                row.input.setEditable(editable && !auto);
                if (!editor.active || !row.visible) row.input.setSelected(false);
            } else editor.setMessage(choiceLabel(field));
            if (row.toggle != null) {
                boolean wide = auto && row.input != null;
                row.toggle.x = left + (wide ? 157 : 246);
                row.toggle.setWidth(wide ? 153 : 64);
                row.toggle.setMessage(new LiteralText(auto ? "Auto" : "Manual"));
                row.toggle.active = editable;
            }
        }
    }

    private void rebuild() {
        init(client, width, height);
    }

    private void open(Page target) {
        if (!done.active) return;
        backup = draft;
        draft = new ParticleSettings(backup.capabilities, backup.snapshot());
        page = target;
        offset = 0;
        message = "";
        preview = null;
        rebuild();
        if (page == Page.CORE) requestPreview();
    }

    private void schedulePreview() {
        // A core may derive Auto values from its other settings. Coalesce
        // keystrokes and discard replies for superseded drafts.
        requestId++;
        previewDelay = 5;
        preview = null;
    }

    private void requestPreview() {
        previewDelay = 0;
        if (draft.core.fields.stream().noneMatch(field -> field.dynamic)) return;
        int request = ++requestId;
        EyeInsideRuntime.get().preview(draft.preview(), result -> {
            if (request != requestId || page != Page.CORE) return;
            message = "";
            preview = result;
            update();
        }, error -> {
            if (request == requestId && page == Page.CORE) {
                message = "not_available".equals(error.wireCode)
                        ? "Core failed to load. Return to Model Settings."
                        : "Auto preview unavailable. The core will choose at run time.";
            }
        });
    }

    private void reload() {
        if (!done.active || reloading) return;
        reloading = true;
        message = "";
        rebuild();
        EyeInsideRuntime.get().reloadCores(caps -> {
            if (client.currentScreen != this) return;
            draft = new ParticleSettings(caps, draft.snapshot());
            reloading = false;
            rebuild();
        }, error -> {
            if (client.currentScreen != this) return;
            reloading = false;
            message = "Reload failed: " + error.getMessage();
            rebuild();
        });
    }

    private void resetPage() {
        if (page == Page.MODEL) draft.resetModel();
        else if (page == Page.SHARED) draft.resetShared();
        else draft.resetCore();
        message = "";
        rebuild();
        if (page == Page.CORE) requestPreview();
    }

    private void save() {
        if (!done.active) return;
        if (page == Page.MODEL) {
            EyeInsideSettings.saveParticles(draft);
            client.openScreen(parent);
        } else {
            backup = draft;
            onClose();
        }
    }

    @Override
    public void onClose() {
        requestId++;
        previewDelay = 0;
        if (page == Page.MODEL) {
            client.openScreen(parent);
            return;
        }
        draft = backup;
        backup = null;
        page = Page.MODEL;
        offset = 0;
        message = "";
        rebuild();
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        selectAfterClick = null;
        for (Row row : rows) {
            if (row.input != null && !row.input.isMouseOver(x, y)) row.input.setSelected(false);
        }
        boolean handled = super.mouseClicked(x, y, button);
        // ParentElement sets focus to the button after its action has run.
        if (selectAfterClick != null) setFocused(selectAfterClick);
        return handled;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (rows.size() <= capacity || amount == 0) return false;
        offset += amount > 0 ? -1 : 1;
        update();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            offset += (key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * Math.max(1, capacity - 1);
            update();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void tick() {
        if (page == Page.MODEL) {
            BackendCapabilities latest = EyeInsideRuntime.get().getCapabilities();
            if (reloading && latest == null) {
                reloading = false;
                message = "Backend unavailable. Return to Options to retry.";
                rebuild();
            } else if (!reloading && latest != null && latest != draft.capabilities) {
                draft = new ParticleSettings(latest, draft.snapshot());
                rebuild();
            }
        }
        if (page == Page.CORE && previewDelay > 0 && --previewDelay == 0) requestPreview();
        for (Row row : rows) {
            if (row.input != null && row.input.visible) row.input.tick();
        }
    }

    private String trim(String value, int limit) {
        return textRenderer.getWidth(value) > limit ? textRenderer.trimToWidth(value, limit - 10) + "..." : value;
    }

    @Override
    public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
        renderBackground(matrices);
        Text heading = page == Page.MODEL ? title : new LiteralText(
                page == Page.SHARED ? "Shared Settings" : trim(draft.core.name, width - 80) + " Settings");
        drawCenteredText(matrices, textRenderer, heading, width / 2, 12, 0xFFFFFF);
        String hint = null;
        String issue = message;
        if (page == Page.MODEL && issue.isEmpty() && draft.core.unavailableReason != null) {
            issue = draft.capabilities.cores.isEmpty()
                    ? "No cores available. Repair the installation or reload."
                    : "Core unavailable. Select another core or reload.";
        }
        for (Row row : rows) {
            if (row.invalid && enabled(row.field)) issue = "Check " + row.field.label + ".";
            if (!row.visible) continue;
            if (row.heading != null) {
                if (row.subgroup) {
                    drawStringWithShadow(matrices, textRenderer, trim(row.heading, 308), left, row.y + 6, 0xCCCCCC);
                } else {
                    drawCenteredText(matrices, textRenderer, new LiteralText(trim(row.heading, 308)),
                            width / 2, row.y + 6, 0xFFAA00);
                }
            }
            if (row.input != null) {
                drawStringWithShadow(matrices, textRenderer, trim(row.field.label, 150), left,
                        row.y + 6, enabled(row.field) ? 0xFFFFFF : 0x888888);
            }
            if (row.tooltip != null && mouseX >= left && mouseX < left + 310
                    && mouseY >= row.y && mouseY < row.y + 20) {
                hint = row.tooltip.get();
                if (page == Page.MODEL && row == rows.get(0) && mouseX >= left + 248) {
                    hint = "Reload installed filter cores and restart sampling for the current observation.";
                }
            }
        }
        if (rows.size() > capacity) {
            int track = capacity * STEP - 3;
            int thumb = Math.max(8, track * capacity / rows.size());
            int y = TOP + offset * (track - thumb) / (rows.size() - capacity);
            fill(matrices, left + 312, TOP, left + 315, TOP + track, 0xAA000000);
            fill(matrices, left + 312, y, left + 315, y + thumb, 0xFFBBBBBB);
        }
        if (!issue.isEmpty()) drawCenteredText(matrices, textRenderer,
                new LiteralText(trim(issue, 310)), width / 2, height - 41, 0xFF7777);
        super.render(matrices, mouseX, mouseY, delta);
        if (reset.isMouseOver(mouseX, mouseY)) {
            hint = page == Page.MODEL
                    ? "Reset the budget, repetition mode, run count and ancestor threshold. Keep the chosen core."
                    : "Restore defaults on this page only.";
        }
        if (hint != null) {
            renderTooltip(matrices, textRenderer.wrapLines(new LiteralText(hint),
                    Math.min(225, width - 42)), mouseX, mouseY);
        }
    }
}
