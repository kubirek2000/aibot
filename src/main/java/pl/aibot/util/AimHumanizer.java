package pl.aibot.util;

import net.minecraft.util.math.Vec3d;

import java.util.Random;

/** Niedoskonałe celowanie: co 3–6 ciosów celownik ucieka obok przeciwnika. */
public final class AimHumanizer {
    private static final int MIN_HITS = 3, MAX_HITS = 6;

    private final Random random = new Random();
    private int hitsLeft;      // ile celnych ciosów do następnego pudła
    private int side;          // 1 lub -1: w którą stronę mijamy
    private double extra;      // zapas poza hitbox (radiany)

    public AimHumanizer() { reset(); }

    public void reset() {
        hitsLeft = MIN_HITS + random.nextInt(MAX_HITS - MIN_HITS + 1);
        side = random.nextBoolean() ? 1 : -1;
        extra = Math.toRadians(3 + random.nextDouble() * 7);
    }

    /** Czy następny cios ma chybić. */
    public boolean missing() { return hitsLeft <= 0; }

    /** Punkt, w który bot ma patrzeć: przy pudle obrócony obok hitboxa. */
    public Vec3d apply(Vec3d eye, Vec3d point, double width) {
        if (!missing()) return point;
        Vec3d rel = point.subtract(eye);
        double flat = Math.max(Math.hypot(rel.x, rel.z), 0.5);
        // 0.71 * szerokość = połowa przekątnej hitboxa
        double angle = side * Math.min(Math.atan((width * 0.71 + 0.1) / flat) + extra, Math.toRadians(55));
        double cos = Math.cos(angle), sin = Math.sin(angle);
        return eye.add(rel.x * cos - rel.z * sin, rel.y, rel.x * sin + rel.z * cos);
    }

    /** Wywołaj po każdym zamachu (celnym lub nie). */
    public void onSwing() {
        if (missing()) reset();
        else hitsLeft--;
    }
}
