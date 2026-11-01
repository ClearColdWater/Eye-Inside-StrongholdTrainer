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
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.Box;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EyeInsideDoorRenderer {
    private static final DecimalFormat FORMAT = new DecimalFormat("0.00");

    public void render(StrongholdPath path, Set<Long> observed, BeliefDigest digest,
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
        if (current instanceof StrongholdGenerator.PortalRoom) {
            clear();
            return;
        }
        StrongholdTreeAccessor tree = (StrongholdTreeAccessor) path.getStart();
        Long currentHash = tree.getAncestryHash(current);
        if (currentHash == null || !observed.contains(currentHash)) {
            clear();
            return;
        }
        int yOffset = ((StartAccessor) path.getStructureStart()).getYOffset();

        Map<Long, List<Long>> frontiersByNeighbor = new HashMap<>();
        if (digest != null) {
            for (Long frontier : digest.actionFrontiers()) {
                Long neighbor = firstNeighbor(currentHash, frontier, parentByHash);
                if (neighbor == null) {
                    continue;
                }
                frontiersByNeighbor.computeIfAbsent(neighbor, ignored -> new ArrayList<>())
                        .add(frontier);
            }
        }

        Map<Long, Double> neighborValues = new HashMap<>();
        for (Map.Entry<Long, List<Long>> entry : frontiersByNeighbor.entrySet()) {
            double value = 0.0;
            for (Long frontier : entry.getValue()) {
                value += digest.subtreePortalProb(frontier);
            }
            neighborValues.put(entry.getKey(), value);
        }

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
                Long neighborHash = neighborHashOf(node, parentHash, tree);
                if (neighborHash == null) {
                    continue;
                }
                double value = neighborValues.getOrDefault(neighborHash, 0.0);
                if (value > predictedValue) {
                    predictedValue = value;
                    predicted = node;
                }
            }
        }

        StrongholdTrainer.clearDoors();
        TextRenderer.clearDoorHints();

        for (EntryNode node : ((EntranceAccessor) current).getEntrances()) {
            if (node.pointer == null && node.type == EntryNode.Type.FORWARDS) {
                continue;
            }

            Long neighborHash = neighborHashOf(node, parentHash, tree);
            if (neighborHash == null) {
                continue;
            }

            BlockBox entrance = node.box;
            BlockBox newBox = new BlockBox(
                    entrance.minX, entrance.minY + yOffset, entrance.minZ,
                    entrance.maxX - 1, entrance.maxY + yOffset - 1, entrance.maxZ - 1);

            double value = neighborValues.getOrDefault(neighborHash, 0.0);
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

            if (OptionTracker.getBoolean(OptionTracker.Option.DOOR_LABELS)) {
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

            String text = digest == null ? "N/A" : FORMAT.format(value);
            TextRenderer.addDoorHint(door.getVec(), text);
        }
    }

    private static Long neighborHashOf(EntryNode node, Long parentHash,
                                       StrongholdTreeAccessor tree) {
        if (node.type == EntryNode.Type.FORWARDS) {
            return node.pointer == null ? null : tree.getAncestryHash(node.pointer);
        }
        return parentHash;
    }

    private static Long firstNeighbor(long currentHash, long frontier,
                                      Map<Long, Long> parentByHash) {
        if (frontier == currentHash) {
            return null;
        }
        Long hash = frontier;
        while (true) {
            Long parent = parentByHash.get(hash);
            if (parent == null) {
                return parentByHash.get(currentHash);
            }
            if (parent == currentHash) {
                return hash;
            }
            hash = parent;
        }
    }

    public void clear() {
        StrongholdTrainer.clearDoors();
        TextRenderer.clearDoorHints();
    }
}
