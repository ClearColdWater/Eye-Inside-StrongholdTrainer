package io.github.mjtb49.strongholdtrainer.map;

import com.google.gson.Gson;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonArray;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSettings;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import com.google.gson.JsonObject;
import io.github.mjtb49.strongholdtrainer.render.Color;
import io.github.mjtb49.strongholdtrainer.render.Cuboid;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.block.DoorBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawableHelper;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.lang.ref.WeakReference;
import java.util.Locale;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;
import static io.github.mjtb49.strongholdtrainer.map.SightCone.*;
import static io.github.mjtb49.strongholdtrainer.map.SightScan.*;
import static io.github.mjtb49.strongholdtrainer.map.SightSettings.Gate;

/** Opt-in calibration, scoped to the integrated client's active stronghold. */
public final class SightTuner {
    static final SightSettings settings = new SightSettings();
    static final int MINT = 0x7CF1C7, AMBER = 0xFFCE77, GREY = 0xB6C7D7;
    static final int WIDTH = 204;
    private static String scene;
    private static boolean enabled, loaded, invalid = true;
    private static View view = View.LIVE;
    private static FloorPlan source;
    private static SightScan scan;
    // Reloaded chunks lose StrongholdTrainer's generation hooks. Retain only immutable geometry
    // encountered during this world's calibration, never a StrongholdPath, player or server.
    private record Snapshot(FloorPlan plan, List<Door> failed, long seed) {}
    private static long seed;
    private static final ArrayDeque<Snapshot> recent = new ArrayDeque<>();
    private static WeakReference<Object> world = new WeakReference<>(null);
    private static boolean blind;
    private static boolean reviewed;
    private static boolean concealed() { return blind && !reviewed; }
    static String modeLabel() { return blind ? "盲测" : "明示"; }
    static void toggleBlind() { blind = !blind; reviewed = false; updateMarker(); }
    static boolean masked() { return concealed(); }
    static boolean inLab() { return scene != null && world.get() == mc().world; }

    private static Room room;
    private static Point live;
    private static List<Row> rows = List.of();
    private static int selected, first;
    private static long last;
    private static Cuboid marker;
    private static boolean outline = false;
    private static MinecraftClient mc() { return MinecraftClient.getInstance(); }
    private static Path dir() { return mc().runDirectory.toPath().resolve("config/stronghold-trainer"); }
    private static Path file() { return dir().resolve("sight-tuner.properties"); }

    static boolean permitted() {
        return mc().player != null && mc().world != null && mc().getServer() != null
                && OptionTracker.getBoolean(OptionTracker.Option.HINTS);
    }

    static boolean active() { return enabled && permitted(); }
    static boolean showing() {
        return active() && (mc().currentScreen instanceof SightScreen
                || (mc().currentScreen == null && !mc().options.hudHidden && !mc().options.debugEnabled));
    }

    private static void start() {
        if (!permitted()) {
            if (mc().player != null) mc().player.sendMessage(new LiteralText("远视调参需要单人游戏和 Hints。"), true);
            return;
        }
        if (!loaded) {
            try { settings.load(file()); }
            catch (IOException | IllegalArgumentException e) { error("配置无效，使用实验初值", e); }
            loaded = true;
        }
        loadEnvironment(settings);
        enabled = true;
        invalid = true;
    }

    static void toggle() {
        if (enabled && permitted()) {
            enabled = false;
            clear();
        } else start();
    }

    private static void clear() {
        source = null;
        scan = null;
        room = null;
        rows = List.of();
        marker = null;
        first = selected = 0;
    }

    static void open() {
        start();
        if (active()) {
            refresh();
            mc().openScreen(new SightScreen());
        }
    }

    static void invalidate() { invalid = true; }
    public static void environmentChanged() {
        if (!enabled) return;
        loadEnvironment(settings);
        if (!settings.environmentRules) {
            settings.reset();
            try { settings.load(file()); }
            catch (IOException | IllegalArgumentException e) { error("实验配置无效", e); }
        }
        invalidate();
    }
    static String viewName() {
        return switch (view) { case LIVE -> "实时"; case ENTER -> "进房"; case PEEK -> "窥视"; };
    }
    static void cycleView() {
        reviewed = false;
        view = View.values()[(view.ordinal()+1) % View.values().length];
        invalidate();
        refresh();
    }
    static boolean aligned() {
        Row row = target();
        if (row == null || live == null) return false;
        Point delta = row.eye().minus(live);
        return delta.dot(delta) < .0025;
    }
    static boolean outlined() { return outline; }
    static void toggleOutline() { outline = !outline; }
    static Row target() { return rows.isEmpty() ? null : rows.get(selected); }
    static String category(Row r) {
        if (r.gate() == Gate.DEAD_END) return "类别";
        return r.gate() == Gate.EXIT || r.gate() == Gate.DOOR ? r.gate().label : "房型";
    }
    static String msr(double v) { return String.format(Locale.ROOT, "%.3f", 1000*v); }

