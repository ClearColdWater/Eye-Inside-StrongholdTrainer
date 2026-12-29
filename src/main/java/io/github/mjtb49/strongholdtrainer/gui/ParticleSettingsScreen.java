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
import net.minecraft.text.MutableText;
import net.minecraft.text.StringRenderable;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static io.github.mjtb49.strongholdtrainer.eyeinside.ParticleSettings.*;

/** The model and its core settings share a draft. Only Done on the model page commits it. */
final class ParticleSettingsScreen extends Screen {
    private enum Page { MODEL, CORE }
    private static final int TOP = 32, ROW_HEIGHT = 20, GAP = 3, GROUP_GAP = 12;

    private static final class Row {
        String heading;
        String lastText;
        boolean subgroup;
        Field field;
        TextFieldWidget input;
        ButtonWidget toggle;
        final List<AbstractButtonWidget> controls = new ArrayList<>();
        Supplier<String> tooltip;
        int top, y;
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
    private int left, nextTop, offset, lastOffset, visibleRows, viewportHeight;
    private int requestId, previewDelay;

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
        nextTop = 0;
        if (page == Page.MODEL) model();
        else {
            String group = "", subgroup = "";
            for (Field field : draft.core.fields) {
                if (!group.equals(field.group) || !subgroup.equals(field.subgroup)) beginGroup();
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
        // Scroll in whole rows. Leave the status line and footer outside the viewport.
        viewportHeight = Math.max(ROW_HEIGHT, height - 44 - TOP);
        lastOffset = 0;
        while (lastOffset < rows.size() - 1
                && contentHeight() - rows.get(lastOffset).top > viewportHeight) lastOffset++;
        int y = height - 29;
        done = addButton(new ButtonWidget(left, y, 85, 20, ScreenTexts.DONE,
                button -> save()));
        reset = addButton(new ButtonWidget(left + 90, y, 130, 20,
                new LiteralText("Reset to Defaults"), button -> resetPage()));
        addButton(new ButtonWidget(left + 225, y, 85, 20, ScreenTexts.CANCEL,
                button -> onClose()));
        update();
    }

    private int contentHeight() {
        return nextTop - GAP;
    }

    private void beginGroup() {
        if (!rows.isEmpty()) nextTop += GROUP_GAP - GAP;
    }

    private Row row() {
        Row row = new Row();
        row.top = nextTop;
        nextTop += ROW_HEIGHT + GAP;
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
                this::openCore).active = configurable;
        settings.tooltip = () -> missing ? draft.core.unavailableReason : configurable
                ? "Edit the settings saved for " + name + "."
                : name + " has no configurable settings.";
        draft.capabilities.coreErrors.forEach((id, error) -> {
            heading("Core warning: " + id, true);
            rows.get(rows.size() - 1).tooltip = () -> id + "\n" + error;
        });
        beginGroup();
        field(BUDGET);
        Row repetition = row();
        button(repetition, left, 310, new LiteralText("Repetition Mode: ")
                .append(new LiteralText(display(draft.mode())).formatted(Formatting.GRAY)), () -> {
                    if (!done.active) return;
                    draft.setMode(MODES.get((MODES.indexOf(draft.mode()) + 1) % MODES.size()));
                    rebuild();
                });
        repetition.tooltip = () -> modeDescription() + "\nDefault: Single";
        if ("single".equals(draft.mode())) {
            field(ANCESTORS);
        } else {
            if ("fixed".equals(draft.mode())) field(RUNS);
            Row sampling = row();
            sampling.toggle = button(sampling, left, 310, samplingLabel(), () -> {
                draft.setPaused(!draft.paused());
                sampling.toggle.setMessage(samplingLabel());
            });
            sampling.tooltip = () -> "Pausing lets the current run finish. Each new observation still gets one run."
                    + "\nResume to keep accumulating results. Applies when you click Done."
                    + "\nSampling starts active when you launch the game.";
        }
        beginGroup();
        field(THREADS);
        field(SEED);
    }

    private Text samplingLabel() {
        return new LiteralText("Sampling: ").append(new LiteralText(draft.paused() ? "Paused" : "Active")
                .formatted(draft.paused() ? Formatting.RED : Formatting.GREEN));
    }

