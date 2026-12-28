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
        // Najdalszy punkt ścieżki, do którego można iść po prostej (bez zygzaków po kratkach)
        for (int i = Math.min(path.size() - 1, index + 6); i > index; i--) {
            if (straight(bot, path.get(i))) { index = i; break; }
        }
        Vec3d next = Vec3d.ofBottomCenter(index < path.size() ? path.get(index) : goal);

        if (turnCamera) walk(bot, next, true);
        else move(bot, next, true);
        antiStuck(bot, next);
        return false;
    }

    /** Czy po płaskim da się dojść do kratki w linii prostej, z zapasem na szerokość gracza. */
    private boolean straight(BotController bot, BlockPos to) {
        BlockPos feet = bot.player.getBlockPos();
        if (to.getY() != feet.getY()) return false;
        Vec3d a = bot.player.getEntityPos(), b = Vec3d.ofBottomCenter(to);
        double dx = b.x - a.x, dz = b.z - a.z, len = Math.hypot(dx, dz);
        if (len < 0.1) return true;
        double sx = -dz / len * 0.35, sz = dx / len * 0.35;
        for (double d = 0.4; d < len; d += 0.4) {
            double x = a.x + dx * d / len, z = a.z + dz * d / len;
            for (int side = -1; side <= 1; side++) {
                if (!Terrain.standable(bot.world,
                        BlockPos.ofFloored(x + sx * side, feet.getY(), z + sz * side))) return false;
            }
        }
        return true;
    }

    /** Zwykłe chodzenie: najpierw obrót w stronę drogi, potem tylko W. Bez chodzenia bokiem i tyłem. */
    public boolean walk(BotController bot, Vec3d point, boolean sprint) {
        Vec3d pos = bot.player.getEntityPos();
        Vec3d flat = new Vec3d(point.x - pos.x, 0, point.z - pos.z);
        if (flat.lengthSquared() < 0.01) return true;
        if (cliff(bot, flat)) return false;

        float rel = MathHelper.wrapDegrees(Look.yawTo(pos, point) - bot.player.getYaw());
        // Drobnych odchyłek nie poprawiamy; kamera wraca też powoli do poziomu
        // Po drodze zerkamy na boki i pod nogi, ale tylko tyle, żeby nie zejść z trasy
        float[] glance = bot.gaze.look(bot.world.getTime(), 14);
        double yaw = Math.toRadians(Look.yawTo(pos, point) + glance[0] + 90);
        double pitch = Math.toRadians(6 + glance[1]);
        Look.at(bot.player, bot.player.getEyePos().add(Math.cos(yaw) * 4,
                -Math.tan(pitch) * 4, Math.sin(yaw) * 4), 35f);
        double heading = Math.toRadians(bot.player.getYaw() + 90);
        Vec3d facing = new Vec3d(Math.cos(heading), 0, Math.sin(heading));
        bot.input.forward = Math.abs(rel) < 60f && !cliff(bot, facing);
        bot.input.sprint = sprint && bot.input.forward && Math.abs(rel) < 35f
                && bot.player.getHungerManager().getFoodLevel() > 6;
        if (bot.input.forward) jumpIfBlocked(bot, facing);
        return true;
    }

    /** Skok tylko przed przeszkodą wyższą niż zwykły krok, nad którą jest miejsce. */
    private void jumpIfBlocked(BotController bot, Vec3d direction) {
        if (!bot.player.isOnGround()) return;
        Vec3d pos = bot.player.getEntityPos();
        Vec3d ahead = pos.add(direction.normalize().multiply(0.7));
        BlockPos p = BlockPos.ofFloored(ahead.x, pos.y + 0.6, ahead.z);
        var shape = bot.world.getBlockState(p).getCollisionShape(bot.world, p);
        if (shape.isEmpty()) return;
        double rise = p.getY() + shape.getMax(net.minecraft.util.math.Direction.Axis.Y) - pos.y;
        if (rise > 0.6 && rise <= 1.25 && Terrain.passable(bot.world, p.up())) {
            bot.input.jump = true;
            bot.input.sprint = false; // skok nie ma przyspieszać
        }
    }

    private boolean cliff(BotController bot, Vec3d direction) {
        if (bot.player.isTouchingWater() || !bot.player.isOnGround()) return false;
        Vec3d pos = bot.player.getEntityPos();
        Vec3d ahead = pos.add(direction.normalize().multiply(0.8));
        BlockPos p = BlockPos.ofFloored(ahead.x, pos.y + 0.1, ahead.z);
        return !Terrain.safeToStep(bot.world, p) && !Terrain.safeToStep(bot.world, p.up());
    }

    /** Ruch w stronę punktu niezależnie od kierunku patrzenia (pozwala się cofać i krążyć). */
    public boolean move(BotController bot, Vec3d point, boolean sprint) {
        Vec3d pos = bot.player.getEntityPos();
        Vec3d flat = new Vec3d(point.x - pos.x, 0, point.z - pos.z);
        if (flat.lengthSquared() < 0.01) return true;

        if (cliff(bot, flat)) return false; // nie idziemy w przepaść

        float rel = MathHelper.wrapDegrees(Look.yawTo(pos, point) - bot.player.getYaw());
        bot.input.forward = Math.abs(rel) < 67.5f;
        bot.input.back = Math.abs(rel) > 112.5f;
        bot.input.right = rel > 22.5f && rel < 157.5f;
        bot.input.left = rel < -22.5f && rel > -157.5f;
        bot.input.sprint = sprint && bot.input.forward && bot.player.getHungerManager().getFoodLevel() > 6;
        jumpIfBlocked(bot, flat);
        return true;
    }

    /** Ucieczka: obrót i bieg przodem. Próbujemy kolejnych kątów, aż znajdzie się bezpieczny. */
    public void fleeFrom(BotController bot, Vec3d danger) { flee(bot, danger, true); }

    /** Krótkie cofnięcie w walce, bez odwracania się od przeciwnika. */
    public void backOff(BotController bot, Vec3d danger) { flee(bot, danger, false); }

    private void flee(BotController bot, Vec3d danger, boolean turn) {
        Vec3d pos = bot.player.getEntityPos();
        double base = Math.atan2(pos.z - danger.z, pos.x - danger.x);
        for (int deg : new int[]{0, 35, -35, 70, -70, 110, -110}) {
            double a = base + Math.toRadians(deg);
            Vec3d to = pos.add(Math.cos(a) * 3, 0, Math.sin(a) * 3);
            if (turn ? walk(bot, to, true) : move(bot, to, true)) return;
        }
    }

    public void floatInWater(BotController bot) {
        if (bot.player.isTouchingWater() || bot.player.isInLava()) bot.input.jump = true;
    }

    private void antiStuck(BotController bot, Vec3d next) {
        if (escapeTicks > 0) {
            escapeTicks--;
            if (bot.player.horizontalCollision) bot.input.jump = true;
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
