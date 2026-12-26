package pl.aibot.behavior;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import pl.aibot.core.BotController;

/** Ocena sytuacji w walce z graczem: jak teraz grać. */
final class Brain {
    enum Tactic {
        ATAK,      // mamy przewagę HP: skracamy dystans, sprint hity, jump reset
        NEUTRAL,
        KONTRA,    // mamy mniej HP: trzymamy dystans, czekamy na jego cios (hit select)
        KARANIE    // przeciwnik je, pije albo naciąga łuk: wchodzimy na niego
    }

    private Brain() {}

    static Tactic decide(BotController bot, LivingEntity enemy) {
        if (busy(enemy)) return Tactic.KARANIE;
        float mine = bot.player.getHealth() + bot.player.getAbsorptionAmount();
        float theirs = enemy.getHealth() + enemy.getAbsorptionAmount();
        if (mine - theirs >= 4) return Tactic.ATAK;       // różnica 2 serc
        if (theirs - mine >= 4) return Tactic.KONTRA;
        return Tactic.NEUTRAL;
    }

    private static boolean busy(LivingEntity enemy) {
        if (!enemy.isUsingItem()) return false;
        ItemStack s = enemy.getActiveItem();
        return s.contains(DataComponentTypes.FOOD) || s.isOf(Items.POTION)
                || s.isOf(Items.BOW) || s.isOf(Items.CROSSBOW);
    }
}
