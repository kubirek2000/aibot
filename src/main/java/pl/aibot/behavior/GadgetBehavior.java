package pl.aibot.behavior;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.util.Look;

/** Przedmioty w meczu: wind charge, perła w pościgu, łuk i kusza. */
public class GadgetBehavior implements Behavior {
    private long nextWind, nextPearl, nextShot;
    private Item drawing;       // łuk lub kusza, którą właśnie naciągamy
    private int drawTicks;

    private enum Action { NONE, WIND, PEARL, SHOOT }

    @Override public BotState state() { return BotState.GADZET; }

    @Override
    public void newWorld() {
        nextWind = nextPearl = nextShot = 0;
        drawing = null;
    }

    @Override
    public boolean canRun(BotController bot) {
        return pick(bot) != Action.NONE;
    }

    private Action pick(BotController bot) {
        if (!bot.duels.inMatch() && !(bot.sensors.target instanceof PlayerEntity)) return Action.NONE;
        if (drawing != null) return Action.SHOOT;
        if (bot.player.isUsingItem()) return Action.NONE; // nie przerywamy jedzenia
        long now = bot.world.getTime();
        boolean sword = SurvivalBehavior.swordInHand(bot);
        LivingEntity t = bot.sensors.target;
        double dist = t == null ? Double.MAX_VALUE : bot.player.distanceTo(t);
        float hp = bot.player.getHealth();

        // Chcemy się leczyć, a przeciwnik stoi obok: wybijamy się w górę
        if (!sword && now >= nextWind && hp <= 10 && dist < 4 && bot.player.isOnGround()
                && bot.inventory.hasHeal(bot) && has(bot, Items.WIND_CHARGE)) return Action.WIND;
        if (bot.retreating()) return Action.NONE; // nie rzucamy pereł w stronę przeciwnika
        if (t == null || hp <= 12 || !bot.player.canSee(t)) return Action.NONE;
        if (!sword && now >= nextPearl && dist > 16 && dist < 40 && has(bot, Items.ENDER_PEARL)) return Action.PEARL;
        if (now >= nextShot && dist > 16 && dist < 40 && !t.isBlocking() && rangedWeapon(bot) != null) {
            return Action.SHOOT;
        }
        return Action.NONE;
    }

    @Override
    public void tick(BotController bot) {
        long now = bot.world.getTime();
        switch (pick(bot)) {
            case WIND -> {
                if (!SurvivalBehavior.hold(bot, Items.WIND_CHARGE)) return;
                bot.player.setPitch(90f);
                bot.input.jump = true;
                bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
                nextWind = now + 100;
            }
            case PEARL -> {
                if (!SurvivalBehavior.hold(bot, Items.ENDER_PEARL)) return;
                aim(bot, bot.sensors.target.getEntityPos(), 1.5, 0.03);
                bot.duels.expectTeleport(); // inaczej teleport wyglądałby jak powrót do lobby
                bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
                nextPearl = now + 200;
            }
            case SHOOT -> shoot(bot);
            default -> {}
        }
    }

    private void shoot(BotController bot) {
        LivingEntity t = bot.sensors.target;
        Item weapon = drawing != null ? drawing : rangedWeapon(bot);
        // Cel zniknął albo podszedł: chowamy łuk i wracamy do walki wręcz
        if (t == null || weapon == null || bot.player.distanceTo(t) < 10
                || !SurvivalBehavior.hold(bot, weapon)) {
            cancel(bot);
            return;
        }
        Vec3d point = t.getBoundingBox().getCenter()
                .add(t.getVelocity().multiply(bot.player.distanceTo(t) / 3.0, 0, bot.player.distanceTo(t) / 3.0));
        boolean crossbow = weapon == Items.CROSSBOW;
        if (crossbow && charged(bot.player.getMainHandStack())) {
            aim(bot, point, 3.15, 0.05);
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            finishShot(bot);
            return;
        }
        Look.at(bot.player, point, 40f);
        if (drawing == null) {
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            if (!bot.player.isUsingItem()) { finishShot(bot); return; }
            drawing = weapon;
            drawTicks = 0;
        }
        bot.input.use = true;
        if (++drawTicks >= (crossbow ? 28 : 22)) {
            if (!crossbow) aim(bot, point, 3.0, 0.05);
            bot.interaction.stopUsingItem(bot.player);
            bot.input.use = false;
            drawing = null;
            if (!crossbow) finishShot(bot);
        }
    }

    private void finishShot(BotController bot) {
        drawing = null;
        nextShot = bot.world.getTime() + 100; // między strzałami bot goni i bije
    }

    private void cancel(BotController bot) {
        // Zmiana slotu przerywa naciąganie bez wystrzału
        if (drawing != null) bot.inventory.selectWeapon(bot);
        finishShot(bot);
    }

    /** Ustawia celownik tak, żeby pocisk o danej prędkości i grawitacji doleciał do punktu. */
    private static void aim(BotController bot, Vec3d point, double speed, double gravity) {
        Vec3d eye = bot.player.getEyePos();
        double dx = point.x - eye.x, dz = point.z - eye.z, dy = point.y - eye.y;
        double flat = Math.hypot(dx, dz);
        double best = 0, error = Double.MAX_VALUE;
        for (int deg = -45; deg <= 45; deg++) {
            double vx = speed * Math.cos(Math.toRadians(deg)), vy = speed * Math.sin(Math.toRadians(deg));
            double x = 0, y = 0;
            for (int i = 0; i < 120 && x < flat; i++) {
                x += vx;
                y += vy;
                vx *= 0.99;
                vy = vy * 0.99 - gravity;
            }
            double e = Math.abs(y - dy) + Math.max(0, flat - x) * 2;
            if (e < error) { error = e; best = deg; }
        }
        bot.player.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        bot.player.setPitch((float) -best);
    }

    private Item rangedWeapon(BotController bot) {
        if (!bot.config.bow) return null;
        ItemStack held = bot.player.getMainHandStack();
        boolean arrows = has(bot, Items.ARROW) || has(bot, Items.SPECTRAL_ARROW) || has(bot, Items.TIPPED_ARROW)
                || bot.player.getOffHandStack().isOf(Items.ARROW);
        if (held.isOf(Items.CROSSBOW) && charged(held)) return Items.CROSSBOW;
        if (!arrows) return null;
        if (has(bot, Items.CROSSBOW)) return Items.CROSSBOW;
        return has(bot, Items.BOW) ? Items.BOW : null;
    }

    private static boolean charged(ItemStack s) {
        ChargedProjectilesComponent c = s.get(DataComponentTypes.CHARGED_PROJECTILES);
        return c != null && !c.isEmpty();
    }

    private static boolean has(BotController bot, Item item) {
        return SurvivalBehavior.find(bot, item) >= 0;
    }

    @Override
    public void stop(BotController bot) {
        if (drawing != null && bot.player != null) bot.inventory.selectWeapon(bot);
        drawing = null;
    }
}
