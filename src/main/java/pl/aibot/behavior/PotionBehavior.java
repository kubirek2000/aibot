package pl.aibot.behavior;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import pl.aibot.core.*;

/** Podczas walki rzuca pod siebie miotane mikstury z dobrymi efektami. */
public class PotionBehavior implements Behavior {
    private static final int SLOT = 6;
    private int cooldown;

    @Override public BotState state() { return BotState.MIKSTURA; }

    @Override
    public boolean canRun(BotController bot) {
        if (cooldown > 0) { cooldown--; return false; }
        return bot.sensors.threat != null && find(bot) >= 0;
    }

    private int find(BotController bot) {
        for (int i = 0; i < 36; i++) {
            if (useful(bot, bot.player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private boolean useful(BotController bot, ItemStack s) {
        if (!s.isOf(Items.SPLASH_POTION)) return false;
        PotionContentsComponent potion = s.get(DataComponentTypes.POTION_CONTENTS);
        if (potion == null) return false;
        boolean needed = false;
        for (StatusEffectInstance e : potion.getEffects()) {
            var type = e.getEffectType();
            if (!type.value().isBeneficial()) return false; // żadnych szkodliwych
            if (type.equals(StatusEffects.INSTANT_HEALTH)) {
                needed |= bot.player.getHealth() <= 12;
            } else if (type.equals(StatusEffects.REGENERATION)) {
                needed |= bot.player.getHealth() <= 14 && !bot.player.hasStatusEffect(type);
            } else if (type.equals(StatusEffects.STRENGTH) || type.equals(StatusEffects.SPEED)
                    || type.equals(StatusEffects.FIRE_RESISTANCE)) {
                needed |= !bot.player.hasStatusEffect(type);
            }
        }
        return needed;
    }

    @Override
    public void tick(BotController bot) {
        int slot = find(bot);
        if (slot < 0) return;
        if (slot >= 9) {
            if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return;
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, slot, SLOT,
                    SlotActionType.SWAP, bot.player);
            slot = SLOT;
        }
        bot.player.getInventory().setSelectedSlot(slot);
        bot.player.setPitch(90f); // pod nogi
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        cooldown = bot.player.getHealth() <= 8 ? 6 : 30; // przy 4 sercach podwójny pot
    }
}
