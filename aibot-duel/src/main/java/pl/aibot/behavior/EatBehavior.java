package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Hand;
import pl.aibot.core.*;
import pl.aibot.util.Look;

/** Jedzenie i picie mikstur, w razie potrzeby z jednoczesnym wycofywaniem. */
public class EatBehavior implements Behavior {
    private boolean eating;
    private int ticks, retryDelay;
    private boolean recovering; // leczymy się: min. 2 porcje i co najmniej 6 serc
    private int portions;

    @Override public BotState state() { return BotState.JEDZENIE; }

    @Override
    public boolean canRun(BotController bot) {
        if (eating) return true;
        if (retryDelay > 0) { retryDelay--; return false; }
        float hp = bot.player.getHealth();
        if (hp <= 10 && !recovering && bot.inventory.hasHeal(bot)) { recovering = true; portions = 0; }
        if (recovering) {
            if ((portions < 2 || (!bot.config.pvp && hp < 12)) && bot.inventory.hasHeal(bot)) return true;
            recovering = false;
            bot.retreatUntil = bot.world.getTime() + 100; // po leczeniu 5 s ucieczki
        }
        if (preGap(bot)) return true;
        int food = bot.player.getHungerManager().getFoodLevel();
        LivingEntity t = bot.sensors.threat;
        // W walce leczy się wcześniej (złote jabłko, mikstura)
        if (!bot.config.pvp && hp <= 12 && !bot.player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.REGENERATION)
                && bot.inventory.hasHeal(bot)) return true;
        // Wróg tuż obok i zdrowie w normie: najpierw walka
        if (t != null && hp > 8 && bot.player.squaredDistanceTo(t) < 16) return false;
        if (hp <= 8 && bot.inventory.hasHeal(bot)) return true;
        return (food <= 14 || (hp < 14 && food < 20)) && bot.inventory.hasFood(bot);
    }

    /** Gapple na zapas w meczu, gdy przeciwnik jest jeszcze daleko. */
    private boolean preGap(BotController bot) {
        LivingEntity t = bot.sensors.threat;
        return (bot.duels.inMatch() || bot.config.pvp)
                && !bot.player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.ABSORPTION)
                && (t == null || bot.player.squaredDistanceTo(t) > 64)
                && SurvivalBehavior.find(bot, net.minecraft.item.Items.GOLDEN_APPLE) >= 0;
    }

    @Override
    public void tick(BotController bot) {
        if (!eating) {
            boolean healing = (recovering || bot.player.getHealth() <= 12 || preGap(bot)) && bot.inventory.hasHeal(bot);
            if (!bot.inventory.selectConsumable(bot, healing)) { retryDelay = 20; return; }
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            if (!bot.player.isUsingItem()) { retryDelay = 20; return; }
            eating = true;
            ticks = 0;
        }
        if (!bot.player.isUsingItem() || ++ticks > 80) {
            if (recovering && ticks >= 25) portions++; // porcja zjedzona do końca
            stop(bot);
            retryDelay = recovering ? 1 : 10; // drugie jabłko od razu
            return;
        }
        bot.input.use = true; // trzymamy PPM, inaczej gra przerwie jedzenie
        LivingEntity t = bot.sensors.threat;
        if (t != null && bot.player.squaredDistanceTo(t) < 100) {
            Look.at(bot.player, t.getEyePos(), 30f);
            bot.navigator.fleeFrom(bot, t.getEntityPos());
        }
    }

    @Override
    public void stop(BotController bot) {
        if (eating && bot.player != null && bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
        eating = false;
    }
}
