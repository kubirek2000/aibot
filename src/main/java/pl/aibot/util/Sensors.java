package pl.aibot.util;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.BotConfig.TargetMode;
import pl.aibot.core.BotController;

/** Raz na tick skanuje otoczenie: cel, zagrożenie, pociski, creeper. */
public class Sensors {
    private static final double TARGET_RANGE = 16;
    private static final double DUEL_RANGE = 96;

    public LivingEntity target;        // kogo atakować (wg ustawień)
    public LivingEntity threat;        // najbliższe zagrożenie (także gdy tryb NONE)
    public ProjectileEntity projectile;
    public CreeperEntity fusingCreeper;
    public int enemies;                // widoczni wrogowie w promieniu 12 kratek

    public void update(BotController bot) {
        target = null;
        threat = null;
        projectile = null;
        fusingCreeper = null;
        enemies = 0;
        boolean duel = bot.duels.inMatch();
        double range = duel || bot.config.pvp ? DUEL_RANGE : TARGET_RANGE; // na arenie startuje się daleko od siebie
        double bestTarget = range * range, bestThreat = bestTarget;
        TargetMode mode = bot.config.targetMode;

        for (Entity e : bot.world.getEntities()) {
            if (e == bot.player || !e.isAlive()) continue;
            double d = bot.player.squaredDistanceTo(e);

            if (e instanceof ProjectileEntity p) {
                if (d < 144 && p.getOwner() != bot.player && incoming(bot, p)) projectile = p;
                continue;
            }
            if (!(e instanceof LivingEntity living)) continue;
            if (e instanceof CreeperEntity c && c.getFuseSpeed() > 0 && d < 36) fusingCreeper = c;

            boolean player = e instanceof PlayerEntity;
            if (player) {
                PlayerEntity other = (PlayerEntity) e;
                if (other.isCreative() || other.isSpectator()
                        || (!duel && bot.config.isTrusted(other.getName().getString()))) continue;
            } else if (bot.config.pvp || !isHostile(e)) { // w PvP moby nas nie obchodzą
                continue;
            }
            if (!bot.player.canSee(e)) continue;

            // Gracz jest zagrożeniem tylko, gdy tryb walki obejmuje graczy lub nas uderzył
            boolean playerEnabled = mode == TargetMode.PLAYERS || mode == TargetMode.ALL;
            if (player && !playerEnabled && bot.player.getAttacker() != e) continue;

            if (d < 144) enemies++;
            if (d < bestThreat) { bestThreat = d; threat = living; }

            boolean allowed = player ? playerEnabled : (mode == TargetMode.MOBS || mode == TargetMode.ALL);
            if (allowed && d < bestTarget) { bestTarget = d; target = living; }
        }
    }

    /** Czy w promieniu jest żywy gracz, którego można by zaatakować. */
    public static boolean playerNearby(BotController bot, double range) {
        for (PlayerEntity p : bot.world.getPlayers()) {
            if (p == bot.player || !p.isAlive() || p.getHealth() <= 0 || p.isCreative() || p.isSpectator()
                    || bot.config.isTrusted(p.getName().getString())) continue;
            if (bot.player.squaredDistanceTo(p) <= range * range) return true;
        }
        return false;
    }

    /** Neutralne moby liczą się dopiero, gdy same atakują. */
    private static boolean isHostile(Entity e) {
        if (!(e instanceof Monster)) return false;
        if (e instanceof EndermanEntity || e instanceof ZombifiedPiglinEntity || e instanceof PiglinEntity) {
            return ((MobEntity) e).isAttacking();
        }
        return true;
    }

    private static boolean incoming(BotController bot, ProjectileEntity p) {
        Vec3d v = p.getVelocity();
        if (v.lengthSquared() < 0.1) return false; // wbita strzała
        Vec3d toMe = bot.player.getEyePos().subtract(p.getEntityPos());
        return v.normalize().dotProduct(toMe.normalize()) > 0.9;
    }

    /** Odległość od oczu do najbliższego punktu hitboxa. */
    public static double reachDistance(BotController bot, Entity e) {
        Vec3d eye = bot.player.getEyePos();
        Box b = e.getBoundingBox();
        double x = Math.max(b.minX, Math.min(eye.x, b.maxX));
        double y = Math.max(b.minY, Math.min(eye.y, b.maxY));
        double z = Math.max(b.minZ, Math.min(eye.z, b.maxZ));
        return eye.distanceTo(new Vec3d(x, y, z));
    }
}
