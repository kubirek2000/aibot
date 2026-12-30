package pl.aibot.behavior;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.WindChargeEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import pl.aibot.core.*;
import pl.aibot.util.Look;

/**
 * Przeciwnik wyżej tuż po Wind Charge lub perle (pearl catch): spada na nas z maczugą
 * albo włócznią. Z bliska tarcza i odsuwanie, dalej sprint i czasem skok.
 */
public class EvadeBehavior implements Behavior {
    private static final double HEIGHT = 1.15, RANGE = 12, SHIELD_RANGE = 5.5;
    private static final int WIND_WINDOW = 32, PEARL_WINDOW = 26; // 1,6 s i 1,3 s

    private long windAt = -1000, pearlAt = -1000;
    private PlayerEntity enemy;

    @Override public BotState state() { return BotState.UCIECZKA; }

    @Override
    public void newWorld() {
        windAt = pearlAt = -1000;
        enemy = null;
    }

    @Override
    public boolean canRun(BotController bot) {
        // Tylko widoczny przeciwnik (sensory sprawdzają linię wzroku)
        if (!(bot.sensors.threat instanceof PlayerEntity p)) return false;
        long now = bot.world.getTime();
        if (p != enemy) { enemy = p; windAt = pearlAt = -1000; }
        for (Entity e : bot.world.getEntities()) {
            if (e.age > 4) continue; // liczy się świeży rzut
            if (e instanceof WindChargeEntity w && w.getOwner() == p) windAt = now;
            else if (e instanceof EnderPearlEntity pearl && pearl.getOwner() == p) pearlAt = now;
        }
        boolean recent = now - windAt <= WIND_WINDOW || now - pearlAt <= PEARL_WINDOW;
        return recent && p.getY() - bot.player.getY() > HEIGHT && bot.player.distanceTo(p) < RANGE;
    }

    @Override
    public void tick(BotController bot) {
        bot.breaker.stop(bot);
        var shield = bot.player.getOffHandStack();
        if (shield.isOf(Items.SHIELD) && !bot.player.getItemCooldownManager().isCoolingDown(shield)
                && bot.player.distanceTo(enemy) < SHIELD_RANGE) {
            // Twarzą do przeciwnika (tarcza chroni tylko z przodu) i krok w tył
            Look.at(bot.player, enemy.getEyePos(), 60f);
            if (bot.player.isUsingItem() && !bot.player.getActiveItem().isOf(Items.SHIELD)) {
                bot.interaction.stopUsingItem(bot.player);
            }
            if (!bot.player.isUsingItem()) bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
            bot.input.use = bot.player.isUsingItem();
            bot.navigator.backOff(bot, enemy.getEntityPos());
            bot.input.sprint = false;
        } else {
            lower(bot);
            bot.navigator.fleeFrom(bot, enemy.getEntityPos());
            if (bot.player.isOnGround() && bot.input.forward && Math.random() < 0.15) bot.input.jump = true;
        }
    }

    private void lower(BotController bot) {
        if (bot.player == null || bot.interaction == null || !bot.player.isUsingItem()
                || !bot.player.getActiveItem().isOf(Items.SHIELD)) return;
        bot.interaction.stopUsingItem(bot.player);
        bot.input.use = false;
    }

    @Override public void stop(BotController bot) { lower(bot); }
}
