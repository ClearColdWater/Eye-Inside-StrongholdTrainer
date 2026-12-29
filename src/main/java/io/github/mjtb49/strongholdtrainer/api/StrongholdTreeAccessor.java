package io.github.mjtb49.strongholdtrainer.api;

import net.minecraft.structure.StructurePiece;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public interface StrongholdTreeAccessor {
    // Slots are assigned before the Native model reorders the children.
    static long childHash(long parentHash, int slot) {
        return Long.remainderUnsigned(parentHash * 1000000007L + slot, (1L << 61) - 1);
    }

    void addPiece(StructurePiece piece);
    void registerPiece(StructurePiece piece);
    ArrayList<StructurePiece> getPieces();
    Map<StructurePiece, List<StructurePiece>> getTree();
    Map<StructurePiece, StructurePiece> getParents();
    Long getAncestryHash(StructurePiece piece);
    void printContents();
    void correctOrder5Way();
    void correctOrderSquareAndCorridor();
}
