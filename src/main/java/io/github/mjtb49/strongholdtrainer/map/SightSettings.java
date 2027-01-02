package io.github.mjtb49.strongholdtrainer.map;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Properties;

final class SightSettings {
    enum Gate {
        EXIT("出口",768), COR_SIDE("走廊侧口",1000), DOOR("门态",4096), PENALTY("门窗惩罚",2.5),
        COR("可分支走廊",192), SQU("十字厅",640), FIV("五岔",1024),
        PRI("监狱",64), STA("直梯",64), CHE("箱子走廊",64),
        LEF("左转",36), RIG("右转",36), SPI("螺旋梯",36),
        LIB("图书馆",4096), POR("传送门房",2304), SMA("短廊",25), NONE("实墙",25), WIDTH("最小角宽",160),
        DEAD_END("死胡同",64);
        final String label;
        final double initial;
        Gate(String label, double initial) { this.label = label; this.initial = initial; }
        static Gate type(String code) { return valueOf(code.equals("SPI*") ? "SPI" : code); }
    }

    private final EnumMap<Gate,Double> values = new EnumMap<>(Gate.class);
    SightSettings() { reset(); }

    boolean environmentRules;
    void reset() { for (Gate g : Gate.values()) values.put(g, g.initial); }
    double requested(Gate g) { return values.get(g); }
    double value(Gate g) {
        // A visible five-way slot must imply its parent. Only FIV needs this bound.
        return g == Gate.FIV ? Math.max(requested(g), requested(Gate.EXIT)) : requested(g);
    }
    boolean set(Gate g, double v) {
        if (!Double.isFinite(v) || (v < 1 && !(g == Gate.WIDTH && v == 0)) || v > (g == Gate.PENALTY ? 1000 : 100000000)) return false;
        values.put(g, v);
        return true;
    }
    static String number(double d) {
        return String.format(Locale.ROOT, "%.6f", d).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
    String display(Gate g) { return g == Gate.WIDTH && value(g) == 0 ? "关闭" : (g == Gate.PENALTY ? "×" : "1/") + number(value(g)); }

    Properties properties() {
        Properties p = new Properties();
        for (Gate g : Gate.values()) p.setProperty(g.name(), String.valueOf(requested(g)));
        return p;
    }
    void load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
        SightSettings draft = new SightSettings();
        for (Gate g : Gate.values()) {
            if (p.containsKey(g.name()) && !draft.set(g, Double.parseDouble(p.getProperty(g.name()))))
                throw new IllegalArgumentException("Invalid " + g.name());
        }
        values.putAll(draft.values);
    }
    void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer out = Files.newBufferedWriter(temp)) {
            properties().store(out, "Solid angle denominators (sr). PENALTY is a multiplier. FIV uses max(value, EXIT).");
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
