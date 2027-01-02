package io.github.mjtb49.strongholdtrainer.eyeinside;

import io.github.mjtb49.strongholdtrainer.StrongholdTrainer;
import io.github.mjtb49.strongholdtrainer.api.EntranceAccessor;
import io.github.mjtb49.strongholdtrainer.api.StartAccessor;
import io.github.mjtb49.strongholdtrainer.api.StrongholdTreeAccessor;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPath;
import io.github.mjtb49.strongholdtrainer.render.Color;
import io.github.mjtb49.strongholdtrainer.render.Cuboid;
import io.github.mjtb49.strongholdtrainer.render.TextRenderer;
import io.github.mjtb49.strongholdtrainer.util.EntryNode;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawableHelper;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.Box;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class EyeInsideDoorRenderer {
    private static volatile List<String> hudLines = Collections.emptyList();

    public void render(StrongholdPath path, Set<Long> entered, BeliefDigest digest,
                       Map<Long, Long> parentByHash, Set<Long> portalBranch) {
        if (Pipeline.current() != Pipeline.EYE_INSIDE) {
            return;
        }
        if (path == null || path.getStart() == null || path.getLatest() == null
                || path.isFinished()
                || !OptionTracker.getBoolean(OptionTracker.Option.HINTS)) {
            clear();
            return;
        }

        StructurePiece current = path.getLatest().getCurrentPiece();
        if (current instanceof StrongholdGenerator.PortalRoom && EyeInsideSettings.stopAtPortal()) {
            clear();
            return;
        }
        StrongholdTreeAccessor tree = (StrongholdTreeAccessor) path.getStart();
        Long currentHash = tree.getAncestryHash(current);
        if (currentHash == null || !entered.contains(currentHash)) {
            clear();
            return;
        }
        int yOffset = ((StartAccessor) path.getStructureStart()).getYOffset();

        Long parentHash = parentByHash.get(currentHash);
        EntryNode groundTruthNode = null;
        if (portalBranch.contains(currentHash)) {
            for (EntryNode node : ((EntranceAccessor) current).getEntrances()) {
                if (node.type != EntryNode.Type.FORWARDS || node.pointer == null) {
                    continue;
                }
                Long childHash = tree.getAncestryHash(node.pointer);
                if (childHash != null && portalBranch.contains(childHash)) {
                    groundTruthNode = node;
                    break;
                }
            }
        } else {
            for (EntryNode node : ((EntranceAccessor) current).getEntrances()) {
                if (node.type == EntryNode.Type.BACKWARDS) {
                    groundTruthNode = node;
                    break;
                }
            }
        }

        boolean groundTruthEnabled = OptionTracker.getBoolean(OptionTracker.Option.GROUND_TRUTH);
        boolean predictedEnabled = OptionTracker.getBoolean(OptionTracker.Option.PREDICTED);

        EntryNode predicted = null;
        double predictedValue = 0.0;
        if (predictedEnabled && digest != null) {
            for (EntryNode node : ((EntranceAccessor) current).getEntrances()) {
                Long neighborHash = neighborHashOf(node, currentHash, parentHash, tree);
                if (neighborHash == null) {
                    continue;
                }
                BeliefDigest.Estimate value = estimate(digest, node, currentHash, neighborHash);
                if (value != null && value.probability > predictedValue) {
                    predictedValue = value.probability;
                    predicted = node;
                }
            }
        }

        StrongholdTrainer.clearDoors();
        TextRenderer.clearDoorHints();
        hudLines = hud(digest);

        for (EntryNode node : ((EntranceAccessor) current).getEntrances()) {
            Long neighborHash = neighborHashOf(node, currentHash, parentHash, tree);
            if (neighborHash == null) {
                continue;
            }

            if (node.type == EntryNode.Type.FORWARDS &&
                    !io.github.mjtb49.strongholdtrainer.map.MapRun.disclosed(path, neighborHash)) continue;
            BlockBox entrance = node.box;
            BlockBox newBox = new BlockBox(
                    entrance.minX, entrance.minY + yOffset, entrance.minZ,
                    entrance.maxX - 1, entrance.maxY + yOffset - 1, entrance.maxZ - 1);

            boolean groundTruth = groundTruthEnabled && node == groundTruthNode;
            boolean predictedHit = predictedEnabled && node == predicted;
            Color color = node.type == EntryNode.Type.FORWARDS ? Color.WHITE : Color.YELLOW;
            if (groundTruth) {
                color = Color.BLUE;
            }

            if (predictedHit) {
                if (groundTruth) {
                    StrongholdTrainer.submitDoor(
                            new Cuboid(Box.from(newBox).expand(0.05), Color.GREEN));
                } else {
                    color = Color.GREEN;
                }
            }

            Cuboid door = new Cuboid(newBox, color);
            StrongholdTrainer.submitDoor(door);

            boolean labeled = OptionTracker.getBoolean(OptionTracker.Option.DOOR_LABELS)
                    && (predictedHit || groundTruth || node.type == EntryNode.Type.BACKWARDS);
            if (labeled) {
                if (predictedHit && groundTruth) {
                    TextRenderer.addDoorHint(door.getVec().subtract(0, 0.5, 0),
                            "Ground Truth & Predicted", 0.02f);
                } else if (predictedHit) {
                    TextRenderer.addDoorHint(door.getVec().subtract(0, 0.5, 0),
                            "Predicted", 0.02f);
                } else if (groundTruth) {
                    TextRenderer.addDoorHint(door.getVec().subtract(0, 0.5, 0),
                            "Ground Truth", 0.02f);
                } else if (node.type == EntryNode.Type.BACKWARDS) {
                    TextRenderer.addDoorHint(door.getVec().subtract(0, 0.5, 0),
                            "Backtrack", 0.02f);
                }
            }

            BeliefDigest.Estimate value = estimate(digest, node, currentHash, neighborHash);
            if (value == null) {
                TextRenderer.addDoorHint(door.getVec(), "N/A");
                continue;
            }
            String text = probability(value.probability);
            if (digest.repeated && EyeInsideSettings.showStandardError()) {
                text += " ± " + probability(value.standardError);
            }
            TextRenderer.addDoorHint(door.getVec(), text, text.length() > 7 ? 0.033f : 0.05f);
            if (digest.repeated && EyeInsideSettings.showDoorEss()) {
                TextRenderer.addDoorHint(door.getVec().subtract(0, labeled ? 0.76 : 0.5, 0),
                        "ESS/run " + ess(value.ess), 0.02f);
            }
        }
    }

    private static Long neighborHashOf(EntryNode node, long currentHash, Long parentHash,
                                       StrongholdTreeAccessor tree) {
        if (node.type == EntryNode.Type.BACKWARDS) return parentHash;
        if (node.pointer != null) return tree.getAncestryHash(node.pointer);
        if (node.hiddenSlot < 0) return null;
        return StrongholdTreeAccessor.childHash(currentHash, node.hiddenSlot);
    }

    // The backend computes each door total within a run, including unseen side branches. Looking up
    // the matching estimate retains covariance between doors in its error.
    private static BeliefDigest.Estimate estimate(BeliefDigest digest, EntryNode node,
                                                   long currentHash, long neighborHash) {
        if (digest == null) {
            return null;
        }
        return node.type == EntryNode.Type.BACKWARDS
                ? digest.backtrack(currentHash) : digest.forward(neighborHash);
    }

    private static String probability(Double value) {
        if (value == null) return "N/A";
        return BeliefDigest.percent(value);
    }

    private static String ess(Double value) {
        if (value == null) return "N/A";
        return String.format(Locale.ROOT, value < 0.05 || value >= 100000 ? "%.3g" : "%.1f", value);
    }

    private static String allocation(List<Long> rounds) {
        int last = rounds.size() - 1;
        StringBuilder text = new StringBuilder();
        if (last > 0) {
            text.append("Pilot ");
            for (int i = 0; i < last; ) {
                int end = i + 1;
                while (end < last && rounds.get(i).equals(rounds.get(end))) end++;
                if (i > 0) text.append(", ");
                if (end - i > 1) text.append(end - i).append(" × ");
                text.append(rounds.get(i));
                i = end;
            }
            text.append("  ·  ");
        }
        return text.append("Final ").append(rounds.get(last)).toString();
    }

    private static List<String> hud(BeliefDigest digest) {
        if (digest == null) return Collections.emptyList();
        List<String> lines = new ArrayList<>();
        if (digest.error != null) lines.add(digest.error);
        if (digest.repeated) {
            String progress = digest.runs + (digest.runs == 1 ? " run" : " runs");
            if (digest.paused) progress += "  ·  Paused";
            if (EyeInsideSettings.showEvidenceEss()) {
                progress += "  ·  Evidence ESS/run " + ess(digest.evidenceEss);
            }
            lines.add(progress);
        }
        if (EyeInsideSettings.showSamplingDetails()) {
            lines.add(digest.coreName + "  ·  " + digest.observedNodes + " nodes  ·  "
                    + digest.budget + " s  ·  " + digest.threads + " threads");
            if (!digest.rounds.isEmpty()) {
                lines.add(allocation(digest.rounds));
                lines.add("Seed " + digest.seed + "  ·  Population " + digest.population);
                if (!digest.repeated) lines.add("Unique ancestors " + digest.uniqueAncestors);
            }
        }
        return lines;
    }

    public static void renderHud(MatrixStack matrices) {
        List<String> lines = hudLines;
        if (lines.isEmpty() || Pipeline.current() != Pipeline.EYE_INSIDE
                || !OptionTracker.getBoolean(OptionTracker.Option.HINTS)) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.options.debugEnabled || client.world == null) return;
        int width = Math.max(1, client.getWindow().getScaledWidth() - 16);
        int y = 6;
        for (String line : lines) {
            while (!line.isEmpty() && y + 10 < client.getWindow().getScaledHeight()) {
                String visible = client.textRenderer.trimToWidth(line, width);
                if (visible.isEmpty()) break;
                DrawableHelper.fill(matrices, 4, y - 2, 10 + client.textRenderer.getWidth(visible),
                        y + 9, 0x90000000);
                client.textRenderer.drawWithShadow(matrices, visible, 7, y, 0xFFFFFF);
                y += 11;
                line = line.substring(visible.length()).trim();
            }
        }
    }

    public void clear() {
        hudLines = Collections.emptyList();
        StrongholdTrainer.clearDoors();
        TextRenderer.clearDoorHints();
    }
}
