package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Hand;
import pl.aibot.core.*;
import pl.aibot.util.Look;

/** Jedzenie i picie mikstur, w razie potrzeby z jednoczesnym wycofywaniem. */
public class EatBehavior implements Behavior {
    private boolean eating;
    private int ticks, retryDelay;
    private net.minecraft.util.math.Vec3d enemyPos;
    private LivingEntity watched;
    private long activeAt;
    private boolean recovering; // leczymy się: min. 2 porcje i co najmniej 6 serc
    private int portions;

    @Override public BotState state() { return BotState.JEDZENIE; }

    @Override
    public boolean canRun(BotController bot) {
        watch(bot);
        if (eating) return true;
        if (retryDelay > 0) { retryDelay--; return false; }
        float hp = bot.player.getHealth();
        if (hp <= 10 && !recovering && bot.inventory.hasHeal(bot)) { recovering = true; portions = 0; }
        if (recovering) {
            if ((portions < 2 || (!bot.config.pvp && hp < 12)) && bot.inventory.hasHeal(bot)) return true;
            recovering = false;
            bot.retreatUntil = bot.world.getTime() + 100; // po leczeniu 5 s ucieczki
        }
        if (preGap(bot) || weaker(bot)) return true;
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

    @Override public void newWorld() { watched = null; enemyPos = null; activeAt = 0; }

    /** Zapamiętuje, kiedy przeciwnik ostatnio coś robił: bił, strzelał lub się zbliżał. */
    private void watch(BotController bot) {
        LivingEntity t = bot.sensors.target;
        if (t == null) { watched = null; return; }
        long now = bot.world.getTime();
        var pos = t.getEntityPos();
        var me = bot.player.getEntityPos();
        if (t != watched || t.handSwinging || t.isUsingItem() || bot.player.hurtTime > 0
                || enemyPos.distanceTo(me) - pos.distanceTo(me) > 0.08) activeAt = now;
        watched = t;
        enemyPos = pos;
    }

    private boolean passive(BotController bot) {
        return watched != null && bot.world.getTime() - activeAt >= 30; // 1,5 s bezczynności
    }

    /** Gracz ma wyraźnie (o 2 serca) więcej HP, a my mamy złote jabłko. */
    private boolean weaker(BotController bot) {
        if (!(bot.sensors.target instanceof net.minecraft.entity.player.PlayerEntity t)) return false;
        return t.getHealth() + t.getAbsorptionAmount()
                - bot.player.getHealth() - bot.player.getAbsorptionAmount() >= 4
                && !bot.player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.REGENERATION)
                && SurvivalBehavior.find(bot, net.minecraft.item.Items.GOLDEN_APPLE) >= 0;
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
            boolean healing = (recovering || bot.player.getHealth() <= 12 || preGap(bot) || weaker(bot)) && bot.inventory.hasHeal(bot);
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
            // Bierny przeciwnik albo walka w lawie: nie uciekamy, jemy idąc na niego
            if (passive(bot) && !bot.retreating() || SurvivalBehavior.lavaFight(bot, t)) {
                Look.at(bot.player, t.getEyePos(), 30f);
                bot.input.forward = bot.player.squaredDistanceTo(t) > 6;
                if (bot.player.isInLava()) bot.input.jump = true;
            } else bot.navigator.fleeFrom(bot, t.getEntityPos());
        }
    }

    @Override
    public void stop(BotController bot) {
        if (eating && bot.player != null && bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
        eating = false;
    }
}
