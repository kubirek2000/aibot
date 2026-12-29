package pl.aibot.behavior;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import pl.aibot.core.*;
import pl.aibot.util.Look;

import java.util.function.BiPredicate;

/** Rzuca pod siebie miotane mikstury, a gdy przeciwnik jest daleko, pije buffy. */
public class PotionBehavior implements Behavior {
    private static final int SLOT = 6;
    private int cooldown, ticks;
    private Item throwing;          // miotana mikstura, którą właśnie rzucamy
    private boolean drinking;

    @Override public BotState state() { return BotState.MIKSTURA; }

    @Override
    public boolean canRun(BotController bot) {
        if (throwing != null || drinking) return true;
        if (cooldown > 0) { cooldown--; return false; }
        if (bot.sensors.threat != null && find(bot, this::useful) >= 0) return true;
        return canDrink(bot) && find(bot, this::drinkable) >= 0;
    }

    /** Pijemy tylko, gdy to mecz lub PvP i nikt nie stoi bliżej niż 8 kratek. */
    private boolean canDrink(BotController bot) {
        var t = bot.sensors.threat;
        return !bot.player.isUsingItem() && (bot.duels.inMatch() || bot.config.pvp || t != null)
                && (t == null || bot.player.squaredDistanceTo(t) > 64);
    }

    private int find(BotController bot, BiPredicate<BotController, ItemStack> wanted) {
        for (int i = 0; i < 36; i++) {
            if (wanted.test(bot, bot.player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private boolean useful(BotController bot, ItemStack s) {
        return s.isOf(Items.SPLASH_POTION) && needed(bot, s);
    }

    /** Zwykłe butelki z buffami; leczące pije już JEDZENIE. */
    private boolean drinkable(BotController bot, ItemStack s) {
        if (!s.isOf(Items.POTION)) return false;
        PotionContentsComponent potion = s.get(DataComponentTypes.POTION_CONTENTS);
        if (potion == null) return false;
        for (StatusEffectInstance e : potion.getEffects()) {
            if (e.getEffectType().equals(StatusEffects.INSTANT_HEALTH)
                    || e.getEffectType().equals(StatusEffects.REGENERATION)) return false;
        }
        return needed(bot, s);
    }

    private boolean needed(BotController bot, ItemStack s) {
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

    /** Przenosi przedmiot na slot mikstur i bierze go do ręki. */
    private boolean take(BotController bot, int slot) {
        if (slot < 0) return false;
        if (slot >= 9) {
            if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return false;
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, slot, SLOT,
                    SlotActionType.SWAP, bot.player);
            slot = SLOT;
        }
        bot.player.getInventory().setSelectedSlot(slot);
        return true;
    }

    @Override
    public void tick(BotController bot) {
        if (drinking) {
            bot.input.use = true; // trzymamy PPM do końca butelki
            if (!bot.player.isUsingItem() || ++ticks > 50) stop(bot);
            return;
        }
        if (throwing == null) {
            if (bot.sensors.threat != null && take(bot, find(bot, this::useful))) {
                if (bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
                throwing = bot.player.getMainHandStack().getItem();
                ticks = 0;
            } else if (canDrink(bot) && take(bot, find(bot, this::drinkable))) {
                bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
                drinking = bot.player.isUsingItem();
                bot.input.use = drinking;
                ticks = 0;
                if (!drinking) cooldown = 20;
                return;
            } else {
                cooldown = 10;
                return;
            }
        }
        if (!bot.player.getMainHandStack().isOf(throwing)) { stop(bot); return; }
        // Płynnie w dół i lekko przed siebie (tam biegniemy), rzut gdy kamera zejdzie nisko
        double yaw = Math.toRadians(bot.player.getYaw());
        Look.at(bot.player, bot.player.getEntityPos().add(-Math.sin(yaw) * 0.35, 0, Math.cos(yaw) * 0.35), 45f);
        bot.input.forward = bot.input.sprint = true;
        if (bot.player.getPitch() < 65f && ++ticks < 6) return;
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        throwing = null;
        cooldown = bot.player.getHealth() <= 8 ? 6 : 30; // przy 4 sercach podwójny pot
    }

    @Override
    public void stop(BotController bot) {
        if (drinking) {
            if (bot.player != null && bot.interaction != null && bot.player.isUsingItem()) {
                bot.interaction.stopUsingItem(bot.player);
            }
            bot.input.use = false;
            cooldown = 10;
        }
        drinking = false;
        throwing = null;
    }

    @Override
    public void newWorld() {
        drinking = false;
        throwing = null;
        cooldown = 0;
    }
}
