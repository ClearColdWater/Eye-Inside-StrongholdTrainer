package io.github.mjtb49.strongholdtrainer.gui;

import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.StrongholdTrainer;
import io.github.mjtb49.strongholdtrainer.api.MinecraftServerAccessor;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendCapabilities;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendState;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendStatus;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSettings;
import io.github.mjtb49.strongholdtrainer.eyeinside.Pipeline;
import io.github.mjtb49.strongholdtrainer.eyeinside.RuntimeInstaller;
import io.github.mjtb49.strongholdtrainer.ml.StrongholdMachineLearning;
import io.github.mjtb49.strongholdtrainer.ml.model.StrongholdModel;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class STOptionsScreen extends Screen {

    private static final OptionTracker.Option[] OPTIONS = {
            OptionTracker.Option.ALLOW_SCUFFED,
            OptionTracker.Option.CUSTOM_INVENTORY,
            OptionTracker.Option.FILL_PORTAL,
            OptionTracker.Option.PRE19_MODE,
            OptionTracker.Option.ALLOW_WORMHOLES
    };
    private final Screen parent;
    private final boolean bundled = RuntimeInstaller.hasBundle();
    private String selectedModel;
    private ButtonWidget pipelineButton;
    private ButtonWidget nativeModelButton;
    private ButtonWidget eyeInsideEnvironmentButton;
    private ButtonWidget eyeInsideModelButton;
    private ButtonWidget eyeInsideEnvironmentSettingsButton;
    private ButtonWidget eyeInsideModelSettingsButton;
    private ButtonWidget hintsButton;
    private ButtonWidget hintsSettingsButton;
    private ButtonWidget resetRunButton;
    private ButtonWidget pauseButton;
    private ButtonWidget retryButton;
    private ButtonWidget repairButton;
    private int statusY;

    public STOptionsScreen(Text title, Screen parent) {
        super(title);
        this.parent = parent;
    }

    private static final HashMap<Boolean, Text> ON_OFF_MAP = new HashMap<>();
    @Override
    protected void init() {
        int step = Math.min(24, Math.max(20, (height - 40) / 9));
        int pipelineY = Math.max(32, Math.min(this.height / 6 - 4, height - step * 9 - 4));
        statusY = pipelineY - 13;
        int installationY = pipelineY + step;
        int modelY = installationY + step;
        int settingsY = modelY + step;
        int hintsY = settingsY + step;
        int optionsY = hintsY + step;
        int optionRows = (OPTIONS.length + 1) / 2;
        int resetY = optionsY + optionRows * step;
        selectedModel = OptionTracker.getString(OptionTracker.Option.MODEL);

        pipelineButton = new ButtonWidget(this.width / 2 - 155, pipelineY, 310, 20,
                new LiteralText("ML Pipeline: " + Pipeline.current().displayName),
                button -> {
                    Pipeline next = Pipeline.current().next();
                    OptionTracker.setOption(OptionTracker.Option.PIPELINE,
                            new JsonPrimitive(next.id));
                    OptionTracker.writeOptions();
                    EyeInsideRuntime.get().onPipelineChanged(next);
                    refreshPipelineWidgets();
                },
                (button, matrices, mouseX, mouseY) -> {
                    String text = StrongholdTrainer.ML_DISABLED
                            ? "Native models are unavailable on this system. Eye Belief, timing and route statistics remain available."
                            : Pipeline.current() == Pipeline.NATIVE
                            ? "Use StrongholdTrainer's built-in models."
                            : "Use the Eye Inside Python backend.";
                    this.renderTooltip(matrices,
                            textRenderer.wrapLines(new LiteralText(text), 256),
                            mouseX, mouseY);
                });
        pipelineButton.active = !StrongholdTrainer.ML_DISABLED;
        this.addButton(pipelineButton);

        EyeInsideRuntime runtime = EyeInsideRuntime.get();
        retryButton = addButton(new ButtonWidget(width / 2 - 155, installationY, 75, 20,
                new LiteralText("Retry"), button -> runtime.restart(false),
                (button, matrices, mouseX, mouseY) -> renderEyeInsideTooltip(matrices, mouseX, mouseY)));
        repairButton = addButton(new ButtonWidget(width / 2 - 75, installationY, 150, 20,
                new LiteralText("Repair Installation"), button -> runtime.restart(true),
                (button, matrices, mouseX, mouseY) -> renderTooltip(matrices,
                        textRenderer.wrapLines(new LiteralText(bundled
                                ? "Reinstall the runtime and bundled cores from this JAR. Keep your settings and custom cores."
                                : "This development JAR has no bundled runtime."), 220), mouseX, mouseY)));
        addButton(new ButtonWidget(width / 2 + 80, installationY, 75, 20,
                new LiteralText("Open Logs"), button -> openLogs(),
                (button, matrices, mouseX, mouseY) -> renderTooltip(matrices,
                        textRenderer.wrapLines(new LiteralText(runtime.getRoot().resolve("logs").toString()), 220),
                        mouseX, mouseY)));

        nativeModelButton = new ButtonWidget(this.width / 2 - 155, modelY, 310, 20,
                new LiteralText("Loaded Model: " + selectedModel),
                buttonWidget -> {
                    List<String> ids = StrongholdMachineLearning.MODEL_REGISTRY.getRegisteredIdentifiers();
                    int index = ids.indexOf(selectedModel);
                    if (index + 1 >= ids.size()) {
                        index = 0;
                    } else {
                        index++;
                    }
                    selectedModel = ids.get(index);
                    OptionTracker.setOption(OptionTracker.Option.MODEL,
                            new JsonPrimitive(selectedModel));
                    StrongholdMachineLearning.MODEL_REGISTRY.setActiveModel(selectedModel);
                    if (client != null && client.getServer() != null) {
                        ((MinecraftServerAccessor) client.getServer()).refreshRooms();
                    }
                    buttonWidget.setMessage(new LiteralText("Loaded Model: " + selectedModel));
                },
                (button, matrices, mouseX, mouseY) -> {
                    StrongholdModel model =
                            StrongholdMachineLearning.MODEL_REGISTRY.getModel(selectedModel);
                    this.renderTooltip(matrices,
                            textRenderer.wrapLines(new LiteralText(OptionTracker.Option.MODEL.tooltip)
                                    .append(new LiteralText("\n" + selectedModel + " by: "
                                            + model.getCreator()).formatted(Formatting.GOLD)), 256),
                            mouseX, mouseY);
                });
        this.addButton(nativeModelButton);

        eyeInsideEnvironmentButton = new ButtonWidget(this.width / 2 - 155, modelY, 150, 20,
                new LiteralText("Environment: "), button -> cycleEnvironment(),
                (button, matrices, mouseX, mouseY) ->
                        renderEyeInsideTooltip(matrices, mouseX, mouseY));
        eyeInsideModelButton = new ButtonWidget(this.width / 2 + 5, modelY, 150, 20,
                new LiteralText("Model: "), button -> cycleEyeBeliefModel(),
                (button, matrices, mouseX, mouseY) ->
                        renderEyeInsideTooltip(matrices, mouseX, mouseY));
        this.addButton(eyeInsideEnvironmentButton);
        this.addButton(eyeInsideModelButton);

        eyeInsideEnvironmentSettingsButton = new ButtonWidget(
                this.width / 2 - 155, settingsY, 150, 20,
                new LiteralText("Environment Settings..."),
                button -> openEnvironmentSettings(),
                (button, matrices, mouseX, mouseY) ->
                        renderEnvironmentSettingsTooltip(matrices, mouseX, mouseY));
        eyeInsideEnvironmentSettingsButton.active = false;
        eyeInsideModelSettingsButton = new ButtonWidget(
                this.width / 2 + 5, settingsY, 150, 20,
                new LiteralText("Model Settings..."),
                button -> openModelSettings(),
                (button, matrices, mouseX, mouseY) ->
                        renderModelSettingsTooltip(matrices, mouseX, mouseY));
        eyeInsideModelSettingsButton.active = false;
        this.addButton(eyeInsideEnvironmentSettingsButton);
        this.addButton(eyeInsideModelSettingsButton);

        hintsButton = new ButtonWidget(this.width / 2 - 155, hintsY, 150, 20,
                new LiteralText("Hints: ")
                        .append(ON_OFF_MAP.get(OptionTracker.getBoolean(OptionTracker.Option.HINTS))),
                buttonWidget -> {
                    OptionTracker.setOption(OptionTracker.Option.HINTS,
                            new JsonPrimitive(!OptionTracker.getBoolean(OptionTracker.Option.HINTS)));
                    OptionTracker.writeOptions();
                    buttonWidget.setMessage(new LiteralText("Hints: ")
                            .append(ON_OFF_MAP.get(OptionTracker.getBoolean(OptionTracker.Option.HINTS))));
                    refreshRooms();
                },
                (button, matrices, mouseX, mouseY) -> this.renderTooltip(matrices,
                        textRenderer.wrapLines(new LiteralText(OptionTracker.Option.HINTS.tooltip), 128),
                        mouseX, mouseY));
        hintsSettingsButton = new ButtonWidget(this.width / 2 + 5, hintsY, 150, 20,
                new LiteralText("Hints Settings..."),
                button -> MinecraftClient.getInstance().openScreen(
                        new HintsSettingsScreen(new LiteralText("Hints Settings"), this)),
                (button, matrices, mouseX, mouseY) -> this.renderTooltip(matrices,
                        textRenderer.wrapLines(new LiteralText(
                                "Configure player trace, door labels, ground truth and predicted."), 128),
                        mouseX, mouseY));
        this.addButton(hintsButton);
        this.addButton(hintsSettingsButton);

        int y = optionsY - step;
        boolean row = false;
        for (OptionTracker.Option option : OPTIONS) {
            ButtonWidget widget = new ButtonWidget((this.width / 2) - (row ? -5 : 155),
                    y += row ? 0 : step,
                    150,
                    20,
                    new LiteralText(option.label + ": ")
                            .append(ON_OFF_MAP.get(OptionTracker.getBoolean(option))),
                    buttonWidget -> {
                        OptionTracker.setOption(option,
                                new JsonPrimitive(!OptionTracker.getBoolean(option)));
                        OptionTracker.writeOptions();
                        buttonWidget.setMessage(new LiteralText(option.label + ": ")
                                .append(ON_OFF_MAP.get(OptionTracker.getBoolean(option))));
                        refreshRooms();
                    },
                    (button, matrices, mouseX, mouseY) -> this.renderTooltip(matrices,
                            textRenderer.wrapLines(new LiteralText(option.tooltip), 128),
                            mouseX, mouseY));
            this.addButton(widget);
            row = !row;
        }

        pauseButton = new ButtonWidget(this.width / 2 + 5, y, 150, 20,
                new LiteralText("Pause Sampling"), button -> {
                    EyeInsideSettings.togglePause();
                    refreshPipelineWidgets();
                }, (button, matrices, mouseX, mouseY) -> renderTooltip(matrices,
                        textRenderer.wrapLines(new LiteralText("single".equals(EyeInsideSettings.repetitionMode())
                                ? "Choose Fixed or Continuous to enable pausing."
                                : EyeInsideSettings.paused() ? "Resume repetitions for the current observation."
                                : OptionTracker.Option.EYE_PAUSED.tooltip), 220), mouseX, mouseY));
        this.addButton(pauseButton);
        resetRunButton = new ButtonWidget(this.width / 2 - 155, resetY, 230, 20,
                new LiteralText("Reset Run to Stronghold Entrance"),
                buttonWidget -> {
                    if (client != null && client.getServer() != null) {
                        client.getServer().execute(() ->
                                ((MinecraftServerAccessor) client.getServer()).resetCurrentStronghold());
                        client.openScreen(null);
                    }
                },
                (button, matrices, mouseX, mouseY) -> {
                    String text = canResetRun()
                            ? "Teleport back to the current stronghold's starter staircase and restart the run."
                            : "Only available while inside a stronghold with a valid start room.";
                    this.renderTooltip(matrices,
                            textRenderer.wrapLines(new LiteralText(text), 200),
                            mouseX, mouseY);
                });
        this.addButton(resetRunButton);

        this.addButton(new ButtonWidget(this.width / 2 + 80, resetY, 75, 20,
                ScreenTexts.BACK,
                buttonWidget -> MinecraftClient.getInstance().openScreen(this.parent)));
        refreshPipelineWidgets();
    }

    private static void openLogs() {
        Path root = EyeInsideRuntime.get().getRoot();
        CompletableFuture.runAsync(() -> {
            Path logs = root.resolve("logs");
            if (!Files.isDirectory(logs)) logs = root.getParent().resolve("logs");
            Util.getOperatingSystem().open(logs.toFile());
        });
    }

    @Override
    public void tick() {
        refreshPipelineWidgets();
    }

    private void refreshPipelineWidgets() {
        if (pipelineButton == null) {
            return;
        }
        Pipeline pipeline = Pipeline.current();
        boolean eyeInside = pipeline == Pipeline.EYE_INSIDE;
        BackendStatus status = EyeInsideRuntime.get().getStatus();
        BackendCapabilities capabilities = EyeInsideRuntime.get().getCapabilities();
        retryButton.active = status.state == BackendState.FAILED;
        repairButton.active = status.state != BackendState.INSTALLING && status.state != BackendState.STARTING
                && bundled;
        pauseButton.visible = eyeInside;
        pauseButton.active = eyeInside && status.state == BackendState.READY && capabilities != null
                && capabilities.findCore(EyeInsideSettings.selectedCoreId(capabilities)) != null
                && !"single".equals(EyeInsideSettings.repetitionMode());
        pauseButton.setMessage(new LiteralText(EyeInsideSettings.paused() ? "Resume Sampling" : "Pause Sampling"));
        pipelineButton.setMessage(new LiteralText("ML Pipeline: " + pipeline.displayName));
        nativeModelButton.visible = !eyeInside;
        nativeModelButton.active = !eyeInside;
        eyeInsideEnvironmentButton.visible = eyeInside;
        eyeInsideModelButton.visible = eyeInside;
        eyeInsideEnvironmentSettingsButton.visible = eyeInside;
        eyeInsideModelSettingsButton.visible = eyeInside;
        eyeInsideEnvironmentSettingsButton.active = false;
        eyeInsideModelSettingsButton.active = false;
        hintsButton.setMessage(new LiteralText("Hints: ")
                .append(ON_OFF_MAP.get(OptionTracker.getBoolean(OptionTracker.Option.HINTS))));
        if (resetRunButton != null) {
            resetRunButton.active = canResetRun();
        }

        if (eyeInside) {
            if (status.state == BackendState.READY && capabilities != null) {
                BackendCapabilities.Environment environment =
                        capabilities.findEnvironment(OptionTracker.getString(
                                OptionTracker.Option.EYE_INSIDE_ENVIRONMENT));
                if (environment == null) {
                    environment = capabilities.defaultEnvironment();
                }
                String environmentName = environment == null
                        ? "none available" : environment.displayName;
                BackendCapabilities.Model model = environment == null
                        ? null
                        : environment.findModel(OptionTracker.getString(
                                OptionTracker.Option.EYE_BELIEF_MODEL));
                if (model == null && environment != null) {
                    model = environment.defaultModel();
                }
                String modelName = model == null ? "none available" : model.displayName;
                eyeInsideEnvironmentButton.setMessage(new LiteralText("Environment: ")
                        .append(new LiteralText(environmentName).formatted(Formatting.GRAY)));
                eyeInsideModelButton.setMessage(new LiteralText("Model: ")
                        .append(new LiteralText(modelName).formatted(Formatting.GRAY)));
                eyeInsideEnvironmentButton.active = environment != null;
                eyeInsideModelButton.active = model != null;
                eyeInsideEnvironmentSettingsButton.active =
                        environment != null && environment.config != null
                                && environment.config.hasFields();
                eyeInsideModelSettingsButton.active = hasModelSettings(model);
            } else {
                String suffix = eyeInsideStatusSuffix(status);
                Formatting color = eyeInsideStatusColor(status);
                eyeInsideEnvironmentButton.setMessage(new LiteralText("Environment: ")
                        .append(new LiteralText(suffix).formatted(color)));
                eyeInsideModelButton.setMessage(new LiteralText("Model: ")
                        .append(new LiteralText(suffix).formatted(color)));
                eyeInsideEnvironmentButton.active = false;
                eyeInsideModelButton.active = false;
            }
        }
    }

    private void refreshRooms() {
        if (client != null && client.getServer() != null) {
            ((MinecraftServerAccessor) client.getServer()).refreshRooms();
        }
    }

    private boolean canResetRun() {
        return client != null && client.getServer() != null
                && ((MinecraftServerAccessor) client.getServer()).canResetStronghold();
    }

    private void cycleEnvironment() {
        BackendCapabilities capabilities = EyeInsideRuntime.get().getCapabilities();
        if (capabilities == null || capabilities.environments.isEmpty()) {
            return;
        }
        String current = OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
        int index = 0;
        for (int i = 0; i < capabilities.environments.size(); i++) {
            if (capabilities.environments.get(i).id.equals(current)) {
                index = i;
                break;
            }
        }
        index = (index + 1) % capabilities.environments.size();
        EyeInsideRuntime.get().selectEnvironment(capabilities.environments.get(index).id);
        refreshPipelineWidgets();
    }

    private void cycleEyeBeliefModel() {
        BackendCapabilities capabilities = EyeInsideRuntime.get().getCapabilities();
        if (capabilities == null) {
            return;
        }
        BackendCapabilities.Environment environment = capabilities.findEnvironment(
                OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT));
        if (environment == null) {
            environment = capabilities.defaultEnvironment();
        }
        if (environment == null || environment.models.isEmpty()) {
            return;
        }
        String current = OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL);
        int index = 0;
        for (int i = 0; i < environment.models.size(); i++) {
            if (environment.models.get(i).id.equals(current)) {
                index = i;
                break;
            }
        }
        index = (index + 1) % environment.models.size();
        EyeInsideRuntime.get().selectModel(environment.models.get(index).id);
        refreshPipelineWidgets();
    }

    private static String eyeInsideStatusSuffix(BackendStatus status) {
        switch (status.state) {
            case NOT_STARTED:
                return "not started";
            case INSTALLING:
                return "installing...";
            case INSTALLED:
                return "installed";
            case STARTING:
                return "starting...";
            case READY:
                return status.environmentCount == 0 ? "none available" : "available";
            case FAILED:
                if (status.retryAtMillis > 0) {
                    return "restarting in " + secondsUntil(status.retryAtMillis) + "s";
                }
                return "unavailable";
            default:
                return "";
        }
    }

    private static Formatting eyeInsideStatusColor(BackendStatus status) {
        if (status.state == BackendState.FAILED) {
            return status.retryAtMillis > 0 ? Formatting.GOLD : Formatting.RED;
        }
        return Formatting.GRAY;
    }

    private static long secondsUntil(long timestamp) {
        return Math.max(1L, (timestamp - System.currentTimeMillis() + 999L) / 1000L);
    }

    private void openEnvironmentSettings() {
        BackendCapabilities.Environment environment = activeEnvironment();
        if (environment == null || environment.config == null
                || !environment.config.hasFields()) {
            return;
        }
        MinecraftClient.getInstance().openScreen(new EyeInsideConfigScreen(
                this, EyeInsideSettings.environmentScopeKey(environment.id),
                environment.config));
    }

    private boolean hasModelSettings(BackendCapabilities.Model model) {
        return model != null && ("eye_belief".equals(model.id)
                || (model.config != null && model.config.hasFields()));
    }

    private void openModelSettings() {
        BackendCapabilities.Model model = activeModel();
        BackendCapabilities caps = EyeInsideRuntime.get().getCapabilities();
        if (model != null && "eye_belief".equals(model.id) && caps != null) {
            MinecraftClient.getInstance().openScreen(new ParticleSettingsScreen(this, caps));
            return;
        }
        if (model == null || model.config == null || !model.config.hasFields()) {
            return;
        }
        MinecraftClient.getInstance().openScreen(new EyeInsideConfigScreen(
                this, EyeInsideSettings.modelScopeKey(model.id), model.config));
    }

    private BackendCapabilities.Environment activeEnvironment() {
        BackendCapabilities capabilities = EyeInsideRuntime.get().getCapabilities();
        if (capabilities == null) {
            return null;
        }
        BackendCapabilities.Environment environment = capabilities.findEnvironment(
                OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT));
        return environment != null ? environment : capabilities.defaultEnvironment();
    }

    private BackendCapabilities.Model activeModel() {
        BackendCapabilities.Environment environment = activeEnvironment();
        if (environment == null) {
            return null;
        }
        BackendCapabilities.Model model = environment.findModel(
                OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL));
        return model != null ? model : environment.defaultModel();
    }

    private void renderEnvironmentSettingsTooltip(MatrixStack matrices, int mouseX, int mouseY) {
        BackendStatus status = EyeInsideRuntime.get().getStatus();
        if (status.state != BackendState.READY) {
            renderEyeInsideTooltip(matrices, mouseX, mouseY);
            return;
        }
        BackendCapabilities.Environment environment = activeEnvironment();
        String text = environment != null && environment.config != null
                && environment.config.hasFields()
                ? "Configure settings for " + environment.displayName + "."
                : (environment == null ? "Environment" : environment.displayName)
                + " has no configurable settings.";
        this.renderTooltip(matrices,
                textRenderer.wrapLines(new LiteralText(text), 200),
                mouseX, mouseY);
    }

    private void renderModelSettingsTooltip(MatrixStack matrices, int mouseX, int mouseY) {
        BackendStatus status = EyeInsideRuntime.get().getStatus();
        if (status.state != BackendState.READY) {
            renderEyeInsideTooltip(matrices, mouseX, mouseY);
            return;
        }
        BackendCapabilities.Model model = activeModel();
        String text = hasModelSettings(model)
                ? "Configure settings for " + model.displayName + "."
                : (model == null ? "Model" : model.displayName)
                + " has no configurable settings.";
        this.renderTooltip(matrices,
                textRenderer.wrapLines(new LiteralText(text), 200),
                mouseX, mouseY);
    }

    private void renderEyeInsideTooltip(MatrixStack matrices, int mouseX, int mouseY) {
        BackendStatus status = EyeInsideRuntime.get().getStatus();
        StringBuilder text = new StringBuilder();
        switch (status.state) {
            case NOT_STARTED:
                text.append("Eye Inside backend has not started.");
                break;
            case INSTALLING:
                text.append(status.detail);
                break;
            case INSTALLED:
                text.append("Runtime installed. Choose Eye Inside to start the backend.");
                break;
            case STARTING:
                text.append("Eye Inside backend is starting.");
                break;
            case READY:
                text.append("Eye Inside backend is ready.\n");
                text.append("Environment and model changes apply immediately to the current stronghold.");
                BackendCapabilities caps = EyeInsideRuntime.get().getCapabilities();
                if (caps != null) {
                    String id = EyeInsideSettings.selectedCoreId(caps);
                    if (caps.findCore(id) == null) {
                        text.append("\nUnavailable core ").append(id).append(". Open Model Settings to choose a core.");
                    }
                    caps.coreErrors.forEach((key, reason) -> text.append("\n").append(key).append(": ").append(reason));
                }
                break;
            case FAILED:
                if (status.retryAtMillis > 0) {
                    text.append("Eye Inside backend unavailable: ").append(status.error).append(".\n");
                    appendDetail(text, status.detail);
                    text.append("Restarting in ").append(secondsUntil(status.retryAtMillis))
                            .append("s (attempt ").append(status.retryAttempt)
                            .append("/5).");
                } else {
                    text.append("Eye Inside unavailable: ").append(status.error).append(".\n");
                    appendDetail(text, status.detail);
                    text.append("Retry or repair the installation. You can keep playing.");
                }
                text.append("\nLog: ").append(status.logFile == null
                        ? "(not created)" : status.logFile.toString());
                break;
            default:
                break;
        }
        this.renderTooltip(matrices,
                textRenderer.wrapLines(new LiteralText(text.toString()), 256),
                mouseX, mouseY);
    }

    private static void appendDetail(StringBuilder text, String detail) {
        if (detail != null && !detail.isEmpty()) {
            text.append(detail).append("\n");
        }
    }

    @Override
    public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
        this.renderBackground(matrices);
        drawCenteredText(matrices, textRenderer, title, width / 2, statusY - 13, -1);
        BackendStatus status = EyeInsideRuntime.get().getStatus();
        BackendCapabilities caps = EyeInsideRuntime.get().getCapabilities();
        String label = "Runtime " + eyeInsideStatusSuffix(status);
        Formatting color = eyeInsideStatusColor(status);
        if (status.state == BackendState.INSTALLING) {
            label = status.detail;
            color = Formatting.GOLD;
        } else if (status.state == BackendState.FAILED && status.retryAtMillis == 0) {
            label = "Unavailable: " + (status.detail.isEmpty() ? status.error : status.detail);
        } else if (status.state == BackendState.READY && caps != null) {
            String id = EyeInsideSettings.selectedCoreId(caps);
            if (caps.findCore(id) == null) {
                label = "Core unavailable: " + id + ". Open Model Settings.";
                color = Formatting.RED;
            } else if (!caps.coreErrors.isEmpty()) {
                label = "Ready with core warnings. Open Model Settings.";
                color = Formatting.GOLD;
            } else {
                label = "Backend " + status.backendVersion + " ready";
                color = Formatting.GREEN;
            }
        }
        if (textRenderer.getWidth(label) > 310) label = textRenderer.trimToWidth(label, 300) + "...";
        drawCenteredText(matrices, textRenderer, new LiteralText(label).formatted(color), width / 2, statusY, -1);
        super.render(matrices, mouseX, mouseY, delta);
        if (Math.abs(mouseX - width / 2) <= 155 && mouseY >= statusY - 2 && mouseY < statusY + 10) {
            renderEyeInsideTooltip(matrices, mouseX, mouseY);
        }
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
