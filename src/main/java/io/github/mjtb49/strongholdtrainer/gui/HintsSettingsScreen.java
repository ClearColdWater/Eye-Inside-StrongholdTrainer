package io.github.mjtb49.strongholdtrainer.gui;

import static io.github.mjtb49.strongholdtrainer.gui.SettingsText.tr;

import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.api.MinecraftServerAccessor;
import io.github.mjtb49.strongholdtrainer.eyeinside.Pipeline;
import io.github.mjtb49.strongholdtrainer.map.MapSettingsScreen;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableText;
import net.minecraft.util.Formatting;

import java.util.HashMap;

public class HintsSettingsScreen extends Screen {
    private static final OptionTracker.Option[] OPTIONS = {
            OptionTracker.Option.TRACE,
            OptionTracker.Option.DOOR_LABELS,
            OptionTracker.Option.GROUND_TRUTH,
            OptionTracker.Option.PREDICTED
    };
    private static final HashMap<Boolean, Text> ON_OFF_MAP = new HashMap<>();
    private static final OptionTracker.Option[] DETAILS = {
            OptionTracker.Option.EYE_STANDARD_ERROR, OptionTracker.Option.EYE_DOOR_ESS,
            OptionTracker.Option.EYE_EVIDENCE_ESS, OptionTracker.Option.EYE_SAMPLING_DETAILS
    };
    private final Screen parent;
    private final boolean details;

    public HintsSettingsScreen(Text title, Screen parent) {
        this(title, parent, false);
    }

    private HintsSettingsScreen(Text title, Screen parent, boolean details) {
        super(title);
        this.parent = parent;
        this.details = details;
    }

    @Override
    protected void init() {
        int y = Math.max(29, Math.min(this.height / 6, this.height - 188));
        for (OptionTracker.Option option : details ? DETAILS : OPTIONS) {
            this.addButton(new ButtonWidget(this.width / 2 - 100, y, 200, 20,
                    new LiteralText(SettingsText.label(option) + ": ")
                            .append(ON_OFF_MAP.get(OptionTracker.getBoolean(option))),
                    buttonWidget -> {
                        OptionTracker.setOption(option,
                                new JsonPrimitive(!OptionTracker.getBoolean(option)));
                        OptionTracker.writeOptions();
                        buttonWidget.setMessage(new LiteralText(SettingsText.label(option) + ": ")
                                .append(ON_OFF_MAP.get(OptionTracker.getBoolean(option))));
                        refreshRooms();
                    },
                    (button, matrices, mouseX, mouseY) -> this.renderTooltip(matrices,
                            textRenderer.wrapLines(new LiteralText(SettingsText.tooltip(option) + "\n"
                                    + tr("default", ON_OFF_MAP.get(option.defaultValue.getAsBoolean()).getString())), 200),
                            mouseX, mouseY)));
            y += 24;
        }
        if (!details) {
            y += 8;
            this.addButton(new ButtonWidget(this.width / 2 - 100, y, 200, 20,
                    new TranslatableText("strongholdtrainer.map.settings_link"),
                    button -> client.openScreen(new MapSettingsScreen(this)),
                    (b, matrices, mx, my) -> renderTooltip(matrices, textRenderer.wrapLines(
                            new TranslatableText("strongholdtrainer.map.settings.tip"), 160), mx, my)));
            y += 24;
        }
        if (!details && Pipeline.current() == Pipeline.EYE_INSIDE) {
            this.addButton(new ButtonWidget(this.width / 2 - 100, y, 200, 20,
                    new LiteralText(tr("details.button")), button -> client.openScreen(
                            new HintsSettingsScreen(new LiteralText(tr("details")), this, true)),
                    (b, matrices, mx, my) -> renderTooltip(matrices, textRenderer.wrapLines(
                            new LiteralText(tr("details.tip")), 155), mx, my)));
            y += 24;
        }
        this.addButton(new ButtonWidget(this.width / 2 - 100, y + 8, 200, 20,
                ScreenTexts.BACK,
                buttonWidget -> MinecraftClient.getInstance().openScreen(this.parent)));
    }

    private void refreshRooms() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getServer() != null) {
            ((MinecraftServerAccessor) client.getServer()).refreshRooms();
        }
    }

    @Override
    public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
        this.renderBackground(matrices);
        this.drawCenteredText(matrices, this.textRenderer, this.title, this.width / 2, 15, -1);
        super.render(matrices, mouseX, mouseY, delta);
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
