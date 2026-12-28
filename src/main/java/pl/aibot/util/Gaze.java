package pl.aibot.util;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.Random;

/**
 * Niedoskonały wzrok: opóźniona reakcja, płynne wahania, chwilowe gubienie celu
 * i zerkanie na otoczenie. Wywoływać raz na tick.
 */
public final class Gaze {
    private static final int LAG = 2; // ticki opóźnienia reakcji

    private final Random random = new Random();
    private final ArrayDeque<Vec3d> seen = new ArrayDeque<>();
    private long lastTick = -10, lastFight = -10, nextGlance;
    private int glanceTicks;
    private double wobbleYaw, wobblePitch, speedYaw, speedPitch; // stopnie
    private double glanceYaw, glancePitch;

    /** Czy bot właśnie patrzy gdzie indziej (wtedy nie uderza). */
    public boolean distracted() { return glanceTicks > 0; }

    /** Punkt, w który bot patrzy w walce, zamiast idealnego środka przeciwnika. */
    public Vec3d combat(Vec3d eye, Vec3d target, long now) {
        if (now - lastFight > 2 || now < lastFight) seen.clear();
        lastFight = now;
        seen.addLast(target);
        while (seen.size() > LAG + 1) seen.removeFirst();
        // Zgubienie celu: rzadko, na 0,2-0,5 s
        update(now, 80, 140, 4, 6, 18, 32, -6, 18);
        Vec3d point = seen.peekFirst();
        return rotate(eye, point, wobbleYaw + (distracted() ? glanceYaw : 0),
                wobblePitch + (distracted() ? glancePitch : 0));
    }

    /**
     * Zerkanie podczas marszu i stania: zwraca {yaw, pitch} do dodania.
     * maxYaw ogranicza rozglądanie, żeby nie zejść z drogi.
     */
    public float[] look(long now, double maxYaw) {
        update(now, 50, 110, 10, 16, 8, 24, -10, 28);
        if (!distracted()) return new float[]{(float) wobbleYaw, (float) (wobblePitch * 0.5)};
        return new float[]{(float) Math.max(-maxYaw, Math.min(maxYaw, glanceYaw)), (float) glancePitch};
    }

    private void update(long now, int minPause, int maxPause, int minLength, int extraLength,
                        double minYaw, double maxYaw, double minPitch, double maxPitch) {
        if (now == lastTick) return;
        if (now < lastTick || now - lastTick > 100) { // nowy świat lub długa przerwa
            glanceTicks = 0;
            nextGlance = now + minPause;
        }
        lastTick = now;
        // Wahania z bezwładnością: płyną, zamiast skakać
        speedYaw = speedYaw * 0.8 + random.nextGaussian() * 0.45 - wobbleYaw * 0.05;
        speedPitch = speedPitch * 0.8 + random.nextGaussian() * 0.35 - wobblePitch * 0.05;
        wobbleYaw += speedYaw;
        wobblePitch += speedPitch;
        if (glanceTicks > 0) {
            glanceTicks--;
        } else if (now >= nextGlance) {
            glanceTicks = minLength + random.nextInt(extraLength);
            glanceYaw = (random.nextBoolean() ? 1 : -1) * (minYaw + random.nextDouble() * (maxYaw - minYaw));
            glancePitch = minPitch + random.nextDouble() * (maxPitch - minPitch);
            nextGlance = now + glanceTicks + minPause + random.nextInt(maxPause - minPause);
        }
    }

    /** Obraca punkt wokół oczu; dodatni pitch to w dół, jak w grze. */
    private static Vec3d rotate(Vec3d eye, Vec3d point, double yawDeg, double pitchDeg) {
        Vec3d rel = point.subtract(eye);
        double flat = Math.max(Math.hypot(rel.x, rel.z), 0.1);
        double yaw = Math.atan2(rel.z, rel.x) + Math.toRadians(yawDeg);
        double pitch = Math.atan2(-rel.y, flat) + Math.toRadians(pitchDeg);
        double length = Math.hypot(flat, rel.y);
        double h = Math.cos(pitch) * length;
        return eye.add(Math.cos(yaw) * h, -Math.sin(pitch) * length, Math.sin(yaw) * h);
    }
}