    private static Panel state(Door door) {
        if (!door.narrow()) return Panel.OPEN;
        BlockPos block = new BlockPos(door.x(), door.y(), door.z());
        if (!mc().world.isChunkLoaded(block)) return Panel.MISSING;
        var b = mc().world.getBlockState(block);
        return b.getBlock() instanceof DoorBlock && !b.get(DoorBlock.OPEN) ? Panel.WINDOW : Panel.OPEN;
    }

    static void refresh() {
        MapRun run = MapRun.active;
        if (!active()) { clear(); return; }
        if (world.get() != mc().world) {
            recent.clear();
            scene = null;
            clear();
            world = new WeakReference<>(mc().world);
        }
        var player = mc().player;
        Point current = new Point(player.getX(), player.getEyeY(), player.getZ());
        long now = System.nanoTime();
        if (!invalid && (run == null || source == run.plan) && now-last < 100_000_000) return;
        invalid = false;
        last = now;
        if (!current.equals(live)) reviewed = false;
        live = current;
        if (run != null && (recent.isEmpty() || recent.getFirst().plan() != run.plan)) {
            recent.removeIf(s -> s.plan() == run.plan);
            recent.addFirst(new Snapshot(run.plan, run.failedAttempts, run.worldSeed));
            if (recent.size() > 24) recent.removeLast();
        }
        Room found = null;
        outer: for (Snapshot snapshot : recent) {
            for (Room r : snapshot.plan().rooms.values()) {
                if (!r.contains(current.x(),current.z()) || player.getY() < r.y() || player.getY() >= r.y()+r.h()) continue;
                if (source != snapshot.plan()) {
                    clear();
                    source = snapshot.plan();
                    seed = snapshot.seed();
                    scan = new SightScan(source, snapshot.failed(), settings, SightTuner::state);
                }
                found = r;
                break outer;
            }
        }
        if (found != room) {
            selected = first = 0;
            rows = List.of();
            room = found;
        }
        if (room == null) { marker = null; return; }
        Row previous = target();
        rows = scan.scan(room, view, live);
        selected = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (previous != null && r.parent() == previous.parent() && r.slot().index() == previous.slot().index()
                    && r.gate() == previous.gate()) {
                selected = i;
                break;
            }
        }
        updateMarker();
    }

    // Only the separate lab launcher supplies a scene. A hidden upstream gate may remove its row.
    static boolean selectScene(String id, String path, Gate gate) {
        view = View.LIVE;
        invalidate();
        refresh();
        scene = id;
        reviewed = false;
        first = selected = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.path().equals(path) && r.gate() == gate) {
                selected = i;
                updateMarker();
                return true;
            }
        }
        updateMarker();
        return false;
    }

    static void step(int by) {
        if (rows.isEmpty()) return;
        reviewed = false;
        selected = Math.floorMod(selected+by, rows.size());
        updateMarker();
    }
    static boolean pick(double x, double y) {
        int i = (int)((y - 35) / 12);
        if (x < 4 || x > 4 + WIDTH || y < 35 || i < 0 || i >= capacity() || i+first >= rows.size()) return false;
        reviewed = false;
        selected = i + first;
        updateMarker();
        return true;
    }
    private static void updateMarker() {
        Row r = target();
        if (r == null) { marker = null; return; }
        Face f = r.gate() == Gate.EXIT ? r.slot().near() : r.slot().near().advance(1);
        Point a = f.at(-1.5,-1.5), b = f.advance(1).at(1.5,1.5);
        marker = new Cuboid(new Vec3d(a.x(),a.y(),a.z()), new Vec3d(b.x(),b.y(),b.z()),
                concealed() ? Color.WHITE : r.pass() ? new Color(92,242,183) : new Color(255,192,90), true);
    }
    public static boolean renderMarker() {
        if (!showing()) return false;
        if (outline && marker != null && world.get() == mc().world) marker.render();
        return true;
    }
    private static int capacity() { return Math.max(3, (mc().getWindow().getScaledHeight()-108)/12); }
    static void text(MatrixStack m, String label, int x, int y, int color) {
        mc().textRenderer.drawWithShadow(m, label, x, y, color);
    }

    static void hud(MatrixStack m) {
        if (!permitted()) {
            if (mc().world == null || world.get() != mc().world) recent.clear();
            if (enabled || source != null) { enabled = false; clear(); }
            return;
        }
        if (!showing()) return;
        refresh();
        int n = Math.min(rows.size(), capacity());
        first = Math.max(0, Math.min(first, rows.size()-n));
        if (selected < first) first = selected;
        if (selected >= first+n) first = selected-n+1;
        int end = 36 + n*12;
        DrawableHelper.fill(m,4,5,4+WIDTH,end+51,0xD2101823);
        String current = room == null ? "请进入新要塞" : Gate.type(room.code()).label;
        text(m,"远视实验  /  " + current + "  /  " + viewName(),9,10,MINT);
        text(m,"路径",9,24,GREY);
        text(m,"判定",77,24,GREY);
        text(m,"有效 msr",104,24,GREY);
        text(m,"结果",155,24,GREY);
        for (int i=0;i<n;i++) {
            int y = 37+12*i;
            Row r = rows.get(first+i);
            if (selected == first+i) DrawableHelper.fill(m,5,y-2,3+WIDTH,y+10,0xFF264453);
            String path = r.path();
            while (mc().textRenderer.getWidth(path) > 64) path = "…" + path.substring(2);
            text(m,path,9,y,0xFFFFFF);
            text(m,category(r),77,y,GREY);
            if (blind && (!reviewed || selected != first+i)) { text(m, "待标注",155,y,GREY); continue; }
            text(m,msr(r.effective()),104,y,0xFFFFFF);
            text(m,mc().textRenderer.trimToWidth(r.result(),49),155,y,r.pass()?MINT:AMBER);
        }
        Row row = target();
        if (row != null && concealed()) {
            text(m,"盲测   选目标后标记能否辨认",9,end+3,MINT);
            text(m,"记录后显示测量结果",9,end+15,GREY);
        } else if (row != null) {
            Gate gate = row.thresholdGate();
            String name = row.gate() == Gate.EXIT || row.gate() == Gate.DOOR || row.gate() == Gate.DEAD_END || row.pass() ? gate.label : "房型";
            text(m,(selected+1)+"/"+rows.size()+"   "+name+"   "+settings.display(gate)
                    +"   "+msr(1/settings.value(gate))+" msr",9,end+3,0xFFFFFF);
            if (row.evidence() != null) {
                var cue = row.evidence();
                text(m,"由"+cue.side()+"侧口认出  "+msr(cue.effective())+" msr  "+settings.display(Gate.COR_SIDE),9,end+15,MINT);
            } else text(m,"原始 "+msr(row.raw())+"   短边 "+msr(row.shortAngle())+" mrad",9,end+15,GREY);
        } else text(m,room == null ? "需要本轮生成的房间数据" : "没有可测的下游出口",9,end+3,GREY);
        if (room != null) {
            String hint = aligned() ? "眼点与玩家重合" : "眼点偏移";
            if (row != null && view == View.ENTER && !row.eye().equals(scan.eye(room, view, live))) {
                String offset = switch (room.code()) {
                    case "FIV" -> "前二上一";
                    case "COR" -> "入口侧一格";
                    default -> "出口侧一格";
                };
                hint = offset + (aligned() ? " · 重合" : " · 偏移");
            }
            if (rows.size() > n) hint += "    "+(first+1)+"–"+(first+n)+"/"+rows.size()+"  滚轮翻阅";
            text(m,hint,9,end+27,aligned()?GREY:AMBER);
        }
        String key = MapControls.TUNE.getBoundKeyLocalizedText().getString();
        text(m,key+" 调参 / 标注    "+MapControls.SIGHT.getBoundKeyLocalizedText().getString()+" 关闭",9,end+39,MINT);
    }

    private static void error(String message, Exception e) {
        LogManager.getLogger("SightTuner").warn(message, e);
        if (mc().player != null) mc().player.sendMessage(new LiteralText(message), false);
    }
    private static void loadEnvironment(SightSettings target) {
        var caps = EyeInsideRuntime.get().getCapabilities();
        var env = caps == null ? null : caps.findEnvironment("far_sighted");
        target.environmentRules = env != null && EyeInsideSettings.farSighted();
        if (!target.environmentRules) return;
        var values = EyeInsideSettings.loadValues(EyeInsideSettings.environmentScopeKey(env.id), env.config);
        for (Gate gate : Gate.values()) if (values.containsKey(gate.name()))
            target.set(gate,values.get(gate.name()).getAsDouble());
    }

    static void report() {
        MapRun run = MapRun.active;
        if (run == null || !permitted()) return;
        var player = mc().player;
        var cfg = new SightSettings();
        loadEnvironment(cfg);
        if (!cfg.environmentRules) {
            player.sendMessage(new LiteralText("请先选择 Far Sighted"),true);
            return;
        }
        var model = new SightScan(run.plan,run.failedAttempts,cfg,SightTuner::state);
        Room here = run.plan.rooms.get(run.currentRoom());
        if (here == null) return;
        Point position = new Point(player.getX(),player.getEyeY(),player.getZ());
        var gson = new Gson();
        JsonObject data = new JsonObject();
        data.addProperty("timestamp",Instant.now().toString());
        data.addProperty("worldSeed",Long.toString(run.worldSeed));
        data.addProperty("chunkX",run.chunkX());
        data.addProperty("chunkZ",run.chunkZ());
        data.addProperty("room",Long.toUnsignedString(here.id()));
        data.addProperty("stop_at_portal",EyeInsideSettings.stopAtPortal());
        data.addProperty("yaw",player.yaw);
        data.addProperty("pitch",player.pitch);
        data.addProperty("fov",mc().options.fov);
        data.add("settings",gson.toJsonTree(cfg.properties()));
        var report = run.report();
        JsonArray events = new JsonArray(), applied = new JsonArray();
        for (var e : report.raw()) events.add(e.json());
        for (var e : report.applied()) applied.add(e.json());
        data.add("events",events);
        data.add("applied_events",applied);
        JsonObject grants = new JsonObject();
        report.rooms().forEach((key,value) -> grants.addProperty(Long.toUnsignedString(key),value.name()));
        data.add("map_view",grants);
        for (View v : View.values()) {
            Point eye = model.eye(here,v,position);
            JsonObject sample = new JsonObject();
            sample.add("eye",gson.toJsonTree(eye));
            sample.add("measurements",gson.toJsonTree(model.scan(here,v,position)));
            data.add(v.name(),sample);
        }
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("sight-reports.jsonl"),data+"\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            player.sendMessage(new LiteralText("已保存到 sight-reports.jsonl"),true);
        } catch (IOException e) { error("保存现场失败",e); }
    }

    static boolean save() {
        try {
            if (settings.environmentRules) {
                var runtime = EyeInsideRuntime.get();
                var env = runtime.getCapabilities().findEnvironment("far_sighted");
                String scope = EyeInsideSettings.environmentScopeKey(env.id);
                var values = EyeInsideSettings.loadValues(scope,env.config);
                for (Gate g : Gate.values()) values.put(g.name(),new JsonPrimitive(settings.requested(g)));
                EyeInsideSettings.saveValues(scope,env.config,values);
                runtime.applyEnvironment();
            } else settings.save(file());
            return true;
        }
        catch (IOException e) { error("远视配置保存失败",e); return false; }
    }

    static boolean label(boolean visible) {
        Row r = target();
        if (!permitted() || r == null || !aligned() || r.result().equals("未加载")) return false;
        JsonObject data = new JsonObject();
        data.addProperty("timestamp", Instant.now().toString());
        data.addProperty("geometry", 2);
        if (scene != null) data.addProperty("scene", scene);
        data.addProperty("visible", visible);
        data.addProperty("seed", Long.toString(seed));
        data.addProperty("blind", concealed());
        data.addProperty("targetX", r.face().center().x());
        data.addProperty("targetY", r.face().center().y());
        data.addProperty("targetZ", r.face().center().z());
        data.addProperty("view", view.name());
        data.addProperty("yaw", mc().player.yaw);
        data.addProperty("pitch", mc().player.pitch);
        data.addProperty("fov", mc().options.fov);
        Point eye = r.eye();
        data.addProperty("eyeX", eye.x()); data.addProperty("eyeY", eye.y()); data.addProperty("eyeZ", eye.z());
        data.addProperty("parent", Long.toUnsignedString(r.parent()));
        data.addProperty("path", r.path());
        data.addProperty("slot", r.slot().index());
        data.addProperty("control", r.slot().control());
        data.addProperty("gate", r.gate().name());
        data.addProperty("min_angle_rad",r.shortAngle());
        data.addProperty("raw_sr", r.raw());
        data.addProperty("effective_sr", r.effective());
        data.addProperty("threshold_gate", r.thresholdGate().name());
        data.addProperty("threshold_sr", 1/settings.value(r.thresholdGate()));
        if (r.evidence() != null) {
            data.addProperty("via_side", r.evidence().side());
            data.addProperty("side_effective_sr", r.evidence().effective());
            data.addProperty("side_threshold_sr", 1/settings.value(Gate.COR_SIDE));
        }
        data.addProperty("pass", r.pass());
        data.addProperty("result", r.result());
        data.add("settings",new Gson().toJsonTree(settings.properties()));
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("sight-labels.jsonl"), data+"\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            reviewed = true;
            updateMarker();
            return true;
        } catch (IOException e) { error("标注保存失败",e); return false; }
    }
}