    private String modeDescription() {
        switch (draft.mode()) {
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

    private MutableText fieldLabel(Field field, int width) {
        MutableText label = new LiteralText("");
        if (field.advanced) {
            label.append(new LiteralText("* ").formatted(Formatting.GOLD));
            width -= textRenderer.getWidth("* ");
        }
        return label.append(trim(field.label, width));
    }

    private Text choiceLabel(Field field) {
        JsonElement value = draft.value(scope(), field);
        if (value == null) return fieldLabel(field, 300);
        if ("enum".equals(field.type)) {
            return fieldLabel(field, 143).append(": ").append(new LiteralText(
                    trim(field.options.get(value.getAsString()), 143)).formatted(Formatting.GRAY));
        }
        boolean on = value.getAsBoolean();
        return fieldLabel(field, 260).append(": ")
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

    private Text tooltip(Field field) {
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
        MutableText text = new LiteralText("");
        if (field.advanced) {
            text.append(new LiteralText("Advanced Setting\n").formatted(Formatting.GOLD));
            text.append(new LiteralText("Do not change unless you know what you are doing.\n\n")
                    .formatted(Formatting.RED));
        }
        return text.append(tip.toString());
    }

    private static String formatted(JsonElement value) {
        if (value.getAsJsonPrimitive().isBoolean()) return value.getAsBoolean() ? "ON" : "OFF";
        return value.getAsString();
    }

    private void update() {
        if (done == null) return;
        done.active = !reloading;
        reset.active = !reloading;
        offset = Math.max(0, Math.min(offset, lastOffset));
        int start = rows.isEmpty() ? 0 : rows.get(offset).top;
        visibleRows = 0;
        for (Row row : rows) {
            row.y = TOP + row.top - start;
            row.visible = row.y >= TOP && row.y + ROW_HEIGHT <= TOP + viewportHeight;
            if (row.visible) visibleRows++;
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

    private void openCore() {
        if (!done.active) return;
        backup = draft;
        draft = backup.copy(backup.capabilities);
        page = Page.CORE;
        offset = 0;
        message = "";
        preview = null;
        rebuild();
        requestPreview();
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
            draft = draft.copy(caps);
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
        if (lastOffset == 0 || amount == 0) return false;
        offset += amount > 0 ? -1 : 1;
        update();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            offset += (key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * Math.max(1, visibleRows - 1);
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
                draft = draft.copy(latest);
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
                trim(draft.core.name, width - 80) + " Settings");
        drawCenteredText(matrices, textRenderer, heading, width / 2, 12, 0xFFFFFF);
        Text hint = null;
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
                textRenderer.drawWithShadow(matrices, fieldLabel(row.field, 150), left,
                        row.y + 6, enabled(row.field) ? 0xFFFFFF : 0x888888);
            }
            if (mouseX >= left && mouseX < left + 310
                    && mouseY >= row.y && mouseY < row.y + ROW_HEIGHT) {
                if (row.field != null) {
                    hint = tooltip(row.field);
                } else if (page == Page.MODEL && row == rows.get(0) && mouseX >= left + 248) {
                    hint = new LiteralText("Reload installed filter cores and restart sampling for the current observation.");
                } else if (row.tooltip != null) {
                    hint = new LiteralText(row.tooltip.get());
                }
            }
        }
        if (lastOffset > 0) {
            int track = viewportHeight;
            int thumb = Math.max(8, track * viewportHeight / contentHeight());
            int y = TOP + offset * (track - thumb) / lastOffset;
            fill(matrices, left + 312, TOP, left + 315, TOP + track, 0xAA000000);
            fill(matrices, left + 312, y, left + 315, y + thumb, 0xFFBBBBBB);
        }
        if (!issue.isEmpty()) drawCenteredText(matrices, textRenderer,
                new LiteralText(trim(issue, 310)), width / 2, height - 41, 0xFF7777);
        super.render(matrices, mouseX, mouseY, delta);
        if (reset.isMouseOver(mouseX, mouseY)) {
            hint = new LiteralText(page == Page.MODEL
                    ? "Reset all sampling settings on this page, including Threads and Sampler Seed. Keep the selected core and its settings."
                    : "Restore defaults for this core only.");
        }
        if (hint != null) {
            // Vanilla places the text 12 px to the right or 16 px to the left of the pointer.
            int room = Math.max(width - mouseX - 18, mouseX - 22);
            List<StringRenderable> lines = textRenderer.wrapLines(hint, Math.min(225, room));
            int anchor = mouseX;
            if (lines.size() * 10 + 12 > height) {
                // On short screens use the full width to keep the warning and defaults together.
                anchor = 0;
                lines = textRenderer.wrapLines(hint, width - 24);
            }
            renderTooltip(matrices, lines, anchor, mouseY);
        }
    }
}
