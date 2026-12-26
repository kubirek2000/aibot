package pl.aibot.nav;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.BotController;
import pl.aibot.util.Look;

import java.util.List;

/** Podążanie ścieżką, sterowanie klawiszami i wykrywanie zacięcia. */
public class Navigator {
    private List<BlockPos> path = List.of();
    private int index, repathIn, stuckTicks, stuckCount, escapeTicks;
    private BlockPos goal;
    private Vec3d lastPos;
    private BlockPos obstacle;

    public void reset() {
        path = List.of();
        goal = null;
        lastPos = null;
        index = repathIn = stuckTicks = stuckCount = escapeTicks = 0;
    }

    /** Blok, który trzeba wykopać, aby przejść (lub null). */
    public BlockPos obstacle() { return obstacle; }
    public void clearObstacle() { obstacle = null; }

    /** Zwraca true, gdy jesteśmy na miejscu. */
    public boolean goTo(BotController bot, BlockPos target, double range, boolean turnCamera) {
        BlockPos feet = bot.player.getBlockPos();
        if (Math.sqrt(feet.getSquaredDistance(target)) <= range) { reset(); return true; }

        if (--repathIn <= 0 || goal == null || goal.getSquaredDistance(target) > 4 || index >= path.size()) {
            goal = target.toImmutable();
            path = Pathfinder.find(bot.world, feet, goal, range);
            index = 0;
            repathIn = 20;
        }
        // Pomijamy osiągnięte węzły
        while (index < path.size()) {
            Vec3d c = Vec3d.ofBottomCenter(path.get(index));
            Vec3d p = bot.player.getEntityPos();
            if (Math.hypot(c.x - p.x, c.z - p.z) < 0.45 && Math.abs(c.y - p.y) < 1.2) index++;
            else break;
        }
        Vec3d next = Vec3d.ofBottomCenter(index < path.size() ? path.get(index) : goal);

        if (turnCamera) Look.at(bot.player, new Vec3d(next.x, bot.player.getEyeY(), next.z), 25f);
        move(bot, next, true);
        antiStuck(bot, next);
        return false;
    }

    /** Ruch w stronę punktu niezależnie od kierunku patrzenia (pozwala się cofać i krążyć). */
    public boolean move(BotController bot, Vec3d point, boolean sprint) {
        Vec3d pos = bot.player.getEntityPos();
        Vec3d flat = new Vec3d(point.x - pos.x, 0, point.z - pos.z);
        if (flat.lengthSquared() < 0.01) return true;

        Vec3d ahead = pos.add(flat.normalize().multiply(0.8));
        BlockPos aheadPos = BlockPos.ofFloored(ahead.x, pos.y + 0.1, ahead.z);
        boolean water = bot.player.isTouchingWater();
        if (!water && bot.player.isOnGround() && !Terrain.safeToStep(bot.world, aheadPos)
                && !Terrain.safeToStep(bot.world, aheadPos.up())) return false; // nie idziemy w przepaść

        float rel = MathHelper.wrapDegrees(Look.yawTo(pos, point) - bot.player.getYaw());
        bot.input.forward = Math.abs(rel) < 67.5f;
        bot.input.back = Math.abs(rel) > 112.5f;
        bot.input.right = rel > 22.5f && rel < 157.5f;
        bot.input.left = rel < -22.5f && rel > -157.5f;
        bot.input.sprint = sprint && bot.input.forward && bot.player.getHungerManager().getFoodLevel() > 6;
        if (point.y > pos.y + 0.6 || bot.player.horizontalCollision) bot.input.jump = true;
        return true;
    }

    /** Ucieczka od punktu: próbujemy kolejnych kątów, aż znajdzie się bezpieczny. */
    public void fleeFrom(BotController bot, Vec3d danger) {
        Vec3d pos = bot.player.getEntityPos();
        double base = Math.atan2(pos.z - danger.z, pos.x - danger.x);
        for (int deg : new int[]{0, 35, -35, 70, -70, 110, -110}) {
            double a = base + Math.toRadians(deg);
            if (move(bot, pos.add(Math.cos(a) * 3, 0, Math.sin(a) * 3), true)) return;
        }
    }

    public void floatInWater(BotController bot) {
        if (bot.player.isTouchingWater() || bot.player.isInLava()) bot.input.jump = true;
    }

    private void antiStuck(BotController bot, Vec3d next) {
        if (escapeTicks > 0) {
            escapeTicks--;
            bot.input.jump = true;
            bot.input.left = stuckCount % 2 == 0;
            bot.input.right = !bot.input.left;
        }
        if (++stuckTicks < 30) return;
        stuckTicks = 0;
        Vec3d pos = bot.player.getEntityPos();
        if (lastPos != null && pos.squaredDistanceTo(lastPos) < 0.5) {
            stuckCount++;
            escapeTicks = 10;
            repathIn = 0;
            if (stuckCount >= 2 && bot.config.breakObstacles) findObstacle(bot, next);
        } else {
            stuckCount = 0;
        }
        lastPos = pos;
    }

    private void findObstacle(BotController bot, Vec3d next) {
        Vec3d pos = bot.player.getEntityPos();
        Vec3d dir = new Vec3d(next.x - pos.x, 0, next.z - pos.z).normalize().multiply(0.8);
        BlockPos front = BlockPos.ofFloored(pos.x + dir.x, pos.y + 0.1, pos.z + dir.z);
        for (BlockPos p : new BlockPos[]{front.up(), front}) {
            if (!Terrain.passable(bot.world, p) && bot.breaker.canBreak(bot, p)) {
                obstacle = p;
                return;
            }
        }
    }
}
