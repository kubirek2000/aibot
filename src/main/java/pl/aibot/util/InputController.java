package pl.aibot.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;

/** Zbiera decyzje o klawiszach z jednego ticku i nakłada je na grę. */
public class InputController {
    public boolean forward, back, left, right, jump, sprint, use;

    public void clear() {
        forward = back = left = right = jump = sprint = use = false;
    }

    public void apply(MinecraftClient mc) {
        GameOptions o = mc.options;
        o.forwardKey.setPressed(forward);
        o.backKey.setPressed(back);
        o.leftKey.setPressed(left);
        o.rightKey.setPressed(right);
        o.jumpKey.setPressed(jump);
        o.sprintKey.setPressed(sprint);
        o.useKey.setPressed(use);
    }

    public void releaseAll(MinecraftClient mc) {
        clear();
        apply(mc);
        mc.options.attackKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
    }
}
