package io.github.mjtb49.strongholdtrainer.mixin;

import io.github.mjtb49.strongholdtrainer.api.StrongholdTreeAccessor;
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.util.math.Direction;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;

import java.util.*;

@Mixin(StrongholdGenerator.Start.class)
public class MixinStrongholdGeneratorStart implements StrongholdTreeAccessor {
    private static final long HASH_MODULUS = (1L << 61) - 1;
    private static final long ROOT_ANCESTRY_HASH = 42L;
    private Map<StructurePiece, List<StructurePiece>> tree = new HashMap<>();
    private ArrayList<StructurePiece> pieces = new ArrayList<>();
    Map<StructurePiece, StructurePiece> parents = new HashMap<>();
    private Map<StructurePiece, Long> ancestryHashes = new HashMap<>();
    private static Logger LOGGER = LogManager.getLogger();

    public void addPiece(StructurePiece piece) {
        if (pieces.size() != 0) {
            StructurePiece parent = pieces.get(pieces.size() - 1);
            List<StructurePiece> children = tree.get(parent);
            int slot = children.size();
            children.add(piece);
            if (piece != null) {
                parents.put(piece, parent);
                Long parentHash = ancestryHashes.get(parent);
                if (parentHash != null) {
                    ancestryHashes.put(piece, Long.remainderUnsigned(
                            parentHash * 1000000007L + slot, HASH_MODULUS));
                }
            }
        }
    }

    public void registerPiece(StructurePiece piece) {
        pieces.add(piece);
        tree.put(piece, new ArrayList<>());
        if (pieces.size() == 1) {
            ancestryHashes.put(piece, ROOT_ANCESTRY_HASH);
        }
    }

    public void correctOrder5Way() {
        if (pieces.size() == 0) {
            return;
        }
        StructurePiece piece = pieces.get(pieces.size() - 1);
        List<StructurePiece> list = tree.get(piece);
        if (list.size() == 5 && piece instanceof StrongholdGenerator.FiveWayCrossing) {
            Direction direction = piece.getFacing();
            if (direction != null) {
                switch (direction) {
                    case NORTH:
                        Collections.swap(list, 1, 2);
                        Collections.swap(list, 3, 4);
                        break;
                    case SOUTH:
                        Collections.swap(list, 1, 3);
                        Collections.swap(list, 2, 4);
                        break;
                    case WEST:
                        Collections.swap(list, 1, 4);
                        Collections.swap(list, 2, 3);
                        break;
                    default:
                }
            }
        } else {
            System.err.println("Attempted to correct other room as if 5 Way");
        }
    }

    public void correctOrderSquareAndCorridor() {
        if (pieces.size() == 0) {
            return;
        }
        StructurePiece piece = pieces.get(pieces.size() - 1);
        List<StructurePiece> list = tree.get(piece);
        if (list.size() == 3 && (piece instanceof StrongholdGenerator.SquareRoom || piece instanceof StrongholdGenerator.Corridor)) {
            Direction direction = piece.getFacing();
            if (direction != null) {
                switch (direction) {
                    case WEST:
                    case SOUTH:
                        Collections.swap(list, 1, 2);
                        break;
                    default:
                }
            }
        } else {
            System.err.println("Attempted to correct other room as if square or corridor");
        }
    }

    @Override
    public ArrayList<StructurePiece> getPieces() {
        return pieces;
    }

    @Override
    public Map<StructurePiece, List<StructurePiece>> getTree() {
        return tree;
    }


    @Override
    public Map<StructurePiece, StructurePiece> getParents() {
        return parents;
    }

    @Override
    public Long getAncestryHash(StructurePiece piece) {
        return ancestryHashes.get(piece);
    }

    /// @author XeroOl
    public void printContents() {
        List<StructurePiece> pieces = new ArrayList<>(this.pieces);
        Collections.reverse(pieces);
        Map<StructurePiece, Integer> index = new HashMap<>();
        for (int i = 0; i < pieces.size(); i++) {
            StructurePiece p = pieces.get(i);
            index.put(p, i);
            String result = p.getClass().getSimpleName();
            List<StructurePiece> ch = tree.get(p);
            for (StructurePiece piece : ch) {
                if (piece == null) {
                    result += " -1";
                } else {
                    result += " " + index.get(piece);
                }
            }
            LOGGER.debug(result);
        }
    }
}
