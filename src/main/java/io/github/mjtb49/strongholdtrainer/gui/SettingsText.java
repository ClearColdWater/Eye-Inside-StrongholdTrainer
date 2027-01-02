package io.github.mjtb49.strongholdtrainer.gui;

import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.text.LiteralText;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;

import java.util.Locale;

final class SettingsText {
    private static final String PREFIX = "strongholdtrainer.settings.";

    private SettingsText() {}

    static String tr(String key, Object... args) {
        return I18n.translate(PREFIX + key, args);
    }

    // Keep labels supplied by other cores and environments if no translation was provided.
    static String translated(String key, String fallback) {
        String normalized = key.toLowerCase(Locale.ROOT);
        String value = tr(normalized);
        return value.equals(PREFIX + normalized) ? fallback : value;
    }

    static String label(OptionTracker.Option option) {
        return translated("option." + option.id, option.label);
    }

    static String tooltip(OptionTracker.Option option) {
        return translated("option." + option.id + ".tip", option.tooltip);
    }

    static void advanced(MutableText hint) {
        hint.append(new LiteralText(tr("advanced") + "\n").formatted(Formatting.GOLD));
        hint.append(new LiteralText(tr("advanced.tip") + "\n\n").formatted(Formatting.RED));
    }
}
