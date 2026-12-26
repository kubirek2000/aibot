package pl.aibot.behavior;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import pl.aibot.core.*;
import pl.aibot.util.Look;
import pl.aibot.util.Sensors;

/**
 * Tarcza: podnoszona na pociski i między własnymi ciosami.
 * Gdy cios się naładuje, stan się kończy i WALKA uderza.
 */
public class DefenseBehavior implements Behavior {
    private boolean raised;

    @Override public BotState state() { return BotState.OBRONA; }

    @Override
    public boolean canRun(BotController bot) {
        ItemStack shield = bot.player.getOffHandStack();
        if (!shield.isOf(Items.SHIELD) || bot.player.getItemCooldownManager().isCoolingDown(shield)) return false;
        if (bot.sensors.projectile != null) return true;
        LivingEntity t = bot.sensors.threat;
        if (t == null) return false;
        // Przeciwnik napina łuk lub ładuje kuszę/trójząb
        if (t.isUsingItem() && isRanged(t.getActiveItem())) return true;
        if (t instanceof net.minecraft.entity.player.PlayerEntity) {
            // Tarcza, gdy skacze na kryta albo mamy mało HP; nigdy przeciw siekierze (zbiłby ją)
            if (t.getMainHandStack().isIn(net.minecraft.registry.tag.ItemTags.AXES) || t.isBlocking()
                    || Sensors.reachDistance(bot, t) >= 3.5
                    || (t.isOnGround() && bot.player.getHealth() > 10)) return false;
            bot.inventory.selectWeapon(bot);
            return bot.player.getAttackCooldownProgress(0.5f) < 0.8f;
        }
        if (Sensors.reachDistance(bot, t) >= 3.5) return false;
        bot.inventory.selectWeapon(bot); // cooldown liczymy dla broni
        return bot.player.getAttackCooldownProgress(0.5f) < 0.9f;
    }

    private static boolean isRanged(ItemStack s) {
        return s.isOf(Items.BOW) || s.isOf(Items.CROSSBOW) || s.isOf(Items.TRIDENT);
    }

    @Override
    public void tick(BotController bot) {
        Entity source = bot.sensors.projectile != null ? bot.sensors.projectile : bot.sensors.threat;
        if (source == null) return;
        Look.at(bot.player, source.getBoundingBox().getCenter(), 60f);
        if (!bot.player.isUsingItem()) bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
        bot.input.use = bot.player.isUsingItem();
        raised = true;
        LivingEntity t = bot.sensors.threat;
        if (t != null && Sensors.reachDistance(bot, t) < 1.8) bot.navigator.fleeFrom(bot, t.getEntityPos());
    }

    @Override
    public void stop(BotController bot) {
        if (raised && bot.player != null && bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
        raised = false;
    }
}
