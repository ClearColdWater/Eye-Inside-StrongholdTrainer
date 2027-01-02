package io.github.mjtb49.strongholdtrainer.map;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import org.lwjgl.glfw.GLFW;

import static io.github.mjtb49.strongholdtrainer.map.SightSettings.Gate;
import static io.github.mjtb49.strongholdtrainer.map.SightTuner.*;

/** Leave the center of the game visible while tuning the selected measurement. */
final class SightScreen extends Screen {
    private Gate edit = Gate.EXIT;
    private TextFieldWidget input;
    private String status = "";
    private int x;

    SightScreen() { super(new LiteralText("远视实验")); }
    private void button(int offset, int y, int w, String name, Runnable click) {
        addButton(new ButtonWidget(x+offset,y,w,18,new LiteralText(name), b -> click.run()));
    }
    private void changeGate(Gate g) {
        edit = g;
        status = "";
        input.setText(SightSettings.number(settings.requested(g)));
    }
    private void choose() {
        var row = target();
        if (row != null) changeGate(masked() ? Gate.EXIT : row.thresholdGate());
    }
    private void chooseStep(int by) { step(by); choose(); }
    private void update() {
        invalidate();
        refresh();
        changeGate(edit);
        status = save() ? "已保存" : "保存失败";
    }
    private Gate presetGate() { return edit == Gate.COR_SIDE ? Gate.COR_SIDE : Gate.EXIT; }
    private void preset(int value) { edit = presetGate(); settings.set(edit,value); update(); }
    private void apply() {
        try {
            if (settings.set(edit,Double.parseDouble(input.getText()))) { update(); return; }
        } catch (NumberFormatException ignored) {}
        status = "请输入有效数值，最小为 1";
    }
    private void mark(boolean yes) {
        boolean reveal = masked();
        if (!label(yes)) { status = "请选择与玩家重合的有效目标"; return; }
        if (reveal) choose();
        status = yes ? "已记录  能认出" : "已记录  认不出";
    }
    @Override protected void init() {
        x = width-138;
        button(0,21,65,"上一项",() -> chooseStep(-1));
        button(67,21,65,"下一项",() -> chooseStep(1));
        button(0,41,65,"能认出",() -> mark(true));
        button(67,41,65,"认不出",() -> mark(false));
        button(0,61,65,"换眼点",() -> { cycleView(); choose(); });
        button(67,61,65,"切换标框",SightTuner::toggleOutline);
        button(0,96,32,"1/144",() -> preset(144));
        button(33,96,32,"1/256",() -> preset(256));
        button(66,96,32,"1/384",() -> preset(384));
        button(99,96,33,"1/512",() -> preset(512));
        button(0,119,19,"<",() -> changeGate(Gate.values()[Math.floorMod(edit.ordinal()-1,Gate.values().length)]));
        button(113,119,19,">",() -> changeGate(Gate.values()[(edit.ordinal()+1)%Gate.values().length]));
        input = new TextFieldWidget(textRenderer,x+2,153,77,16,new LiteralText("分母或倍数"));
        input.setMaxLength(14);
        children.add(input);
        if (target() == null) changeGate(edit); else choose();
        button(83,152,49,"应用",this::apply);
        button(0,199,42,"初值",() -> { settings.reset(); update(); });
        button(44,199,44,"盲测",() -> { toggleBlind(); choose(); });
        button(90,199,42,"返回",this::onClose);
    }
    // A spectator teleport can precede distant chunks. Let the lab finish loading behind the UI.
    @Override public boolean isPauseScreen() { return !inLab(); }

    @Override public void tick() {
        if (!active()) { onClose(); return; }
        input.tick();
    }
    @Override public void render(MatrixStack m, int mx, int my, float delta) {
        if (!active()) return;
        fill(m,x-4,5,x+136,233,0xE5101823);
        text(m,modeLabel()+"  选择左表  "+(outlined()?"标框开":"标框关"),x,10,MINT);
        text(m,(presetGate()==Gate.COR_SIDE?"走廊侧口":"常规出口")+"门槛  "+settings.display(presetGate()),x,84,GREY);
        String name = edit.label;
        text(m,name,x+66-textRenderer.getWidth(name)/2,124,0xFFFFFF);
        text(m,edit==Gate.PENALTY?"惩罚倍数":edit==Gate.WIDTH?"弧度分母，0 关闭":"分母越大，越容易认出",x,141,GREY);
        input.render(m,mx,my,delta);
        text(m,"生效 "+settings.display(edit)+(settings.value(edit)!=settings.requested(edit)?"  随出口":""),x,175,MINT);
        text(m,textRenderer.trimToWidth(status,132),x,187,AMBER);
        text(m,"只影响预览，不改变采样",x,220,GREY);
        super.render(m,mx,my,delta);
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if (button == 0 && pick(mx,my)) { choose(); return true; }
        return super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseScrolled(double mx,double my,double delta) {
        if (delta != 0) chooseStep(delta>0?-1:1);
        return true;
    }
    @Override public boolean keyPressed(int key,int scancode,int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { apply(); return true; }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            chooseStep(key==GLFW.GLFW_KEY_UP?-1:1);
            return true;
        }
        if (MapControls.TUNE.matchesKey(key,scancode)) { onClose(); return true; }
        return super.keyPressed(key,scancode,modifiers);
    }
}
