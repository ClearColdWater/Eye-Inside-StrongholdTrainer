package io.github.mjtb49.strongholdtrainer.mixin;

import io.github.mjtb49.strongholdtrainer.StrongholdTrainer;
import io.github.mjtb49.strongholdtrainer.api.MinecraftServerAccessor;
import io.github.mjtb49.strongholdtrainer.api.StartAccessor;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsidePathListener;
import io.github.mjtb49.strongholdtrainer.map.MapRun;
import io.github.mjtb49.strongholdtrainer.path.DimensionPathListener;
import io.github.mjtb49.strongholdtrainer.path.RenderingPathListener;
import io.github.mjtb49.strongholdtrainer.path.StatsPathListener;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPath;
import io.github.mjtb49.strongholdtrainer.render.Color;
import io.github.mjtb49.strongholdtrainer.render.Line;
import io.github.mjtb49.strongholdtrainer.stats.PlayerPathData;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import io.github.mjtb49.strongholdtrainer.util.RoomFormatter;
import io.github.mjtb49.strongholdtrainer.util.TimerHelper;
import net.minecraft.block.Blocks;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.structure.StructureStart;
import net.minecraft.text.LiteralText;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;
import net.minecraft.util.UserCache;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.gen.feature.StructureFeature;
import net.minecraft.world.level.storage.LevelStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer implements MinecraftServerAccessor {

    @Shadow private PlayerManager playerManager;
    private static final DecimalFormat df2 = new DecimalFormat("00.00");

    private io.github.mjtb49.strongholdtrainer.map.RunSnapshot runSnapshot;
    private StructurePiece lastPiece = null;
    private static final StatsPathListener listener = new StatsPathListener();
    private final List<StructureStart<?>> visitedNull = new ArrayList<>();
    private int ticksInStronghold = -1;
    private Vec3d lastPlayerPosition;
    private StructureStart<?> lastStart;
    private boolean shouldRefreshRooms = false;
    private static StrongholdPath currentPath;
    private static final RenderingPathListener renderListener = new RenderingPathListener();
    private static final DimensionPathListener dimListener = new DimensionPathListener();
    private static final EyeInsidePathListener eyeInsideListener = new EyeInsidePathListener();
    private static final List<Class<? extends StrongholdGenerator.Piece>> PRE19_GOALS = new ArrayList<>();
    @Shadow
    @Final
    protected LevelStorage.Session session;

    @Shadow public abstract UserCache getUserCache();

    private static MutableText getGoalFromList(StrongholdPath path) {
        Set<Class<? extends StrongholdGenerator.Piece>> extras = path.getExtraTasks().keySet();
        MutableText text = new LiteralText("Goals: " + RoomFormatter.getStrongholdPieceAsString(StrongholdGenerator.PortalRoom.class)).formatted(path.isFinished() ? Formatting.STRIKETHROUGH : Formatting.RESET);
        extras.forEach(e -> text.append(new LiteralText(", ").formatted(Formatting.RESET)).append(new LiteralText(RoomFormatter.getStrongholdPieceAsString(e)).formatted(path.getExtraTasks().get(e) ? Formatting.STRIKETHROUGH : Formatting.RESET)));
        return text;
    }

    @Inject(method = "loadWorld()V", at = @At("TAIL"))
    private void loadWorld(CallbackInfo ci) {
        Path p = session.getDirectory(WorldSavePathAccessor.createWorldSavePath("strongholds"));
        try {
            p.toFile().mkdirs();
        } catch (SecurityException securityException) {
            securityException.printStackTrace();
        }

        PlayerPathData.loadAllPriorPaths(p);
    }


    private void tracePlayer(ServerPlayerEntity player) {
        if (currentPath != null && !currentPath.isFinished()) {
            MapRun.trace(currentPath, player.getPos());
            if (!player.isSpectator() && !player.isCreative() && OptionTracker.getBoolean(OptionTracker.Option.TRACE)) {
                if (lastPlayerPosition != null)
                    if (lastPlayerPosition.distanceTo(player.getPos()) < 10)
                        StrongholdTrainer.submitPlayerLine(new Line(lastPlayerPosition.add(0,0.01,0), player.getPos().add(0,0.01,0), Color.PINK));
                lastPlayerPosition = player.getPos();
            } else {
                lastPlayerPosition = null;
            }
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void inject(BooleanSupplier shouldKeepTicking, CallbackInfo ci) {
        for (ServerPlayerEntity player : this.playerManager.getPlayerList()) {

            tracePlayer(player);
            ServerWorld world = player.getServerWorld();

            StructureStart<?> start = world.getStructureAccessor().method_28388(player.getBlockPos(), true, StructureFeature.STRONGHOLD);

            if (start != StructureStart.DEFAULT) {
                //Lazy check if we've changed strongholds
                if (lastStart != start) {
                    if (currentPath != null) {
                        renderListener.detach();
                        listener.detach();
                        dimListener.detach();
                        eyeInsideListener.detach();
                    }
                    currentPath = new StrongholdPath(start, player, OptionTracker.getBoolean(OptionTracker.Option.PRE19_MODE) ? PRE19_GOALS : Collections.emptyList());
                    renderListener.attach(currentPath);
                    listener.attach(currentPath);
                    dimListener.attach(currentPath);
                    eyeInsideListener.attach(currentPath);
                    lastStart = start;
                    lastPiece = null;
                    runSnapshot = currentPath.getStart() == null ? null :
                            new io.github.mjtb49.strongholdtrainer.map.RunSnapshot(world, start);
                    ticksInStronghold = -1;
                }

                StrongholdGenerator.Start strongholdStart = ((StartAccessor)start).getStart();

                if (strongholdStart == null) {
                    if (!this.visitedNull.contains(start)) {
                        this.visitedNull.add(start);
                        player.sendMessage(new LiteralText("Please visit a new stronghold!").formatted(Formatting.RED), false);
                        eyeInsideListener.detach();
                        currentPath = null;
                    }
                    continue;
                }
                if (runSnapshot != null) runSnapshot.capture();
                eyeInsideListener.checkDoors(world);
                for (StructurePiece piece : start.getChildren()) {
                    if (piece.getBoundingBox().contains(player.getBlockPos())) {
                        if (shouldRefreshRooms) {
                            currentPath.forceEvent(StrongholdPath.PathEvent.PATH_UPDATE);
                            shouldRefreshRooms = false;
                        }
                        if (lastPiece != piece) {
                            if (lastPiece == null
                                    || !lastPiece.getBoundingBox().contains(player.getBlockPos())
                                    || (lastPiece instanceof StrongholdGenerator.SmallCorridor
                                    && !(piece instanceof StrongholdGenerator.SmallCorridor))) {
                                currentPath.add((StrongholdGenerator.Piece) piece, (StrongholdGenerator.Piece) lastPiece);
                                lastPiece = piece;
                            }
                        } else {
                            currentPath.tickLatest();
                        }
                    }
                }
            } else {
                if (currentPath != null && !currentPath.isFinished()) {
                    currentPath.tickOutside();
                }
            }
            if (currentPath != null) {
                String total = TimerHelper.ticksToTime(currentPath.getTotalTime());
                int currentTicks = currentPath.getLatest() != null ? currentPath.getLatest().getTicksSpentInPiece().get() : 0;
                String current = TimerHelper.ticksToTime(currentTicks);
                String outside = TimerHelper.ticksToTime(currentPath.getTicksOutside());
                Formatting formatting = Formatting.ITALIC;
                StrongholdGenerator.Piece currentPiece = currentPath.getLatest() == null
                        ? null : currentPath.getLatest().getCurrentPiece();
                if (currentPiece == null
                        || !StatsPathListener.FEINBERG_AVG_ROOM_TIMES.containsKey(currentPiece.getClass())
                        || currentPath.isFinished()) {
                    formatting = Formatting.GRAY;
//                    current = "-:--.--";
                    if (currentPath.isFinished()) {
                        total = "|" + total + "|";
                    }
                } else {
                    Class<? extends StrongholdGenerator.Piece> curr = currentPiece.getClass();
                    if (StatsPathListener.FEINBERG_AVG_ROOM_TIMES.get(curr) == 0) {
                        formatting = Formatting.GRAY;
                    } else {
                        if (currentTicks > StatsPathListener.FEINBERG_AVG_ROOM_TIMES.get(curr)) {
                            formatting = Formatting.RED;
                            current = "\u207D\u207A\u207E" + current;
                        } else if (currentTicks < StatsPathListener.FEINBERG_AVG_ROOM_TIMES.get(curr)) {
                            formatting = Formatting.GREEN;
                            current = "\u207D\u207B\u207E" + current;
                        } else if (currentTicks == StatsPathListener.FEINBERG_AVG_ROOM_TIMES.get(curr)) {
                            formatting = Formatting.GOLD;
                            current = "\u207D\u207C\u207E" + current;
                        }
                    }
                }
                player.sendMessage(new LiteralText(outside).formatted(currentPath.isFinished() ? Formatting.BOLD : Formatting.RESET)
                        .append(new LiteralText("   " + total))
                        .append(new LiteralText("   " + current).formatted(formatting)), true);
            }

            if (ticksInStronghold >= 0) {
                ticksInStronghold++;
            }
        }
    }

    @Override
    public void refreshRooms() {
        shouldRefreshRooms = true;
    }

    @Override
    public StrongholdPath getCurrentPath() {
        return currentPath;
    }

    @Override
    public boolean canResetStronghold() {
        return currentPath != null && currentPath.getStart() != null;
    }

    @Override
    public void resetCurrentStronghold() {
        if (currentPath == null || currentPath.getStart() == null) {
            return;
        }
        StructureStart<?> targetStart = currentPath.getStructureStart();
        StrongholdGenerator.Start strongholdStart = currentPath.getStart();
        ServerPlayerEntity player = currentPath.getPlayerEntity();
        if (player == null && !this.playerManager.getPlayerList().isEmpty()) {
            player = this.playerManager.getPlayerList().get(0);
        }
        if (player == null) {
            return;
        }

        renderListener.detach();
        listener.detach();
        dimListener.detach();
        eyeInsideListener.detach();
        if (runSnapshot != null) runSnapshot.restore(player.getServerWorld());
        runSnapshot = null;
        StrongholdTrainer.clearAll();
        StrongholdTrainer.IS_REVIEWING = false;

        currentPath = null;
        lastStart = null;
        lastPiece = null;
        ticksInStronghold = -1;
        lastPlayerPosition = null;
        shouldRefreshRooms = false;

        double blockX = (targetStart.getChunkX() << 4) + 4.5;
        double blockZ = (targetStart.getChunkZ() << 4) + 4.5;
        double yFinal = strongholdStart.getBoundingBox().getCenter().getY() - 4;
        float yaw = 0;
        if (strongholdStart.getFacing() != null) {
            switch (strongholdStart.getFacing()) {
                case NORTH:
                    yaw = 180;
                    break;
                case SOUTH:
                    yaw = 0;
                    break;
                case WEST:
                    yaw = 90;
                    break;
                case EAST:
                    yaw = -90;
                    break;
                default:
                    break;
            }
        }

        ServerWorld world = player.getServerWorld();
        player.teleport(world, blockX, yFinal, blockZ, yaw, 0);
        BlockPos floorPos = new BlockPos(blockX, yFinal - 1, blockZ);
        if (!world.getBlockState(floorPos).getMaterial().blocksMovement()) {
            world.setBlockState(floorPos, Blocks.BARRIER.getDefaultState());
        }
        player.setSpawnPoint(world.getRegistryKey(), new BlockPos(blockX, yFinal, blockZ), true, false);
        player.extinguish();
        player.heal(20);
        player.getHungerManager().setSaturationLevelClient(5.0f);
        player.getHungerManager().setFoodLevel(20);

        Collection<StatusEffect> types = player.getStatusEffects().stream()
                .map(StatusEffectInstance::getEffectType)
                .filter(statusEffect -> statusEffect != StatusEffects.NIGHT_VISION)
                .collect(Collectors.toList());
        for (StatusEffect statusEffect : types) {
            player.removeStatusEffect(statusEffect);
        }
        if (OptionTracker.getOption(OptionTracker.Option.CUSTOM_INVENTORY).getAsBoolean()) {
            player.inventory.clear();
            player.getServer().getCommandManager().execute(
                    player.getCommandSource(), "/inventory load");
        }
    }

    static {
        PRE19_GOALS.add(StrongholdGenerator.Library.class);
        PRE19_GOALS.add(StrongholdGenerator.ChestCorridor.class);
    }
}
