package pl.aibot.behavior;

import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import pl.aibot.core.*;

/** Naprawa zbroi z Naprawą (Mending): butelki XP w drugiej ręce, rzut pod siebie i ucieczka. */
public class RepairBehavior implements Behavior {
    private static final int START = 120, GOAL = 360;
    private boolean repairing;
    private int delay;

    @Override public BotState state() { return BotState.NAPRAWA; }

    /** Gdy trwa naprawa, nie wolno automatycznie zakładać tarczy. */
    public boolean isRepairing() { return repairing; }

    @Override
    public boolean canRun(BotController bot) {
        // Przeciwnik blisko: najpierw walka, mendujemy dopiero po zrobieniu dystansu
        if (bot.sensors.target instanceof net.minecraft.entity.player.PlayerEntity
                && bot.player.squaredDistanceTo(bot.sensors.target) < 100) {
            repairing = false;
            return false;
        }
        boolean wanted = bot.player.getHealth() > 8 && needs(bot, repairing ? GOAL : START)
                && (bot.player.getOffHandStack().isOf(Items.EXPERIENCE_BOTTLE) || find(bot) >= 0);
        if (!wanted) repairing = false;
        return wanted;
    }

    /** Czy któraś część zbroi z Naprawą ma mniej wytrzymałości niż podany próg. */
    private boolean needs(BotController bot, int limit) {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack s = bot.player.getEquippedStack(slot);
            if (!s.isDamageable() || s.getEnchantments().getEnchantments().stream()
                    .noneMatch(e -> e.matchesKey(Enchantments.MENDING))) continue;
            int left = s.getMaxDamage() - s.getDamage();
            if (left < Math.min(limit, s.getMaxDamage() - 3)) return true; // słabsza zbroja: prawie pełna
        }
        return false;
    }

    private int find(BotController bot) {
        for (int i = 0; i < 36; i++) {
            if (bot.player.getInventory().getStack(i).isOf(Items.EXPERIENCE_BOTTLE)) return i;
        }
        return -1;
    }

    @Override
    public void tick(BotController bot) {
        repairing = true;
        bot.breaker.stop(bot);
        if (bot.sensors.threat != null) bot.navigator.fleeFrom(bot, bot.sensors.threat.getEntityPos());
        bot.player.setPitch(90f);
        if (delay > 0) { delay--; return; }

        if (!bot.player.getOffHandStack().isOf(Items.EXPERIENCE_BOTTLE)) {
            if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return;
            int i = find(bot);
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, i < 9 ? 36 + i : i, 40,
                    SlotActionType.SWAP, bot.player);
            delay = 3;
            return;
        }
        bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
        delay = 3;
    }

    @Override public void stop(BotController bot) { delay = 0; }
}
