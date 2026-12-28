package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.nav.Terrain;
import pl.aibot.util.Look;

/** Najwyższy priorytet: lawa, ogień, tonięcie, duszenie, creeper, ucieczka przy niskim HP. */
public class SurvivalBehavior implements Behavior {
    private int waterTicks; // > 0: wylaliśmy wodę i czekamy, żeby ją zebrać

    @Override public BotState state() { return BotState.PRZETRWANIE; }

    @Override
    public boolean canRun(BotController bot) {
        return waterTicks > 0 || canDouse(bot) || stuckInWeb(bot) || burning(bot) || drowning(bot) || bot.player.isInsideWall()
                || bot.sensors.fusingCreeper != null || mustRetreat(bot);
    }

    private boolean burning(BotController bot) {
        // Płonący, ale zdrowy bot bez wody w pobliżu walczy dalej (ogień sam zgaśnie)
        if (fireProof(bot)) return false; // z Fire Resistance lawa i ogień nas nie ruszają
        return bot.player.isInLava() || (bot.player.isOnFire()
                && bot.player.getHealth() <= 10 && !fightThroughFire(bot));
    }

    /** Przeciwnik tuż obok i HP powyżej 3 serc: nie marnujemy czasu na gaszenie. */
    private boolean fightThroughFire(BotController bot) {
        LivingEntity t = bot.sensors.target;
        return t instanceof net.minecraft.entity.player.PlayerEntity && bot.player.getHealth() > 6
                && bot.player.squaredDistanceTo(t) < 16;
    }

    private boolean drowning(BotController bot) {
        return bot.player.isSubmergedInWater() && bot.player.getAir() < 100;
    }

    private boolean mustRetreat(BotController bot) {
        LivingEntity t = bot.sensors.threat;
        // Z graczem, którego atakujemy, walczymy do końca (s-tap zamiast ucieczki)
        if (bot.sensors.target instanceof net.minecraft.entity.player.PlayerEntity || bot.config.pvp) return false;
        return t != null && !bot.inventory.hasHeal(bot) && bot.player.getHealth() <= 8 && bot.player.squaredDistanceTo(t) < 49;
    }

    @Override
    public void tick(BotController bot) {
        if (!bot.player.isInsideWall()) bot.breaker.stop(bot);
        if (waterTicks > 0) { // po chwili zbieramy wodę z powrotem do wiadra
            bot.player.setPitch(90f);
            if (--waterTicks == 0 && hold(bot, Items.BUCKET)) bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        } else if (canDouse(bot) || stuckInWeb(bot)) {
            if (hold(bot, Items.WATER_BUCKET)) {
                bot.player.setPitch(90f);
                bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
                waterTicks = 15;
            }
        } else if (bot.sensors.fusingCreeper != null) {
            bot.navigator.fleeFrom(bot, bot.sensors.fusingCreeper.getEntityPos());
        } else if (bot.player.isInsideWall()) {
            BlockPos head = BlockPos.ofFloored(bot.player.getEyePos());
            if (!bot.breaker.tick(bot, head)) bot.input.jump = true;
        } else if (burning(bot)) {
            // Szukamy wody, a w drugiej kolejności suchego gruntu
            BlockPos safe = nearest(bot, true);
            if (safe == null) safe = nearest(bot, false);
            bot.input.jump = true;
            if (safe != null) {
                Vec3d c = Vec3d.ofBottomCenter(safe);
                Look.at(bot.player, new Vec3d(c.x, bot.player.getEyeY(), c.z), 60f);
                bot.input.forward = true;
                bot.input.sprint = true;
            }
        } else if (drowning(bot)) {
            bot.input.jump = true;
            bot.input.forward = bot.world.getBlockState(bot.player.getBlockPos().up(2)).blocksMovement();
        } else {
            bot.navigator.fleeFrom(bot, bot.sensors.threat.getEntityPos());
            Vec3d away = bot.player.getEntityPos().multiply(2).subtract(bot.sensors.threat.getEntityPos());
            Look.at(bot.player, new Vec3d(away.x, bot.player.getEyeY(), away.z), 40f);
        }
    }

    /** Stoimy w pajęczynie i mamy wodę, żeby ją zmyć. */
    private boolean stuckInWeb(BotController bot) {
        BlockPos p = bot.player.getBlockPos();
        return (bot.world.getBlockState(p).isOf(net.minecraft.block.Blocks.COBWEB)
                || bot.world.getBlockState(p.up()).isOf(net.minecraft.block.Blocks.COBWEB))
                && bot.world.getRegistryKey() != net.minecraft.world.World.NETHER
                && find(bot, Items.WATER_BUCKET) >= 0;
    }

    private boolean canDouse(BotController bot) {
        // Z Fire Resistance NIGDY nie polewamy się wodą (pajęczyny: stuckInWeb)
        return !bot.player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE)
                && bot.player.isOnFire() && !fightThroughFire(bot) && bot.player.getHealth() <= 10 && !bot.player.isInLava() && !bot.player.isTouchingWater()
                && bot.player.isOnGround() && bot.world.getRegistryKey() != net.minecraft.world.World.NETHER
                && find(bot, Items.WATER_BUCKET) >= 0;
    }

    /** Fire Resistance, któremu zostało jeszcze ponad 5 s. */
    static boolean fireProof(BotController bot) {
        var e = bot.player.getStatusEffect(net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE);
        return e != null && (e.isInfinite() || e.getDuration() > 100);
    }

    static boolean lavaFight(BotController bot, LivingEntity t) {
        return t != null && bot.player.isInLava() && t.isInLava() && fireProof(bot);
    }

    static int find(BotController bot, Item item) {
        for (int i = 0; i < 36; i++) if (bot.player.getInventory().getStack(i).isOf(item)) return i;
        return -1;
    }

    /** Bierze przedmiot do ręki; z plecaka najpierw przenosi go na slot 8. */
    static boolean hold(BotController bot, Item item) {
        int slot = find(bot, item);
        if (slot < 0) return false;
        if (slot >= 9) {
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, slot, 7,
                    SlotActionType.SWAP, bot.player);
            slot = 7;
        }
        bot.player.getInventory().setSelectedSlot(slot);
        return true;
    }

    private BlockPos nearest(BotController bot, boolean water) {
        BlockPos origin = bot.player.getBlockPos();
        BlockPos found = null;
        double top = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.iterate(origin.add(-7, -2, -7), origin.add(7, 2, 7))) {
            if (!Terrain.standable(bot.world, p) || (water && !Terrain.isWater(bot.world, p))) continue;
            double d = p.getSquaredDistance(origin);
            if (d > 0 && d < top) { top = d; found = p.toImmutable(); }
        }
        return found;
    }

    @Override public void stop(BotController bot) { bot.breaker.stop(bot); waterTicks = 0; }
}
